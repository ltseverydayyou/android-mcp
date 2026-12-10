package com.ltseverydayyou.androidmcp;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.ArrayList;

final class FileOps {
    private static File real(File file) throws Exception {
        Path path = file.toPath().toAbsolutePath().normalize();
        Path parent = path;
        ArrayList<Path> tail = new ArrayList<>();
        while (parent != null && !Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            tail.add(parent.getFileName());
            parent = parent.getParent();
        }
        if (parent == null) return file.getCanonicalFile();
        Path resolved = parent.toRealPath();
        for (int i = tail.size() - 1; i >= 0; i--) resolved = resolved.resolve(tail.get(i));
        return resolved.toFile().getCanonicalFile();
    }
    static File resolve(String base, String path) throws Exception {
        if (path == null || path.length() > 4096 || path.indexOf('\0') >= 0) throw new IllegalArgumentException("Invalid file path");
        File input = new File(path);
        boolean absolute = input.isAbsolute() || path.startsWith("/");
        if (base == null) {
            if (!absolute) throw new IllegalArgumentException("filesystem paths must be absolute, for example /storage/emulated/0");
            return real(input);
        }
        File root = real(new File(base));
        File file = real(absolute ? input : new File(root, path));
        if (!file.equals(root) && !file.getPath().startsWith(root.getPath() + File.separator)) throw new IllegalArgumentException("Path is outside shared storage. Use root=filesystem for another location.");
        return file;
    }
    static JSONObject execute(JSONObject req) throws Exception {
        String base = req.isNull("base") ? null : req.getString("base");
        String path = req.getString("path");
        File file = resolve(base, path);
        String op = req.getString("op");
        if (op.equals("stat")) return ChunkFiles.stat(file);
        if (op.equals("hash")) return Json.obj("path", file.getPath(), "size_bytes", file.length(), "sha256", ChunkFiles.sha256(file));
        if (op.equals("chunk")) return ChunkFiles.read(file, req.getInt("offset"), req.getInt("length"));
        if (op.equals("delete")) {
            File input = new File(path);
            File raw = input.isAbsolute() || path.startsWith("/") ? input : new File(base, path);
            File parent = raw.getAbsoluteFile().getParentFile();
            if (parent != null) file = new File(real(parent), raw.getName());
        }
        int limit = Math.max(1, Math.min(req.optInt("limit", 64000), 262144));
        if (op.equals("list")) {
            int max = Math.max(1, Math.min(req.optInt("limit", 100), 300));
            JSONArray rows = new JSONArray(); boolean cut = false;
            int offset = Math.max(0, Math.min(req.optInt("offset", 0), 1000000)); int seen = 0; int size = 0;
            try (DirectoryStream<Path> kids = Files.newDirectoryStream(file.toPath())) {
                for (Path child : kids) {
                    if (seen++ < offset) continue;
                    if (rows.length() >= max) { cut = true; break; }
                    File f = child.toFile();
                    JSONObject row = Json.obj("name", f.getName(), "path", f.getAbsolutePath(), "directory", f.isDirectory(), "size", f.length(), "modified", f.lastModified(), "readable", f.canRead(), "writable", f.canWrite());
                    size += row.toString().length();
                    if (size > 300000) { cut = true; break; }
                    rows.put(row);
                }
            }
            return Json.obj("path", file.getPath(), "files", rows, "truncated", cut, "nextOffset", cut ? offset + rows.length() : null);
        }
        if (op.equals("read")) {
            if (!file.isFile()) throw new IllegalArgumentException("Not a regular file");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = Files.newInputStream(file.toPath())) {
                byte[] buf = new byte[8192]; int n;
                while (out.size() <= limit && (n = in.read(buf, 0, Math.min(buf.length, limit + 1 - out.size()))) > 0) out.write(buf, 0, n);
            }
            byte[] data = out.toByteArray(); boolean cut = data.length > limit;
            if (cut) data = java.util.Arrays.copyOf(data, limit);
            boolean b64 = req.optBoolean("base64");
            return Json.obj("path", file.getPath(), "truncated", cut, "encoding", b64 ? "base64" : "utf8", "content", b64 ? Base64.getEncoder().encodeToString(data) : new String(data, StandardCharsets.UTF_8));
        }
        if (file.getParentFile() == null || base != null && file.equals(real(new File(base)))) throw new IllegalArgumentException("Cannot replace or delete a storage root");
        if (op.equals("mkdir")) {
            Files.createDirectories(file.toPath()); return Json.obj("path", file.getPath(), "success", true);
        }
        if (op.equals("delete")) {
            if (file.isDirectory()) throw new IllegalArgumentException("Directory deletion is not supported");
            return Json.obj("path", file.getPath(), "success", Files.deleteIfExists(file.toPath()));
        }
        if (op.equals("write")) {
            byte[] data = Base64.getDecoder().decode(req.getString("content"));
            if (data.length > 262144) throw new IllegalArgumentException("File content exceeds 256 KiB");
            boolean replace = req.optBoolean("overwrite");
            if (file.isDirectory() || file.exists() && !replace) throw new IllegalArgumentException("File exists. Set overwrite=true to replace a file.");
            Files.createDirectories(file.getParentFile().toPath());
            Path temp = Files.createTempFile(file.getParentFile().toPath(), ".mcp-", ".tmp");
            try {
                Files.write(temp, data);
                if (replace) Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else Files.move(temp, file.toPath());
            } finally { Files.deleteIfExists(temp); }
            return Json.obj("path", file.getPath(), "bytes", data.length);
        }
        throw new IllegalArgumentException("Unknown file operation");
    }
}
