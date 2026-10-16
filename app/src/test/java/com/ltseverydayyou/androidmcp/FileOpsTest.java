package com.ltseverydayyou.androidmcp;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.util.Base64;
import static org.junit.Assert.*;

public class FileOpsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private JSONObject req(String op, String path) { return Json.obj("op", op, "base", temp.getRoot().getPath(), "path", path); }
    @Test public void storageRootCanBeListed() throws Exception {
        temp.newFile("photo.jpg");
        JSONObject result = FileOps.execute(req("list", ""));
        assertEquals(1, result.getJSONArray("files").length());
        assertEquals("photo.jpg", result.getJSONArray("files").getJSONObject(0).getString("name"));
    }
    @Test public void traversalAndSymlinksCannotEscapeStorage() throws Exception {
        for (String path : new String[]{"../escape", "/etc/passwd"}) {
            try { FileOps.resolve(temp.getRoot().getPath(), path); fail("Path escaped storage"); }
            catch (IllegalArgumentException expected) { }
        }
        File other = Files.createTempDirectory("other-root").toFile();
        try {
            Files.createSymbolicLink(new File(temp.getRoot(), "outside").toPath(), other.toPath());
            try { FileOps.resolve(temp.getRoot().getPath(), "outside/item"); fail("Symlink escaped storage"); }
            catch (IllegalArgumentException expected) { }
        } finally { other.delete(); }
    }
    @Test public void filesystemAcceptsAbsolutePaths() throws Exception {
        File file = temp.newFile("a.txt");
        assertEquals(file.getCanonicalFile(), FileOps.resolve(null, file.getAbsolutePath()));
        try { FileOps.resolve(null, "relative"); fail("Relative filesystem path accepted"); }
        catch (IllegalArgumentException expected) { }
    }
    @Test public void binaryRoundTripAndOverwriteProtection() throws Exception {
        byte[] bytes = new byte[]{0, 1, 34, 39, -1, 10};
        JSONObject write = req("write", "nested/quotes ' ; $ file.bin");
        write.put("content", Base64.getEncoder().encodeToString(bytes));
        FileOps.execute(write);
        JSONObject read = req("read", "nested/quotes ' ; $ file.bin"); read.put("base64", true);
        assertArrayEquals(bytes, Base64.getDecoder().decode(FileOps.execute(read).getString("content")));
        try { FileOps.execute(write); fail("Existing file overwritten without flag"); }
        catch (IllegalArgumentException expected) { }
        write.put("overwrite", true); FileOps.execute(write);
    }
    @Test public void readAndListLimitsAreReported() throws Exception {
        Files.write(temp.newFile("a").toPath(), new byte[20]); temp.newFile("b");
        JSONObject read = req("read", "a"); read.put("limit", 5); read.put("base64", true);
        JSONObject result = FileOps.execute(read);
        assertTrue(result.getBoolean("truncated")); assertEquals(5, Base64.getDecoder().decode(result.getString("content")).length);
        JSONObject list = req("list", ""); list.put("limit", 1);
        assertTrue(FileOps.execute(list).getBoolean("truncated"));
        list.put("offset", 1); assertEquals(1, FileOps.execute(list).getJSONArray("files").length());
    }
    @Test public void deleteRejectsDirectoriesAndStorageRoot() throws Exception {
        temp.newFolder("folder");
        for (String path : new String[]{"", "folder"}) {
            try { FileOps.execute(req("delete", path)); fail("Directory deleted"); }
            catch (IllegalArgumentException expected) { }
        }
        temp.newFile("remove.txt"); assertTrue(FileOps.execute(req("delete", "remove.txt")).getBoolean("success"));
    }
    @Test public void filesystemDeleteRemovesLinkAndPreservesTarget() throws Exception {
        File target = temp.newFile("keep.txt");
        File link = new File(temp.getRoot(), "link.txt");
        Files.createSymbolicLink(link.toPath(), target.toPath());
        FileOps.execute(Json.obj("op", "delete", "base", null, "path", link.getAbsolutePath()));
        assertTrue(target.exists()); assertFalse(Files.exists(link.toPath()));
    }
}
