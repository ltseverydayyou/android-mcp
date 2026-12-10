package com.ltseverydayyou.androidmcp;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

final class FileStore {
    private final Context ctx;
    private final AppState state;
    FileStore(Context ctx) { this.ctx = ctx; state = AppState.get(ctx); }
    static boolean allAccess(Context ctx) {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
            : ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            && ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    static JSONObject access(Context ctx) {
        AppState state = AppState.get(ctx);
        return Json.obj("allFilesAccess", allAccess(ctx), "storagePath", Environment.getExternalStorageDirectory().getAbsolutePath(),
            "privilegedFiles", state.prefs.getBoolean("privFiles", false), "fileBackend", state.prefs.getString("fileMode", "auto"),
            "shizukuGranted", state.priv.ready(), "rootGranted", state.priv.root,
            "roots", Json.obj("workspace", "Private app workspace", "shared", "Selected document-tree folder", "storage", "Shared storage; paths may be relative or absolute within storage", "filesystem", "Absolute Android paths, limited by the selected backend's actual permissions"),
            "limits", "All-files permission does not grant other apps' private data. Shizuku has shell-level access; root and Android/SELinux policies determine protected-path access.");
    }
    JSONObject direct(String op, JSONObject args) throws Exception {
        String root = args.optString("root", "storage");
        if (!root.equals("storage") && !root.equals("filesystem")) throw new IllegalArgumentException("Use storage or filesystem for direct paths");
        String base = root.equals("storage") ? Environment.getExternalStorageDirectory().getAbsolutePath() : null;
        String path = args.optString("path", root.equals("filesystem") ? "/" : "");
        String mode = args.optString("backend", "auto");
        if (mode.equals("auto")) mode = state.prefs.getString("fileMode", "auto");
        boolean enabled = state.prefs.getBoolean("privFiles", false);
        if (!enabled && !mode.equals("app") && !mode.equals("auto")) throw new IllegalStateException("Enable privileged file access in the Files tab first");
        if (mode.equals("auto")) mode = enabled && (state.priv.root || state.priv.ready()) && (root.equals("filesystem") || !allAccess(ctx)) ? state.priv.root ? "root" : "shizuku" : "app";
        if (mode.equals("app") && !allAccess(ctx)) throw new IllegalStateException("Grant All files access in the Files tab, or enable a granted Shizuku/root file backend");
        if (!mode.equals("app") && !enabled) throw new IllegalStateException("Enable privileged file access in the Files tab first");
        JSONObject req = Json.obj("op", op, "base", base, "path", path, "limit", args.optInt("limit", op.equals("list") ? 100 : 64000), "offset", args.optInt("offset", 0), "base64", true, "overwrite", args.optBoolean("overwrite"));
        if (op.equals("chunk")) req.put("length", args.optInt("length", ChunkFiles.CHUNK));
        if (op.equals("write")) {
            byte[] data = args.optBoolean("base64") ? java.util.Base64.getMimeDecoder().decode(args.getString("content")) : args.getString("content").getBytes(StandardCharsets.UTF_8);
            if (data.length > 262144) throw new IllegalArgumentException("File content exceeds 256 KiB");
            req.put("content", java.util.Base64.getEncoder().encodeToString(data));
        }
        JSONObject result;
        try { result = state.priv.files(req, mode); }
        catch (java.io.IOException | SecurityException e) {
            if (!mode.equals("app") || !enabled || !state.priv.root && !state.priv.ready() || !args.optString("backend", "auto").equals("auto")) throw e;
            result = state.priv.files(req, state.priv.root ? "root" : "shizuku");
        }
        if (op.equals("read") && !args.optBoolean("base64")) {
            result.put("content", new String(java.util.Base64.getDecoder().decode(result.getString("content")), StandardCharsets.UTF_8));
            result.put("encoding", "utf8");
        }
        return result;
    }
    private String[] parts(String path) {
        if (path.length() > 1500 || path.startsWith("/") || path.contains("\\") || path.indexOf('\0') >= 0) throw new IllegalArgumentException("Use a relative path.");
        String[] parts = path.isEmpty() ? new String[0] : path.split("/", -1);
        for (String s : parts) if (s.equals("..") || s.equals(".") || s.isEmpty() || s.length() > 240) throw new IllegalArgumentException("Invalid path segment.");
        return parts;
    }
    File file(String path) throws Exception {
        parts(path);
        File root = new File(ctx.getFilesDir(), "workspace");
        if (!root.isDirectory() && !root.mkdirs()) throw new IllegalStateException("Could not open workspace");
        File file = new File(root, path).getCanonicalFile();
        if (!file.equals(root.getCanonicalFile()) && !file.getPath().startsWith(root.getCanonicalPath() + File.separator)) throw new IllegalArgumentException("Path outside workspace");
        return file;
    }
    File localFile(String root, String path) throws Exception {
        if (path.isEmpty()) throw new IllegalArgumentException("File path required");
        if (root.equals("workspace")) return file(path);
        if (!root.equals("storage")) throw new IllegalArgumentException("Use workspace or storage");
        if (!allAccess(ctx)) throw new IllegalStateException("Grant All files access in the Files tab first");
        File base = Environment.getExternalStorageDirectory().getCanonicalFile();
        File target = FileOps.resolve(base.getPath(), path);
        if (target.equals(base)) throw new IllegalArgumentException("File path required");
        return target;
    }
    File uploadTarget(String root, String path) throws Exception {
        File target = localFile(root, path);
        if (root.equals("workspace") && target.equals(file(""))) throw new IllegalArgumentException("File path required");
        return target;
    }
    private Uri tree() {
        String raw = state.prefs.getString("tree", "");
        if (raw.isEmpty()) throw new IllegalStateException("Choose a shared folder in the app first.");
        Uri tree = Uri.parse(raw);
        return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    }
    private Uri child(Uri dir, String name) throws Exception {
        Uri list = DocumentsContract.buildChildDocumentsUriUsingTree(dir, DocumentsContract.getDocumentId(dir));
        try (Cursor cur = ctx.getContentResolver().query(list, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cur != null) while (cur.moveToNext()) if (name.equals(cur.getString(1))) return DocumentsContract.buildDocumentUriUsingTree(dir, cur.getString(0));
        }
        return null;
    }
    private Uri shared(String path, boolean create, boolean folder) throws Exception {
        String[] parts = parts(path); Uri cur = tree();
        for (int i = 0; i < parts.length; i++) {
            Uri next = child(cur, parts[i]);
            if (next == null && create) next = DocumentsContract.createDocument(ctx.getContentResolver(), cur,
                i < parts.length - 1 || folder ? DocumentsContract.Document.MIME_TYPE_DIR : "application/octet-stream", parts[i]);
            if (next == null) throw new IllegalArgumentException("Path does not exist: " + parts[i]);
            cur = next;
        }
        return cur;
    }
    private void checkRoot(String root) {
        if (!root.equals("workspace") && !root.equals("shared")) throw new IllegalArgumentException("root must be workspace or shared");
    }
    JSONArray list(String root, String path, int max) throws Exception {
        checkRoot(root); JSONArray out = new JSONArray();
        if (root.equals("workspace")) {
            File[] files = file(path).listFiles();
            if (files == null) throw new IllegalArgumentException("Not a directory");
            java.util.Arrays.sort(files, java.util.Comparator.comparing(File::getName));
            for (File f : files) {
                if (out.length() >= max) break;
                out.put(Json.obj("name", f.getName(), "directory", f.isDirectory(), "size", f.length(), "modified", f.lastModified()));
            }
        } else {
            Uri dir = shared(path, false, true);
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(dir, DocumentsContract.getDocumentId(dir));
            try (Cursor cur = ctx.getContentResolver().query(kids, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
                if (cur != null) while (cur.moveToNext() && out.length() < max) out.put(Json.obj("name", cur.getString(0), "directory", DocumentsContract.Document.MIME_TYPE_DIR.equals(cur.getString(1)), "size", cur.getLong(2), "modified", cur.getLong(3)));
            }
        }
        return out;
    }
    JSONObject read(String root, String path, int max, boolean base64) throws Exception {
        checkRoot(root);
        try (InputStream in = root.equals("workspace") ? Files.newInputStream(file(path).toPath()) : ctx.getContentResolver().openInputStream(shared(path, false, false))) {
            if (in == null) throw new IllegalStateException("Cannot open file");
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
            while (out.size() <= max && (n = in.read(buf, 0, Math.min(buf.length, max + 1 - out.size()))) > 0) out.write(buf, 0, n);
            byte[] data = out.toByteArray(); boolean cut = data.length > max;
            if (cut) data = java.util.Arrays.copyOf(data, max);
            return Json.obj("path", path, "truncated", cut, "encoding", base64 ? "base64" : "utf8", "content", base64 ? android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP) : new String(data, StandardCharsets.UTF_8));
        }
    }
    JSONObject write(String root, String path, byte[] bytes, boolean overwrite) throws Exception {
        checkRoot(root); if (parts(path).length == 0) throw new IllegalArgumentException("File name required");
        if (root.equals("workspace")) {
            File target = file(path);
            if (target.exists() && !overwrite) throw new IllegalArgumentException("File exists. Set overwrite=true to replace it.");
            if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs()) throw new IllegalStateException("Could not create parent directory");
            File temp = File.createTempFile("write-", ".tmp", target.getParentFile());
            try {
                Files.write(temp.toPath(), bytes);
                if (overwrite) Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else Files.move(temp.toPath(), target.toPath());
            } finally { temp.delete(); }
        } else {
            String[] items = parts(path); Uri parent = tree();
            for (int i = 0; i < items.length - 1; i++) {
                Uri next = child(parent, items[i]);
                if (next == null) next = DocumentsContract.createDocument(ctx.getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, items[i]);
                if (next == null) throw new IllegalStateException("Could not create folder"); parent = next;
            }
            Uri target = child(parent, items[items.length - 1]);
            if (target != null && !overwrite) throw new IllegalArgumentException("File exists. Set overwrite=true to replace it.");
            if (target == null) target = DocumentsContract.createDocument(ctx.getContentResolver(), parent, "application/octet-stream", items[items.length - 1]);
            if (target == null) throw new IllegalStateException("Could not create file");
            try (OutputStream out = ctx.getContentResolver().openOutputStream(target, "wt")) {
                if (out == null) throw new IllegalStateException("Cannot write file"); out.write(bytes);
            }
        }
        return Json.obj("path", path, "bytes", bytes.length);
    }
    JSONObject mkdir(String root, String path) throws Exception {
        checkRoot(root); if (parts(path).length == 0) throw new IllegalArgumentException("Folder name required");
        if (root.equals("workspace")) { File dir = file(path); if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("Could not create folder"); }
        else shared(path, true, true);
        return Json.obj("success", true);
    }
    JSONObject delete(String root, String path) throws Exception {
        checkRoot(root); if (parts(path).length == 0) throw new IllegalArgumentException("Cannot delete a root folder");
        boolean done;
        if (root.equals("workspace")) { File f = file(path); if (f.isDirectory()) throw new IllegalArgumentException("Directory deletion is not supported."); done = f.delete(); }
        else {
            Uri uri = shared(path, false, false);
            try (Cursor cur = ctx.getContentResolver().query(uri, new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
                if (cur != null && cur.moveToFirst() && DocumentsContract.Document.MIME_TYPE_DIR.equals(cur.getString(0))) throw new IllegalArgumentException("Directory deletion is not supported.");
            }
            done = DocumentsContract.deleteDocument(ctx.getContentResolver(), uri);
        }
        return Json.obj("success", done);
    }
}
