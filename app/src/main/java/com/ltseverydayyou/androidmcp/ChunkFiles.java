package com.ltseverydayyou.androidmcp;

import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

final class ChunkFiles {
    static final int CHUNK = 262144;
    static final int MAX_FILE = 512 * 1024 * 1024;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static JSONObject stat(File file) throws Exception {
        BasicFileAttributes info = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        return Json.obj("path", file.getPath(), "directory", info.isDirectory(), "regular_file", info.isRegularFile(),
            "size_bytes", info.size(), "modified_ms", info.lastModifiedTime().toMillis());
    }

    static JSONObject read(File file, int offset, int length) throws Exception {
        if (!file.isFile()) throw new IllegalArgumentException("Not a regular file");
        if (offset < 0 || length < 1 || length > CHUNK) throw new IllegalArgumentException("Invalid chunk offset or length");
        long modified = file.lastModified();
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long size = in.length();
            if (offset > size) throw new IllegalArgumentException("Offset is beyond the end of the file");
            byte[] data = new byte[(int) Math.min(length, size - offset)];
            in.seek(offset);
            in.readFully(data);
            if (size != in.length() || modified != file.lastModified()) throw new IllegalStateException("File changed while reading");
            long next = (long) offset + data.length;
            return Json.obj("path", file.getPath(), "offset", offset, "length", data.length, "size_bytes", size,
                "modified_ms", modified, "next_offset", next, "eof", next == size, "data", Base64.getEncoder().encodeToString(data),
                "sha256", hex(MessageDigest.getInstance("SHA-256").digest(data)));
        }
    }

    static String sha256(File file) throws Exception {
        BasicFileAttributes before = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        if (!before.isRegularFile() || before.size() > MAX_FILE) throw new IllegalArgumentException("Provide a regular file up to 512 MiB");
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        long start = System.nanoTime();
        try (InputStream in = Files.newInputStream(file.toPath())) {
            byte[] buf = new byte[65536];
            long total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > before.size() || System.nanoTime() - start > TimeUnit.SECONDS.toNanos(25)) {
                    throw new IllegalStateException("File changed or SHA-256 exceeded 25 seconds");
                }
                hash.update(buf, 0, read);
            }
            if (total != before.size()) throw new IllegalStateException("File changed while hashing");
        }
        BasicFileAttributes after = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        if (after.size() != before.size() || !after.lastModifiedTime().equals(before.lastModifiedTime()) ||
                !java.util.Objects.equals(after.fileKey(), before.fileKey())) throw new IllegalStateException("File changed while hashing");
        return hex(hash.digest());
    }

    static String hex(byte[] data) {
        char[] result = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            int b = data[i] & 255;
            result[i * 2] = HEX[b >>> 4];
            result[i * 2 + 1] = HEX[b & 15];
        }
        return new String(result);
    }
}
