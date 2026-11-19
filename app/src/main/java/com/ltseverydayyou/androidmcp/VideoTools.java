package com.ltseverydayyou.androidmcp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.locks.ReentrantLock;

final class VideoTools {
    static final String[] NAMES = {"inspect_video", "get_video_frames", "capture_screen_video", "get_live_frames", "detect_motion", "compare_frames"};
    static final int MAX_FRAMES = 8;
    static final int MAX_IMAGE_BYTES = 1_500_000;
    static final long MAX_PIXELS = 16_777_216;
    static final ReentrantLock LOCK = new ReentrantLock();
    private final Context ctx;
    private final FileStore files;
    private final AppState state;

    VideoTools(Context ctx, FileStore files, AppState state) {
        this.ctx = ctx; this.files = files; this.state = state;
    }

    static boolean handles(String name) {
        for (String n : NAMES) if (n.equals(name)) return true;
        return false;
    }

    static int integer(JSONObject a, String key, int def, int min, int max) {
        double n = number(a, key, def, min, max);
        if (n != (int)n) throw new IllegalArgumentException(key + " must be an integer");
        return (int)n;
    }

    static double number(JSONObject a, String key, double def, double min, double max) {
        Object v = a.opt(key);
        if (v == null) return def;
        if (!(v instanceof Number)) throw new IllegalArgumentException(key + " must be numeric");
        double n = ((Number)v).doubleValue();
        if (!Double.isFinite(n) || n < min || n > max) throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        return n;
    }

    private File local(String root, String path, boolean output) throws Exception {
        if (path == null || path.isEmpty()) throw new IllegalArgumentException("File path required");
        File f;
        if (root.equals("workspace")) f = files.file(path);
        else if (root.equals("storage")) {
            if (!FileStore.allAccess(ctx)) throw new IllegalStateException("Grant All files access, or use root=workspace");
            f = FileOps.resolve(Environment.getExternalStorageDirectory().getAbsolutePath(), path);
        } else throw new IllegalArgumentException("Video tools support workspace and storage only");
        if (output) {
            if (!f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".mp4")) throw new IllegalArgumentException("Recording path must end in .mp4");
            if (!f.getParentFile().isDirectory()) throw new IllegalArgumentException("Output parent directory must exist");
            if (f.isDirectory()) throw new IllegalArgumentException("Recording path is a directory");
        } else if (!f.isFile() || !f.canRead()) throw new IllegalArgumentException("Cannot read local file: " + path);
        return f;
    }

    private File input(JSONObject a, String key) throws Exception {
        return local(a.optString("root", "workspace"), a.getString(key), false);
    }

    private static String metadata(MediaMetadataRetriever r, int key) { return r.extractMetadata(key); }
    private static long longMeta(MediaMetadataRetriever r, int key, long fallback) {
        try { return Long.parseLong(metadata(r, key)); } catch (Exception e) { return fallback; }
    }
    private static double doubleMeta(MediaMetadataRetriever r, int key, double fallback) {
        try { return Double.parseDouble(metadata(r, key)); } catch (Exception e) { return fallback; }
    }

    private static final class Video implements AutoCloseable {
        final MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        final long durationMs;
        final int width, height, rotation;
        final long frames;
        final double fps;
        final String codec;
        final int audioTracks;
        Video(File f) throws Exception {
            try {
                retriever.setDataSource(f.getAbsolutePath());
                width = (int)longMeta(retriever, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, 0);
                height = (int)longMeta(retriever, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, 0);
                rotation = (int)longMeta(retriever, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, 0);
                if (width <= 0 || height <= 0 || (long)width * height > MAX_PIXELS) throw new IllegalArgumentException("No supported video track, or video exceeds pixel limit");
                durationMs = longMeta(retriever, MediaMetadataRetriever.METADATA_KEY_DURATION, -1);
                frames = Build.VERSION.SDK_INT >= 28 ? longMeta(retriever, MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT, -1) : -1;
                double rate = doubleMeta(retriever, MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE, -1);
                String mime = null;
                int audio = 0;
                MediaExtractor extractor = new MediaExtractor();
                try {
                    extractor.setDataSource(f.getAbsolutePath());
                    for (int i = 0; i < extractor.getTrackCount(); i++) {
                        MediaFormat fmt = extractor.getTrackFormat(i);
                        String type = fmt.getString(MediaFormat.KEY_MIME);
                        if (type != null && type.startsWith("video/") && mime == null) {
                            mime = type;
                            if (rate <= 0 && fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                                try { rate = fmt.getInteger(MediaFormat.KEY_FRAME_RATE); } catch (Exception ignored) { try { rate = fmt.getFloat(MediaFormat.KEY_FRAME_RATE); } catch (Exception ignoredAgain) {} }
                            }
                        } else if (type != null && type.startsWith("audio/")) audio++;
                    }
                } finally { extractor.release(); }
                codec = mime; audioTracks = audio;
                fps = frames > 0 && durationMs > 0 ? frames * 1000.0 / durationMs : rate;
            } catch (Throwable e) {
                try { retriever.release(); } catch (Exception ignored) {}
                throw e;
            }
        }
        @Override public void close() throws Exception { retriever.release(); }
        JSONObject info(File f) {
            return Json.obj("path", f.getAbsolutePath(), "bytes", f.length(), "duration_seconds", durationMs >= 0 ? durationMs / 1000.0 : null,
                "width", width, "height", height, "rotation_degrees", rotation, "codec", codec,
                "fps_average", fps > 0 && Double.isFinite(fps) ? fps : null, "frame_count", frames >= 0 ? frames : null,
                "audio_streams", audioTracks, "backend", "Android MediaMetadataRetriever");
        }
        Bitmap frame(double sec, Integer index, int maxW, int maxH) {
            if (index == null && durationMs >= 0 && sec * 1000 >= durationMs) return null;
            if (index != null && frames >= 0 && index >= frames) return null;
            Bitmap bitmap;
            if (index != null) {
                if (Build.VERSION.SDK_INT < 28) throw new IllegalStateException("Exact frame indices require Android 9+; use timestamps");
                try { bitmap = retriever.getFrameAtIndex(index); }
                catch (IllegalArgumentException e) { if (frames < 0) return null; throw e; }
            } else {
                int w = rotation == 90 || rotation == 270 ? height : width;
                int h = rotation == 90 || rotation == 270 ? width : height;
                double scale = Math.min(1.0, Math.min((double)maxW / w, (double)maxH / h));
                long us = Math.round(sec * 1_000_000);
                if (Build.VERSION.SDK_INT >= 27)
                    bitmap = retriever.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, Math.max(1, (int)(w * scale)), Math.max(1, (int)(h * scale)));
                else bitmap = retriever.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
            }
            if (bitmap == null) throw new IllegalStateException("Decoder returned no frame");
            return fit(bitmap, maxW, maxH);
        }
    }

    static Bitmap fit(Bitmap b, int w, int h) {
        double factor = Math.min(1.0, Math.min((double)w / b.getWidth(), (double)h / b.getHeight()));
        Bitmap scaled = b;
        try {
            if (factor < 1) scaled = Bitmap.createScaledBitmap(b, Math.max(1, (int)(b.getWidth() * factor)), Math.max(1, (int)(b.getHeight() * factor)), true);
            if (scaled.getConfig() != Bitmap.Config.ARGB_8888) {
                Bitmap copy = scaled.copy(Bitmap.Config.ARGB_8888, false);
                if (copy == null) throw new IllegalStateException("Could not convert bitmap");
                if (scaled != b) scaled.recycle();
                scaled = copy;
            }
            return scaled;
        } finally {
            if (scaled != b) b.recycle();
        }
    }

    private static final class Batch {
        final JSONArray items = new JSONArray();
        int bytes;
        void add(Bitmap b, int quality) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!b.compress(Bitmap.CompressFormat.JPEG, quality, out)) throw new IllegalStateException("JPEG encoding failed");
            byte[] data = out.toByteArray();
            bytes += data.length;
            if (bytes > MAX_IMAGE_BYTES) throw new IllegalArgumentException("Image batch exceeds 1.5 MB; request fewer or smaller frames");
            items.put(Json.obj("type", "image", "mimeType", "image/jpeg", "data", Base64.encodeToString(data, Base64.NO_WRAP)));
        }
        JSONObject result(JSONObject meta) throws Exception {
            JSONArray content = Json.arr(Json.obj("type", "text", "text", meta.toString()));
            for (int i = 0; i < items.length(); i++) content.put(items.get(i));
            return Json.obj("content", content, "structuredContent", meta);
        }
    }

    private static JSONObject text(JSONObject meta) {
        return Json.obj("content", Json.arr(Json.obj("type", "text", "text", meta.toString())), "structuredContent", meta);
    }

    JSONObject call(String name, JSONObject a) throws Exception {
        if (!LOCK.tryLock()) throw new IllegalStateException("Another video operation is active");
        try {
            switch (name) {
                case "inspect_video":
                    File f = input(a, "path");
                    try (Video video = new Video(f)) { return text(video.info(f)); }
                case "get_video_frames": return frames(a);
                case "get_live_frames": return live(a);
                case "capture_screen_video": return text(record(a));
                case "compare_frames": return compare(a);
                case "detect_motion": return text(motion(a));
                default: throw new IllegalArgumentException("Unknown video tool");
            }
        } finally { LOCK.unlock(); }
    }

    private JSONObject frames(JSONObject a) throws Exception {
        File f = input(a, "path");
        int count = integer(a, "count", 4, 1, MAX_FRAMES);
        int w = integer(a, "max_width", 960, 64, 1920), h = integer(a, "max_height", 540, 64, 1920);
        int quality = integer(a, "jpeg_quality", 78, 30, 95);
        double start = number(a, "start_seconds", 0, 0, 86400);
        double interval = number(a, "interval_seconds", 0.25, 0.001, 3600);
        Integer index = a.has("frame_index") ? integer(a, "frame_index", 0, 0, 1_000_000) : null;
        int step = integer(a, "frame_step", 1, 1, 10000);
        Batch batch = new Batch();
        JSONArray rows = new JSONArray();
        long deadline = SystemClock.elapsedRealtime() + 25_000;
        try (Video video = new Video(f)) {
            for (int i = 0; i < count; i++) {
                if (SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("Video decoding exceeded time budget");
                int idx = index == null ? 0 : index + i * step;
                double sec = start + interval * i;
                Bitmap b = video.frame(sec, index == null ? null : idx, w, h);
                if (b == null) break;
                try {
                    batch.add(b, quality);
                    rows.put(Json.obj("frame_index", index == null ? null : idx,
                        "requested_timestamp_seconds", index == null ? sec : null,
                        "timestamp_seconds", null, "width", b.getWidth(), "height", b.getHeight()));
                } finally { b.recycle(); }
            }
        }
        return batch.result(Json.obj("path", f.getAbsolutePath(), "frames", rows, "returned", rows.length(), "requested", count,
            "end_of_video", rows.length() < count, "mode", index == null ? "nearest_timestamp" : "exact_frame_index",
            "timing_note", "Android returns the nearest decoded frame for timestamp requests; exact decoded presentation timestamp is not exposed by this API."));
    }

    private ScreenService screen() {
        if (!state.running || ScreenService.live == null || Build.VERSION.SDK_INT < 30) throw new IllegalStateException("Enable Android MCP Accessibility; screen capture requires Android 11+");
        return ScreenService.live;
    }

    private Bitmap grab(int w, int h) throws Exception {
        return screen().captureBitmap(w, h);
    }

    private static void pauseUntil(long time) throws InterruptedException {
        long ms = time - SystemClock.elapsedRealtime();
        if (ms > 0) Thread.sleep(ms);
    }

    private File systemRecording(double duration, int maxW, int maxH) throws Exception {
        screen();
        if (!state.prefs.getBoolean("shell", false) || !state.priv.ready())
            throw new IllegalStateException("High-FPS capture requires enabled command tools and granted Shizuku; use accessibility mode otherwise");
        File[] dirs = ctx.getExternalMediaDirs();
        File dir = null;
        for (File candidate : dirs) if (candidate != null && (candidate.isDirectory() || candidate.mkdirs())) { dir = candidate; break; }
        if (dir == null) throw new IllegalStateException("App external media directory is unavailable");
        File temp = File.createTempFile(".mcp-video-", ".mp4", dir);
        try {
            if (!temp.delete()) throw new IllegalStateException("Could not prepare recording file");
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            android.view.WindowManager wm = (android.view.WindowManager)ctx.getSystemService(Context.WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(dm);
            double scale = Math.min(1.0, Math.min((double)maxW/dm.widthPixels, (double)maxH/dm.heightPixels));
            int w = Math.max(16, (int)(dm.widthPixels * scale) / 16 * 16);
            int h = Math.max(16, (int)(dm.heightPixels * scale) / 16 * 16);
            int secs = (int)Math.ceil(duration);
            String path = "'" + temp.getAbsolutePath().replace("'", "'\\''") + "'";
            JSONObject result = state.priv.run("exec /system/bin/screenrecord --size " + w + "x" + h +
                " --bit-rate 4000000 --time-limit " + secs + " " + path, "shizuku", (secs + 8) * 1000, 4096);
            if (result.optBoolean("timedOut") || result.optInt("exitCode", -1) != 0 || !temp.isFile() || temp.length() <= 0)
                throw new IllegalStateException("Android screenrecord failed: " + Json.clip(result.optString("output"), 400));
            return temp;
        } catch (Throwable e) { temp.delete(); throw e; }
    }

    private JSONObject fastLive(JSONObject a) throws Exception {
        int count = integer(a, "count", 4, 1, MAX_FRAMES);
        double fps = number(a, "fps", 10, 1, 30);
        int w = integer(a, "max_width", 960, 64, 1280), h = integer(a, "max_height", 540, 64, 1280);
        int quality = integer(a, "jpeg_quality", 78, 30, 95);
        File temp = systemRecording(Math.max(1, count / fps + 0.25), w, h);
        try (Video video = new Video(temp)) {
            Batch batch = new Batch();
            JSONArray rows = new JSONArray();
            for (int i = 0; i < count; i++) {
                double sec = i / fps;
                Bitmap b = video.frame(sec, null, w, h);
                if (b == null) break;
                try {
                    batch.add(b, quality);
                    rows.put(Json.obj("requested_timestamp_seconds", sec, "timestamp_seconds", null, "width", b.getWidth(), "height", b.getHeight()));
                } finally { b.recycle(); }
            }
            return batch.result(Json.obj("frames", rows, "returned", rows.length(), "requested_fps", fps,
                "recorded_fps_average", video.fps > 0 ? video.fps : null, "capture_method", "shizuku_screenrecord",
                "timing_note", "Frames sampled from a just-recorded clip; requested timestamps are nearest-frame seeks, not exact PTS."));
        } finally { temp.delete(); }
    }

    private JSONObject live(JSONObject a) throws Exception {
        if ("shizuku".equals(a.optString("backend", "accessibility"))) return fastLive(a);
        int count = integer(a, "count", 4, 1, MAX_FRAMES);
        double fps = number(a, "fps", 2, 0.5, 2);
        int w = integer(a, "max_width", 960, 64, 1920), h = integer(a, "max_height", 540, 64, 1920);
        int quality = integer(a, "jpeg_quality", 78, 30, 95);
        Batch batch = new Batch();
        JSONArray rows = new JSONArray();
        long start = SystemClock.elapsedRealtime(), next = start;
        for (int i = 0; i < count; i++) {
            pauseUntil(next);
            long when = SystemClock.elapsedRealtime();
            Bitmap b = grab(w, h);
            try {
                batch.add(b, quality);
                rows.put(Json.obj("timestamp_seconds", (when - start) / 1000.0, "width", b.getWidth(), "height", b.getHeight()));
            } finally { b.recycle(); }
            next = when + (long)Math.ceil(1000 / fps);
        }
        double elapsed = rows.length() > 1 ? rows.getJSONObject(rows.length() - 1).getDouble("timestamp_seconds") : 0;
        return batch.result(Json.obj("frames", rows, "returned", rows.length(), "requested_fps", fps,
            "observed_fps", elapsed > 0 ? (rows.length() - 1) / elapsed : null, "capture_method", "accessibility", "max_fps", 2));
    }

    private static int clamp(int value) { return Math.max(0, Math.min(255, value)); }
    private static void plane(Image.Plane plane, byte[] bytes, int width, int height) {
        ByteBuffer buf = plane.getBuffer();
        int base = buf.position(), row = plane.getRowStride(), pixel = plane.getPixelStride();
        for (int y = 0; y < height; y++) {
            int off = base + y * row;
            for (int x = 0; x < width; x++) buf.put(off + x * pixel, bytes[y * width + x]);
        }
    }
    private static void fillYuv(Bitmap b, Image im, int width, int height) {
        int[] px = new int[width * height];
        b.getPixels(px, 0, width, 0, 0, width, height);
        byte[] y = new byte[width * height], u = new byte[width * height / 4], v = new byte[u.length];
        for (int row = 0; row < height; row++) for (int col = 0; col < width; col++) {
            int i = row * width + col, p = px[i], r = p >> 16 & 255, g = p >> 8 & 255, bl = p & 255;
            y[i] = (byte)clamp(((66*r + 129*g + 25*bl + 128) >> 8) + 16);
            if ((row & 1) == 0 && (col & 1) == 0) {
                int j = row / 2 * (width / 2) + col / 2;
                u[j] = (byte)clamp(((-38*r - 74*g + 112*bl + 128) >> 8) + 128);
                v[j] = (byte)clamp(((112*r - 94*g - 18*bl + 128) >> 8) + 128);
            }
        }
        Image.Plane[] p = im.getPlanes();
        if (p.length != 3) throw new IllegalStateException("Encoder does not expose YUV420 planes");
        plane(p[0], y, width, height); plane(p[1], u, width/2, height/2); plane(p[2], v, width/2, height/2);
    }

    private static final class Encoder implements AutoCloseable {
        final MediaCodec codec;
        final MediaMuxer mux;
        final int width, height;
        int track = -1;
        boolean started, eos;
        Encoder(File out, int w, int h, int fps) throws Exception {
            width = w; height = h;
            MediaCodec c = MediaCodec.createEncoderByType("video/avc");
            MediaMuxer m = null;
            try {
                MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", w, h);
                fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
                fmt.setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000);
                fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
                fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                c.start();
                m = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } catch (Throwable e) {
                try { c.release(); } catch (Exception ignored) {}
                if (m != null) try { m.release(); } catch (Exception ignored) {}
                throw e;
            }
            codec = c; mux = m;
        }
        void drain(boolean finish) throws Exception {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (!eos) {
                int idx = codec.dequeueOutputBuffer(info, finish ? 10000 : 0);
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!finish) return;
                    if (SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("Encoder did not finish");
                    continue;
                }
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (started) throw new IllegalStateException("Encoder changed format twice");
                    track = mux.addTrack(codec.getOutputFormat()); mux.start(); started = true; continue;
                }
                if (idx < 0) continue;
                try {
                    ByteBuffer data = codec.getOutputBuffer(idx);
                    if (data != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!started) throw new IllegalStateException("Encoder output format missing");
                        data.position(info.offset); data.limit(info.offset + info.size); mux.writeSampleData(track, data, info);
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eos = true;
                } finally { codec.releaseOutputBuffer(idx, false); }
            }
        }
        int input() throws Exception {
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (SystemClock.elapsedRealtime() < deadline) {
                drain(false);
                int idx = codec.dequeueInputBuffer(10000);
                if (idx >= 0) return idx;
            }
            throw new IllegalStateException("Encoder input timed out");
        }
        void frame(Bitmap bitmap, long pts) throws Exception {
            Bitmap b = bitmap;
            try {
                if (b.getWidth() != width || b.getHeight() != height) b = Bitmap.createScaledBitmap(b, width, height, true);
                int idx = input();
                Image image = codec.getInputImage(idx);
                if (image == null) throw new IllegalStateException("Encoder does not support flexible YUV input");
                try { fillYuv(b, image, width, height); }
                finally { image.close(); }
                codec.queueInputBuffer(idx, 0, width * height * 3 / 2, pts, 0);
                drain(false);
            } finally { if (b != bitmap) b.recycle(); }
        }
        void finish(long pts) throws Exception {
            codec.queueInputBuffer(input(), 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drain(true);
            if (!started) throw new IllegalStateException("No encoded frames");
            mux.stop(); started = false;
        }
        @Override public void close() {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            if (started) try { mux.stop(); } catch (Exception ignored) {}
            try { mux.release(); } catch (Exception ignored) {}
        }
    }

    private JSONObject record(JSONObject a) throws Exception {
        screen();
        File out = local(a.optString("root", "workspace"), a.getString("save_path"), true);
        boolean overwrite = a.optBoolean("overwrite");
        if (out.exists() && !overwrite) throw new IllegalArgumentException("File exists; set overwrite=true");
        double duration = number(a, "duration_seconds", 5, 1, 20);
        if ("shizuku".equals(a.optString("backend", "accessibility"))) {
            int requested = integer(a, "fps", 30, 1, 60);
            int sw = integer(a, "max_width", 1280, 64, 1920), sh = integer(a, "max_height", 720, 64, 1920);
            File captured = systemRecording(duration, sw, sh);
            File temp = File.createTempFile(".mcp-video-", ".mp4", out.getParentFile());
            try {
                JSONObject meta;
                try (Video video = new Video(captured)) { meta = video.info(captured); }
                Files.copy(captured.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                if (overwrite) Files.move(temp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else Files.move(temp.toPath(), out.toPath());
                meta.put("path", out.getAbsolutePath()); meta.put("bytes", out.length());
                meta.put("requested_fps", requested); meta.put("fps_controlled", false);
                meta.put("observed_fps", meta.opt("fps_average")); meta.put("audio", false); meta.put("capture_method", "shizuku_screenrecord");
                meta.put("frames", meta.opt("frame_count"));
                return meta;
            } finally { captured.delete(); temp.delete(); }
        }
        int fps = integer(a, "fps", 2, 1, 2);
        int w = integer(a, "max_width", 960, 64, 1280), h = integer(a, "max_height", 720, 64, 1280);
        File temp = File.createTempFile(".mcp-video-", ".mp4", out.getParentFile());
        int frames = 0, width = 0, height = 0;
        long start = SystemClock.elapsedRealtime(), last = 0, next = start;
        Encoder encoder = null;
        try {
            while (frames < Math.ceil(duration * fps)) {
                pauseUntil(next);
                long now = SystemClock.elapsedRealtime();
                if (frames > 0 && now - start >= duration * 1000) break;
                Bitmap b = grab(w, h);
                try {
                    if (encoder == null) {
                        width = Math.max(2, b.getWidth() / 2 * 2); height = Math.max(2, b.getHeight() / 2 * 2);
                        encoder = new Encoder(temp, width, height, fps);
                    }
                    last = frames == 0 ? 0 : (now - start) * 1000;
                    encoder.frame(b, last);
                    frames++;
                } finally { b.recycle(); }
                next = now + 1000 / fps;
            }
            if (encoder == null || frames == 0) throw new IllegalStateException("No captured frames");
            encoder.finish(last + 1_000_000 / fps);
            encoder.close(); encoder = null;
            if (temp.length() <= 0) throw new IllegalStateException("Empty recording");
            if (overwrite) Files.move(temp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temp.toPath(), out.toPath());
            return Json.obj("path", out.getAbsolutePath(), "bytes", out.length(), "frames", frames, "width", width, "height", height,
                "requested_fps", fps, "observed_fps", last > 0 ? (frames - 1) * 1_000_000.0 / last : null,
                "duration_seconds", last / 1_000_000.0 + 1.0 / fps, "audio", false, "capture_method", "accessibility");
        } finally {
            if (encoder != null) encoder.close();
            temp.delete();
        }
    }

    static JSONObject delta(int[] a, int[] b, int w, int h, int threshold, int[] mask) {
        if (a.length != b.length || a.length != w*h) throw new IllegalArgumentException("Mismatched frame dimensions");
        int changed = 0, left = w, top = h, right = 0, bottom = 0;
        long total = 0;
        for (int i = 0; i < a.length; i++) {
            int r = Math.abs((a[i] >> 16 & 255) - (b[i] >> 16 & 255));
            int g = Math.abs((a[i] >> 8 & 255) - (b[i] >> 8 & 255));
            int bl = Math.abs((a[i] & 255) - (b[i] & 255));
            total += r + g + bl;
            boolean on = Math.max(r, Math.max(g, bl)) >= threshold;
            if (mask != null) mask[i] = on ? 0xffffffff : 0xff000000;
            if (on) {
                changed++; int x = i % w, y = i / w;
                left = Math.min(left, x); top = Math.min(top, y); right = Math.max(right, x + 1); bottom = Math.max(bottom, y + 1);
            }
        }
        return Json.obj("width", w, "height", h, "changed_fraction", changed / (double)a.length,
            "mean_absolute_difference", total / (a.length * 765.0),
            "changed_bbox", changed == 0 ? null : Json.arr(left, top, right, bottom));
    }

    private static int[] pixels(Bitmap b) {
        int[] px = new int[b.getWidth()*b.getHeight()];
        b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        return px;
    }

    private static Bitmap imageOrVideo(File f, double sec, int w, int h) throws Exception {
        BitmapFactory.Options opts = new BitmapFactory.Options(); opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        if (opts.outWidth > 0 && opts.outHeight > 0) {
            if ((long)opts.outWidth * opts.outHeight > MAX_PIXELS) throw new IllegalArgumentException("Image exceeds pixel limit");
            opts.inJustDecodeBounds = false; opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            while (opts.outWidth / Math.max(1, opts.inSampleSize) > w * 2 || opts.outHeight / Math.max(1, opts.inSampleSize) > h * 2)
                opts.inSampleSize = Math.max(1, opts.inSampleSize) * 2;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
            if (b == null) throw new IllegalArgumentException("Could not decode image");
            return fit(b, w, h);
        }
        try (Video video = new Video(f)) {
            Bitmap b = video.frame(sec, null, w, h);
            if (b == null) throw new IllegalArgumentException("Timestamp is past the end of the video");
            return b;
        }
    }

    private JSONObject compare(JSONObject a) throws Exception {
        File p = input(a, "path_a");
        File q = a.has("path_b") && !a.getString("path_b").isEmpty() ? input(a, "path_b") : p;
        double ta = number(a, "timestamp_a", 0, 0, 86400), tb = number(a, "timestamp_b", 1, 0, 86400);
        int w = integer(a, "max_width", 960, 64, 1920), h = integer(a, "max_height", 540, 64, 1920);
        int threshold = integer(a, "threshold", 20, 1, 255);
        Bitmap first = imageOrVideo(p, ta, w, h), second = null, mask = null;
        try {
            second = imageOrVideo(q, tb, w, h);
            if (first.getWidth() != second.getWidth() || first.getHeight() != second.getHeight()) throw new IllegalArgumentException("Frames must have equal dimensions");
            boolean include = a.optBoolean("include_images", true);
            int[] x = pixels(first), y = pixels(second), m = include ? new int[x.length] : null;
            JSONObject meta = delta(x, y, first.getWidth(), first.getHeight(), threshold, m);
            meta.put("path_a", p.getAbsolutePath()); meta.put("path_b", q.getAbsolutePath()); meta.put("threshold", threshold);
            meta.put("requested_timestamp_a", ta); meta.put("requested_timestamp_b", tb);
            Batch batch = new Batch();
            if (include) {
                mask = Bitmap.createBitmap(m, first.getWidth(), first.getHeight(), Bitmap.Config.ARGB_8888);
                batch.add(first, 78); batch.add(second, 78); batch.add(mask, 78);
            }
            return batch.result(meta);
        } finally { first.recycle(); if (second != null) second.recycle(); if (mask != null) mask.recycle(); }
    }

    private JSONObject motion(JSONObject a) throws Exception {
        File f = input(a, "path");
        double start = number(a, "start_seconds", 0, 0, 86400), duration = number(a, "duration_seconds", 5, 0.1, 30);
        double fps = number(a, "sample_fps", 3, 0.5, 10), min = number(a, "min_changed_fraction", 0.01, 0, 1);
        int threshold = integer(a, "threshold", 20, 1, 255);
        int w = integer(a, "max_width", 480, 64, 960), h = integer(a, "max_height", 360, 64, 960);
        int count = (int)Math.ceil(duration * fps);
        if (count > 60) throw new IllegalArgumentException("Motion analysis is limited to 60 samples; shorten the range or lower sample_fps");
        JSONArray rows = new JSONArray();
        int[] prev = null; int pw = 0, ph = 0, samples = 0, changes = 0; double prevSec = 0;
        long deadline = SystemClock.elapsedRealtime() + 25_000;
        try (Video video = new Video(f)) {
            for (int i = 0; i < count; i++) {
                if (SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("Motion decoding exceeded time budget");
                double sec = start + i / fps;
                Bitmap b = video.frame(sec, null, w, h);
                if (b == null) break;
                try {
                    int[] current = pixels(b);
                    if (prev != null) {
                        if (pw != b.getWidth() || ph != b.getHeight()) throw new IllegalArgumentException("Video frame dimensions changed");
                        JSONObject row = delta(prev, current, pw, ph, threshold, null);
                        boolean changed = row.getDouble("changed_fraction") >= min;
                        row.put("from_requested_seconds", prevSec); row.put("to_requested_seconds", sec); row.put("motion", changed);
                        rows.put(row); if (changed) changes++;
                    }
                    prev = current; pw = b.getWidth(); ph = b.getHeight(); prevSec = sec; samples++;
                } finally { b.recycle(); }
            }
        }
        return Json.obj("path", f.getAbsolutePath(), "comparisons", rows, "samples", samples, "motion_count", changes,
            "threshold", threshold, "sample_fps", fps, "timestamp_mode", "nearest_frame");
    }
}
