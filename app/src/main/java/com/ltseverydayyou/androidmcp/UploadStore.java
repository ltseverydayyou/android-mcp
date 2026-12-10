package com.ltseverydayyou.androidmcp;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class UploadStore {
    interface Resolve { File target(String root, String path) throws Exception; }
    private static final Object LOCK = new Object();
    private static final String ID = "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
    private final File dir;
    private final Resolve resolve;

    UploadStore(File dir, Resolve resolve) { this.dir = dir; this.resolve = resolve; }

    JSONObject begin(String root, String path, int size, String sha, boolean overwrite) throws Exception {
        if (size < 0 || size > ChunkFiles.MAX_FILE) throw new IllegalArgumentException("Size must be between zero and 512 MiB");
        if (!sha.matches("[a-fA-F0-9]{64}")) throw new IllegalArgumentException("Expected a SHA-256 hex digest");
        synchronized (LOCK) {
            File target = resolve.target(root, path);
            if (target.exists() && (!target.isFile() || !overwrite)) throw new IllegalArgumentException("Target already exists");
            Files.createDirectories(dir.toPath());
            File[] active = sessions();
            if (active.length >= 8) throw new IllegalStateException("Finish or cancel an existing upload first");
            for (File entry : active) {
                if (load(entry).getString("target").equals(target.getPath())) throw new IllegalStateException("An upload already owns this destination. List current uploads to resume it");
            }
            File parent = target.getParentFile();
            Files.createDirectories(parent.toPath());
            String id = UUID.randomUUID().toString();
            JSONObject row = Json.obj("upload_id", id, "root", root, "path", path, "target", target.getPath(),
                "size_bytes", size, "sha256", sha.toLowerCase(java.util.Locale.ROOT), "overwrite", overwrite);
            Path meta = meta(id).toPath();
            Path temp = Files.createTempFile(dir.toPath(), ".upload-", ".tmp");
            try {
                Files.write(temp, row.toString().getBytes(StandardCharsets.UTF_8));
                Files.move(temp, meta);
                Files.createFile(part(target, id));
            } catch (Exception e) {
                Files.deleteIfExists(meta);
                throw e;
            } finally { Files.deleteIfExists(temp); }
            return status(row, 0, "uploading");
        }
    }

    JSONObject write(String id, int offset, String encoded) throws Exception {
        byte[] data = Base64.getDecoder().decode(encoded);
        if (data.length < 1 || data.length > ChunkFiles.CHUNK || offset < 0) throw new IllegalArgumentException("Invalid chunk offset or length");
        synchronized (LOCK) {
            JSONObject row = load(meta(id));
            File dest = target(row);
            Path path = part(dest, id);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IllegalStateException("Upload data is unavailable. Check current uploads");
            try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
                long end = (long) offset + data.length;
                long current = file.length();
                if (end > row.getInt("size_bytes")) throw new IllegalArgumentException("Chunk exceeds declared file size");
                if (offset < current && end <= current) {
                    byte[] previous = new byte[data.length];
                    file.seek(offset);
                    file.readFully(previous);
                    if (Arrays.equals(data, previous)) return status(row, current, "uploading");
                }
                if (offset != current) throw new IllegalArgumentException("Expected next offset " + current);
                try {
                    file.seek(offset);
                    file.write(data);
                    file.getFD().sync();
                } catch (Exception e) {
                    file.setLength(current);
                    throw e;
                }
                return status(row, end, "uploading");
            }
        }
    }

    JSONObject finish(String id) throws Exception {
        synchronized (LOCK) {
            JSONObject row = load(meta(id));
            File dest = target(row);
            Path part = part(dest, id);
            int size = row.getInt("size_bytes");
            if (Files.exists(part, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(part, LinkOption.NOFOLLOW_LINKS)) throw new IllegalStateException("Invalid upload data file");
                if (Files.size(part) != size) throw new IllegalStateException("Upload incomplete. Expected " + size + " bytes");
                if (!ChunkFiles.sha256(part.toFile()).equals(row.getString("sha256"))) throw new IllegalStateException("SHA-256 mismatch. Cancel and restart the upload");
                if (row.getBoolean("overwrite")) Files.move(part, dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                else Files.move(part, dest.toPath());
            } else if (!dest.isFile() || dest.length() != size || !ChunkFiles.sha256(dest).equals(row.getString("sha256"))) {
                throw new IllegalStateException("Upload data is unavailable");
            }
            Files.delete(meta(id).toPath());
            return status(row, size, "complete");
        }
    }

    JSONObject list() throws Exception {
        synchronized (LOCK) {
            JSONArray rows = new JSONArray();
            for (File entry : sessions()) {
                JSONObject row = load(entry);
                try {
                    Path part = part(target(row), row.getString("upload_id"));
                    boolean found = Files.isRegularFile(part, LinkOption.NOFOLLOW_LINKS);
                    rows.put(status(row, found ? Files.size(part) : 0, found ? "uploading" : "verify_or_cancel"));
                } catch (Exception e) {
                    rows.put(status(row, 0, "destination_unavailable"));
                }
            }
            return Json.obj("uploads", rows);
        }
    }

    JSONObject cancel(String id) throws Exception {
        synchronized (LOCK) {
            JSONObject row = load(meta(id));
            Files.deleteIfExists(part(target(row), id));
            Files.delete(meta(id).toPath());
            return status(row, 0, "canceled");
        }
    }

    private File[] sessions() {
        File[] entries = dir.listFiles((parent, name) -> name.matches(ID + "\\.json"));
        return entries == null ? new File[0] : entries;
    }

    private File meta(String id) {
        if (!id.matches(ID)) throw new IllegalArgumentException("Invalid upload ID");
        return new File(dir, id + ".json");
    }

    private static JSONObject load(File entry) throws Exception {
        if (!entry.isFile()) throw new IllegalArgumentException("Unknown upload ID. Check the destination if a previous finish reply was lost");
        return new JSONObject(new String(Files.readAllBytes(entry.toPath()), StandardCharsets.UTF_8));
    }

    private File target(JSONObject row) throws Exception {
        File dest = resolve.target(row.getString("root"), row.getString("path"));
        if (!dest.getPath().equals(row.getString("target"))) throw new IllegalStateException("Upload destination changed");
        return dest;
    }

    private static Path part(File dest, String id) {
        return new File(dest.getParentFile(), ".android-mcp-upload-" + id + ".part").toPath();
    }

    private static JSONObject status(JSONObject row, long offset, String state) throws Exception {
        return Json.obj("upload_id", row.getString("upload_id"), "root", row.getString("root"), "path", row.getString("path"),
            "next_offset", offset, "size_bytes", row.getInt("size_bytes"), "sha256", row.getString("sha256"), "state", state,
            "max_chunk_bytes", ChunkFiles.CHUNK);
    }
}
