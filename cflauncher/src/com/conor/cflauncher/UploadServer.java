package com.conor.cflauncher;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;

import org.json.JSONArray;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Tiny no-dependency HTTP server so phones on the same WiFi can add slideshow photos with nothing
 * but a web browser. Open http://<stick-ip>:8766, pick photos, they land in /sdcard/Pictures/CleanFrame
 * and the launcher slideshow picks them up live. No app install, no account, no PC. LAN only.
 *
 * Routes:
 *   GET  /            -> the mobile upload page (self-contained HTML)
 *   GET  /list        -> JSON array of current photo filenames
 *   GET  /thumb?name= -> a downscaled JPEG preview of one photo
 *   POST /upload      -> multipart/form-data; saves each image part, returns {"ok":N}
 *   POST /delete      -> body is a filename; removes it, returns {"ok":1}
 */
public class UploadServer {

    public static final int PORT = 8766;

    private final Activity act;
    private final File dir;
    private final Runnable onChange;    // run on the UI thread after the photo set changes
    private final Runnable onShowNow;   // run on the UI thread when a "show now" is requested
    private volatile String showNowFile = null;  // the photo a phone asked to show immediately
    private ServerSocket server;
    private volatile boolean running = false;

    public UploadServer(Activity act, File dir, Runnable onChange, Runnable onShowNow) {
        this.act = act;
        this.dir = dir;
        this.onChange = onChange;
        this.onShowNow = onShowNow;
    }

    /** The photo a phone last asked to "show now" (one-shot; cleared on read). null if none pending. */
    public String consumeShowNow() {
        String s = showNowFile; showNowFile = null; return s;
    }

    public void start() {
        if (running) return;
        running = true;
        new Thread(new Runnable() { public void run() { loop(); } }, "cf-upload").start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception e) {}
    }

    private void loop() {
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress("0.0.0.0", PORT));
            while (running) {
                final Socket s;
                try {
                    s = server.accept();
                } catch (Exception e) {
                    if (!running) break;
                    continue;
                }
                new Thread(new Runnable() { public void run() { handle(s); } }).start();
            }
        } catch (Throwable t) {
            // Port busy or socket not permitted -> the uploader just won't be available.
        }
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(20000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = new BufferedOutputStream(s.getOutputStream());

            // Read the request line + headers (raw bytes up to the blank CRLFCRLF line).
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int p3 = -1, p2 = -1, p1 = -1, cur;
            while ((cur = in.read()) != -1) {
                head.write(cur);
                if (p3 == '\r' && p2 == '\n' && p1 == '\r' && cur == '\n') break;
                p3 = p2; p2 = p1; p1 = cur;
                if (head.size() > 65536) break;
            }
            String headerStr = new String(head.toByteArray(), "UTF-8");
            String[] lines = headerStr.split("\r\n");
            if (lines.length == 0 || lines[0].length() == 0) { s.close(); return; }

            String[] rp = lines[0].split(" ");
            String method = rp.length > 0 ? rp[0] : "";
            String path = rp.length > 1 ? rp[1] : "/";

            int contentLength = 0;
            String contentType = "";
            for (int i = 1; i < lines.length; i++) {
                String ln = lines[i];
                int c = ln.indexOf(':');
                if (c < 0) continue;
                String k = ln.substring(0, c).trim().toLowerCase();
                String v = ln.substring(c + 1).trim();
                if (k.equals("content-length")) { try { contentLength = Integer.parseInt(v); } catch (Exception e) {} }
                else if (k.equals("content-type")) contentType = v;
            }

            if (method.equals("GET") && (path.equals("/") || path.startsWith("/?") || path.equals("/index.html"))) {
                sendBytes(out, "200 OK", "text/html; charset=utf-8", pageBytes());
            } else if (method.equals("GET") && path.startsWith("/list")) {
                sendBytes(out, "200 OK", "application/json", listJson().getBytes("UTF-8"));
            } else if (method.equals("GET") && path.startsWith("/thumb")) {
                serveThumb(out, path);
            } else if (method.equals("GET") && path.startsWith("/photo")) {
                serveFull(out, path);   // full-res original, so the phone can edit an existing photo
            } else if (method.equals("POST") && path.startsWith("/upload")) {
                int n = handleUpload(in, contentLength, contentType);
                sendBytes(out, "200 OK", "application/json", ("{\"ok\":" + n + "}").getBytes("UTF-8"));
                if (n > 0) fireChange();
            } else if (method.equals("POST") && path.startsWith("/delete")) {
                byte[] body = readBody(in, contentLength);
                String name = new String(body, "UTF-8");
                boolean ok = deleteNamed(name);
                sendBytes(out, "200 OK", "application/json", ("{\"ok\":" + (ok ? 1 : 0) + "}").getBytes("UTF-8"));
                if (ok) fireChange();
            } else if (method.equals("POST") && path.startsWith("/live")) {
                // Toggle a photo's "showcase" (live) flag. When ANY photo is showcased, the TV slideshow
                // shows ONLY showcased photos (see LauncherActivity.getWallpapers); when none are, it shows all.
                byte[] body = readBody(in, contentLength);
                String name = new String(body, "UTF-8");
                boolean nowLive = toggleLive(name);
                sendBytes(out, "200 OK", "application/json", ("{\"live\":" + (nowLive ? 1 : 0) + "}").getBytes("UTF-8"));
                fireChange(); // the shown set changed either way -> refresh the slideshow
            } else if (method.equals("POST") && path.startsWith("/shownow")) {
                // Jump the TV slideshow straight to this photo for the normal slide period, then resume.
                byte[] body = readBody(in, contentLength);
                String name = "";
                try { name = sanitize(URLDecoder.decode(new String(body, "UTF-8").trim(), "UTF-8")); } catch (Exception e) {}
                boolean ok = !name.isEmpty() && hasImageExt(name.toLowerCase()) && new File(dir, name).exists();
                if (ok) showNowFile = name;
                sendBytes(out, "200 OK", "application/json", ("{\"ok\":" + (ok ? 1 : 0) + "}").getBytes("UTF-8"));
                if (ok) fireShowNow();
            } else if (method.equals("POST") && path.startsWith("/edit")) {
                // Overwrite an existing photo IN PLACE with an edited (reframed/rotated) version from the
                // phone. Keeps the same filename, so its showcase state and list position are preserved.
                int ok2 = editInPlace(path, in, contentLength);
                sendBytes(out, "200 OK", "application/json", ("{\"ok\":" + ok2 + "}").getBytes("UTF-8"));
                if (ok2 == 1) fireChange();
            } else if (method.equals("POST") && path.startsWith("/revert")) {
                int ok3 = revertToOriginal(path);
                sendBytes(out, "200 OK", "application/json", ("{\"ok\":" + ok3 + "}").getBytes("UTF-8"));
                if (ok3 == 1) fireChange();
            } else {
                sendBytes(out, "404 Not Found", "text/plain", "not found".getBytes("UTF-8"));
            }
            out.flush();
            s.close();
        } catch (Throwable t) {
            android.util.Log.w("UploadServer", "request failed", t);
            try { s.close(); } catch (Exception e) {}
        }
    }

    private void fireChange() {
        try { if (onChange != null) act.runOnUiThread(onChange); } catch (Exception e) {}
    }

    private void fireShowNow() {
        try { if (onShowNow != null) act.runOnUiThread(onShowNow); } catch (Exception e) {}
    }

    // --- upload (multipart/form-data) ---

    private int handleUpload(InputStream in, int len, String contentType) throws Exception {
        if (len <= 0) return 0;
        String boundary = null;
        int bi = contentType.toLowerCase().indexOf("boundary=");
        if (bi >= 0) {
            boundary = contentType.substring(bi + 9).trim();
            int semi = boundary.indexOf(';');
            if (semi >= 0) boundary = boundary.substring(0, semi).trim();
            if (boundary.length() >= 2 && boundary.startsWith("\"") && boundary.endsWith("\""))
                boundary = boundary.substring(1, boundary.length() - 1);
        }
        if (boundary == null || boundary.length() == 0) return 0;

        byte[] body = readBody(in, len);
        byte[] dash = ("--" + boundary).getBytes("UTF-8");
        byte[] crlf4 = {'\r', '\n', '\r', '\n'};
        dir.mkdirs();
        int saved = 0;

        int pos = indexOf(body, dash, 0);
        while (pos >= 0) {
            int start = pos + dash.length;
            if (start + 2 <= body.length && body[start] == '-' && body[start + 1] == '-') break; // closing boundary
            if (start + 2 <= body.length && body[start] == '\r' && body[start + 1] == '\n') start += 2;

            int next = indexOf(body, dash, start);
            if (next < 0) break;
            int contentEnd = next;
            if (contentEnd - 2 >= start && body[contentEnd - 2] == '\r' && body[contentEnd - 1] == '\n') contentEnd -= 2;

            int hdrEnd = indexOf(body, crlf4, start);
            if (hdrEnd >= 0 && hdrEnd < contentEnd) {
                String ph = new String(body, start, hdrEnd - start, "UTF-8");
                int cStart = hdrEnd + 4;
                String fn = filenameFrom(ph);
                if (fn != null && cStart <= contentEnd) {
                    String ct = headerVal(ph, "content-type");
                    fn = sanitize(fn);
                    if (fn.isEmpty()) fn = "photo";
                    if (!hasImageExt(fn.toLowerCase())) fn = fn + extForType(ct);
                    if (hasImageExt(fn.toLowerCase()) && contentEnd > cStart) {
                        try {
                            File outF = uniqueFile(dir, fn);
                            FileOutputStream fos = new FileOutputStream(outF);
                            fos.write(body, cStart, contentEnd - cStart);
                            fos.close();
                            normalizeImage(outF);   // downscale huge phone photos so the TV GPU doesn't tile them
                            saved++;
                        } catch (Throwable wt) {
                            android.util.Log.w("UploadServer", "save failed for " + fn, wt);
                        }
                    }
                }
            }
            pos = next;
        }
        return saved;
    }

    private byte[] readBody(InputStream in, int len) throws Exception {
        if (len <= 0) return new byte[0];
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int r = in.read(buf, off, len - off);
            if (r < 0) break;
            off += r;
        }
        return (off == len) ? buf : Arrays.copyOf(buf, off);
    }

    private String filenameFrom(String headers) {
        String low = headers.toLowerCase();
        int fi = low.indexOf("filename=");
        if (fi < 0) return null;
        int q1 = headers.indexOf('"', fi);
        if (q1 < 0) return null;
        int q2 = headers.indexOf('"', q1 + 1);
        if (q2 < 0) return null;
        return headers.substring(q1 + 1, q2);
    }

    private String headerVal(String headers, String key) {
        for (String ln : headers.split("\r\n")) {
            int c = ln.indexOf(':');
            if (c < 0) continue;
            if (ln.substring(0, c).trim().equalsIgnoreCase(key)) return ln.substring(c + 1).trim();
        }
        return "";
    }

    private String sanitize(String n) {
        n = n.replace('\\', '/');
        int sl = n.lastIndexOf('/');
        if (sl >= 0) n = n.substring(sl + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c == '/' || c < 32 || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') continue;
            sb.append(c);
        }
        String r = sb.toString().trim();
        if (r.length() > 120) r = r.substring(r.length() - 120);
        return r;
    }

    private boolean hasImageExt(String lower) {
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".bmp");
    }

    private String extForType(String ct) {
        ct = ct == null ? "" : ct.toLowerCase();
        if (ct.contains("png")) return ".png";
        if (ct.contains("webp")) return ".webp";
        if (ct.contains("bmp")) return ".bmp";
        return ".jpg";
    }

    private File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) { base = name.substring(0, dot); ext = name.substring(dot); }
        for (int i = 1; i < 1000; i++) {
            File g = new File(dir, base + "_" + i + ext);
            if (!g.exists()) return g;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    // --- list / thumb / delete ---

    private String listJson() {
        JSONArray arr = new JSONArray();
        try {
            java.util.LinkedHashSet<String> live = readLive(dir);
            File[] files = dir.listFiles();
            if (files != null) {
                Arrays.sort(files, new Comparator<File>() {
                    public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
                });
                for (File f : files) {
                    if (f.isFile() && hasImageExt(f.getName().toLowerCase())) {
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("n", f.getName());
                        o.put("live", live.contains(f.getName()));
                        o.put("orig", origFileFor(f.getName()).exists()); // has a saved original -> can revert
                        arr.put(o);
                    }
                }
            }
        } catch (Throwable t) {}
        return arr.toString();
    }

    private void serveThumb(OutputStream out, String path) throws Exception {
        String name = queryParam(path, "name");
        if (name == null) { sendBytes(out, "404 Not Found", "text/plain", "no".getBytes("UTF-8")); return; }
        name = sanitize(URLDecoder.decode(name, "UTF-8"));
        File f = new File(dir, name);
        if (!f.exists() || !f.isFile() || !hasImageExt(name.toLowerCase())) {
            sendBytes(out, "404 Not Found", "text/plain", "no".getBytes("UTF-8"));
            return;
        }
        byte[] thumb = makeThumb(f);
        if (thumb != null) { sendBytes(out, "200 OK", "image/jpeg", thumb); return; }
        // Fall back to the raw file if decoding failed.
        String ln = name.toLowerCase();
        String ct = ln.endsWith(".png") ? "image/png" : ln.endsWith(".webp") ? "image/webp"
                : ln.endsWith(".bmp") ? "image/bmp" : "image/jpeg";
        sendBytes(out, "200 OK", ct, readFile(f));
    }

    /** Serve the full-resolution original so the phone can load it into the editor's canvas. */
    private void serveFull(OutputStream out, String path) throws Exception {
        String name = queryParam(path, "name");
        if (name == null) { sendBytes(out, "404 Not Found", "text/plain", "no".getBytes("UTF-8")); return; }
        name = sanitize(URLDecoder.decode(name, "UTF-8"));
        File f = new File(dir, name);
        if (!f.exists() || !f.isFile() || !hasImageExt(name.toLowerCase())) {
            sendBytes(out, "404 Not Found", "text/plain", "no".getBytes("UTF-8"));
            return;
        }
        String ln = name.toLowerCase();
        String ct = ln.endsWith(".png") ? "image/png" : ln.endsWith(".webp") ? "image/webp"
                : ln.endsWith(".bmp") ? "image/bmp" : "image/jpeg";
        sendBytes(out, "200 OK", ct, readFile(f));
    }

    /** Overwrite an existing photo in place with the edited bytes. Returns 1 on success, else 0. */
    private int editInPlace(String path, InputStream in, int contentLength) {
        try {
            String name = queryParam(path, "name");
            byte[] body = readBody(in, contentLength);
            if (name == null) return 0;
            name = sanitize(URLDecoder.decode(name, "UTF-8"));
            File f = new File(dir, name);
            if (name.isEmpty() || !hasImageExt(name.toLowerCase()) || !f.exists() || body.length == 0) return 0;
            // Keep the ORIGINAL safe the first time a photo is edited, so any edit can be reverted.
            File backup = origFileFor(name);
            if (!backup.exists()) { origDir().mkdirs(); copyFile(f, backup); }
            FileOutputStream fos = new FileOutputStream(f);   // truncates + replaces the file, same name
            fos.write(body);
            fos.close();
            return 1;
        } catch (Throwable t) {
            android.util.Log.w("UploadServer", "editInPlace failed", t);
            return 0;
        }
    }

    // Originals kept on first edit live in a hidden .cf-orig subfolder (same filename). getWallpapers
    // skips directories, so these never show in the slideshow.
    private File origDir() { return new File(dir, ".cf-orig"); }
    private File origFileFor(String name) { return new File(origDir(), name); }
    private void copyFile(File src, File dst) throws Exception {
        java.io.FileInputStream is = new java.io.FileInputStream(src);
        java.io.FileOutputStream os = new java.io.FileOutputStream(dst);
        byte[] buf = new byte[65536]; int n;
        try { while ((n = is.read(buf)) > 0) os.write(buf, 0, n); }
        finally { try { is.close(); } catch (Exception e) {} try { os.close(); } catch (Exception e) {} }
    }
    /** Restore a photo to the original kept on its first edit. Returns 1 on success, else 0. */
    private int revertToOriginal(String path) {
        try {
            String name = queryParam(path, "name");
            if (name == null) return 0;
            name = sanitize(URLDecoder.decode(name, "UTF-8"));
            File f = new File(dir, name), backup = origFileFor(name);
            if (name.isEmpty() || !hasImageExt(name.toLowerCase()) || !backup.exists()) return 0;
            copyFile(backup, f);   // keep the backup so it can be reverted again
            return 1;
        } catch (Throwable t) {
            android.util.Log.w("UploadServer", "revert failed", t);
            return 0;
        }
    }

    private byte[] makeThumb(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int longer = Math.max(o.outWidth, o.outHeight), target = 520, sample = 1;
            while (longer / (sample * 2) >= target) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (bmp == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Throwable t) { return null; }
    }

    /**
     * Cap an uploaded photo at MAX_EDGE on its longer side (and bake in any EXIF rotation).
     * Full-res phone photos (3000-4000px) are far bigger than the 1920x1080 TV; when the WebView
     * minifies them that hard it rasterises the layer in tiles, and the tile seams show up as a
     * faint grid over smooth areas. Keeping the longest edge at ~1920 removes the heavy
     * minification, so no seams -- and it slashes memory/decode load on the stick too.
     * Small images (already <= MAX_EDGE) are left untouched; the WebView honours their EXIF.
     * Overwrites the file in place on success; on any failure the original bytes are kept.
     */
    static final int MAX_EDGE = 1920;
    private void normalizeImage(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int w = o.outWidth, h = o.outHeight;
            if (w <= 0 || h <= 0) return;                 // not a decodable raster image -> leave as-is
            if (Math.max(w, h) <= MAX_EDGE) return;       // already small enough -> keep original (better quality)

            int rot = exifRotation(f);
            int sample = 1, longer = Math.max(w, h);
            while (longer / (sample * 2) >= MAX_EDGE) sample *= 2;   // cheap power-of-two pre-shrink on decode
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (bmp == null) return;

            Bitmap scaled = bmp;
            int bl = Math.max(bmp.getWidth(), bmp.getHeight());
            if (bl > MAX_EDGE) {                            // exact high-quality down-scale to the cap
                float s = (float) MAX_EDGE / bl;
                scaled = Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * s),
                        Math.round(bmp.getHeight() * s), true);
                if (scaled != bmp) bmp.recycle();
            }
            Bitmap outb = scaled;
            if (rot != 0) {                                 // re-encoding drops EXIF, so bake the rotation in
                Matrix m = new Matrix(); m.postRotate(rot);
                outb = Bitmap.createBitmap(scaled, 0, 0, scaled.getWidth(), scaled.getHeight(), m, true);
                if (outb != scaled) scaled.recycle();
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            outb.compress(Bitmap.CompressFormat.JPEG, 90, bos);
            outb.recycle();
            FileOutputStream fos = new FileOutputStream(f);   // overwrite in place, same filename
            fos.write(bos.toByteArray());
            fos.close();
        } catch (Throwable t) {
            android.util.Log.w("UploadServer", "normalize failed for " + f.getName(), t);
        }
    }

    /** Degrees to rotate so the photo is upright, read from its EXIF orientation tag (0 if none). */
    private int exifRotation(File f) {
        try {
            android.media.ExifInterface ex = new android.media.ExifInterface(f.getAbsolutePath());
            switch (ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL)) {
                case android.media.ExifInterface.ORIENTATION_ROTATE_90:  return 90;
                case android.media.ExifInterface.ORIENTATION_ROTATE_180: return 180;
                case android.media.ExifInterface.ORIENTATION_ROTATE_270: return 270;
            }
        } catch (Throwable t) {}
        return 0;
    }

    private boolean deleteNamed(String raw) {
        try {
            String name = sanitize(URLDecoder.decode(raw.trim(), "UTF-8"));
            if (name.isEmpty() || !hasImageExt(name.toLowerCase())) return false;
            File f = new File(dir, name);
            boolean ok = f.exists() && f.isFile() && f.delete();
            if (ok) {
                File b = origFileFor(name); if (b.exists()) b.delete(); // drop its saved original too
                java.util.LinkedHashSet<String> set = readLive(dir);
                if (set.remove(name)) writeLive(dir, set); // keep the showcase list clean
            }
            return ok;
        } catch (Throwable t) { return false; }
    }

    // --- showcase ("live") set: a hidden sidecar .cf-live.json in the photo folder listing which photos
    //     are showcased. Shared with LauncherActivity.getWallpapers (TV side) via readLive(). ---

    public static File liveFile(File dir) { return new File(dir, ".cf-live.json"); }

    /** Filenames the user has marked "showcase/live". Empty set = none marked (TV shows all). */
    public static java.util.LinkedHashSet<String> readLive(File dir) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<String>();
        try {
            File f = liveFile(dir);
            if (!f.exists()) return set;
            byte[] data = new byte[(int) f.length()];
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            raf.readFully(data); raf.close();
            JSONArray arr = new JSONArray(new String(data, "UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, null);
                if (s != null && s.length() > 0) set.add(s);
            }
        } catch (Throwable t) {}
        return set;
    }

    private static void writeLive(File dir, java.util.Set<String> names) {
        try {
            JSONArray arr = new JSONArray();
            for (String n : names) arr.put(n);
            FileOutputStream fos = new FileOutputStream(liveFile(dir));
            fos.write(arr.toString().getBytes("UTF-8"));
            fos.close();
        } catch (Throwable t) {}
    }

    /** Toggle one photo's showcase flag. Returns the NEW state (true = now showcased). */
    private boolean toggleLive(String raw) {
        try {
            String name = sanitize(URLDecoder.decode(raw.trim(), "UTF-8"));
            if (name.isEmpty() || !hasImageExt(name.toLowerCase())) return false;
            if (!new File(dir, name).exists()) return false;
            java.util.LinkedHashSet<String> set = readLive(dir);
            boolean nowLive;
            if (set.contains(name)) { set.remove(name); nowLive = false; }
            else { set.add(name); nowLive = true; }
            writeLive(dir, set);
            return nowLive;
        } catch (Throwable t) { return false; }
    }

    private String queryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return null;
        String[] parts = path.substring(q + 1).split("&");
        for (String p : parts) {
            int eq = p.indexOf('=');
            if (eq < 0) continue;
            if (p.substring(0, eq).equals(key)) return p.substring(eq + 1);
        }
        return null;
    }

    private byte[] readFile(File f) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        byte[] data = new byte[(int) raf.length()];
        raf.readFully(data);
        raf.close();
        return data;
    }

    // --- byte helpers / response ---

    private int indexOf(byte[] hay, byte[] needle, int from) {
        outer:
        for (int i = Math.max(0, from); i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private void sendBytes(OutputStream out, String status, String contentType, byte[] body) throws Exception {
        String head = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(body);
    }

    // The phone-facing page now lives in assets/upload.html (easier to maintain than a giant string
    // literal — and Java 11 has no text blocks). Read once from the APK assets and cache.
    private byte[] cachedPage = null;
    private byte[] pageBytes() {
        if (cachedPage != null) return cachedPage;
        try {
            InputStream is = act.getAssets().open("upload.html");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[8192]; int r;
            while ((r = is.read(b)) != -1) bos.write(b, 0, r);
            is.close();
            cachedPage = bos.toByteArray();
        } catch (Throwable t) {
            try {
                cachedPage = ("<!doctype html><meta charset=utf-8>"
                    + "<body style='font-family:sans-serif;background:#05070d;color:#fff;padding:24px'>"
                    + "<h2>CleanFrame</h2><p>Upload page is missing from the app.</p>").getBytes("UTF-8");
            } catch (Exception e) { cachedPage = new byte[0]; }
        }
        return cachedPage;
    }

}
