package com.ltseverydayyou.androidmcp;

import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class UploadStoreTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static String hash(byte[] data) throws Exception {
        return ChunkFiles.hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String encode(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }

    @Test public void resumeAndRetryChunksBeforePublishingVerifiedFile() throws Exception {
        File meta = tmp.newFolder("meta");
        File dest = new File(tmp.newFolder("files"), "app.apk");
        UploadStore first = new UploadStore(meta, (root, path) -> dest);
        byte[] source = new byte[ChunkFiles.CHUNK * 2 + 17];
        new Random(12).nextBytes(source);
        String id = first.begin("workspace", "app.apk", source.length, hash(source), false).getString("upload_id");
        String start = encode(Arrays.copyOfRange(source, 0, ChunkFiles.CHUNK));
        first.write(id, 0, start);
        assertFalse(dest.exists());
        assertThrows(IllegalStateException.class, () -> first.finish(id));
        UploadStore resumed = new UploadStore(meta, (root, path) -> dest);
        assertEquals(ChunkFiles.CHUNK, resumed.list().getJSONArray("uploads").getJSONObject(0).getInt("next_offset"));
        assertEquals(ChunkFiles.CHUNK, resumed.write(id, 0, start).getInt("next_offset"));
        assertThrows(IllegalArgumentException.class, () -> resumed.write(id, ChunkFiles.CHUNK + 1, encode(new byte[1])));
        for (int offset = ChunkFiles.CHUNK; offset < source.length; offset += ChunkFiles.CHUNK) {
            resumed.write(id, offset, encode(Arrays.copyOfRange(source, offset, Math.min(source.length, offset + ChunkFiles.CHUNK))));
        }
        assertEquals("complete", resumed.finish(id).getString("state"));
        assertEquals(0, resumed.list().getJSONArray("uploads").length());
        assertArrayEquals(source, Files.readAllBytes(dest.toPath()));
        JSONObject tail = ChunkFiles.read(dest, ChunkFiles.CHUNK * 2, ChunkFiles.CHUNK);
        assertTrue(tail.getBoolean("eof"));
        assertEquals(17, tail.getInt("length"));
        assertEquals(source.length, tail.getInt("next_offset"));
    }

    @Test public void failedHashOrNoOverwriteLeavesDestinationIntact() throws Exception {
        File dest = new File(tmp.newFolder("files"), "app.apk");
        UploadStore store = new UploadStore(tmp.newFolder("meta"), (root, path) -> dest);
        byte[] original = {1, 2};
        Files.write(dest.toPath(), original);
        assertThrows(IllegalArgumentException.class, () -> store.begin("workspace", "app.apk", 1, hash(new byte[]{1}), false));
        String id = store.begin("workspace", "app.apk", 1, hash(new byte[]{1}), true).getString("upload_id");
        store.write(id, 0, encode(new byte[]{2}));
        assertThrows(IllegalStateException.class, () -> store.finish(id));
        assertArrayEquals(original, Files.readAllBytes(dest.toPath()));
        store.cancel(id);
        assertEquals(0, store.list().getJSONArray("uploads").length());
    }
}
