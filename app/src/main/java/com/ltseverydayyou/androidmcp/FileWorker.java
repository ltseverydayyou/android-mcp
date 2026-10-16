package com.ltseverydayyou.androidmcp;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public final class FileWorker {
    public static void main(String[] args) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
            while ((n = System.in.read(buf)) != -1) {
                if (out.size() + n > 500000) throw new IllegalArgumentException("File request is too large");
                out.write(buf, 0, n);
            }
            JSONObject req = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            System.out.println(FileOps.execute(req));
        } catch (Throwable e) { System.out.println(Json.obj("error", e.getClass().getSimpleName() + ": " + e.getMessage())); }
    }
}
