package com.donutpay.payanim;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Gets anyone's Minecraft face by name, even when they are not in your tab list:
 * Mojang API (name -> uuid -> skin URL) with mc-heads.net as a backup, then reads the face (8x8)
 * and hat layer straight out of the skin PNG. Faces are kept in memory; failed names retry after 5 minutes.
 * No Minecraft texture code is used, the face is drawn as 64 little squares.
 */
final class FaceCache {
    /** 128 ARGB values: 64 for the face, 64 for the hat layer. */
    private static final Map<String, int[]> FACES = new ConcurrentHashMap<>();
    private static final Map<String, Long> PENDING = new ConcurrentHashMap<>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "PayAnim-FaceLoader");
        t.setDaemon(true);
        return t;
    });
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F]{32})\"");
    private static final Pattern VALUE = Pattern.compile("\"value\"\\s*:\\s*\"([A-Za-z0-9+/=]+)\"");
    private static final Pattern SKIN = Pattern.compile("\"SKIN\"\\s*:\\s*\\{\\s*\"url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    private FaceCache() {}

    /** The face pixels, or null while loading (starts the download the first time). */
    static int[] get(String name) {
        if (name == null || !VALID.matcher(name).matches()) return null;
        String key = name.toLowerCase(Locale.ROOT);
        int[] px = FACES.get(key);
        if (px != null) return px;
        long now = System.currentTimeMillis();
        Long since = PENDING.get(key);
        if (since == null || (since < 0 && now + since > 300_000)) {
            PENDING.put(key, now);
            POOL.submit(() -> load(name, key));
        }
        return null;
    }

    private static void load(String name, String key) {
        int[] px = null;
        try {
            px = fromMojang(name);
        } catch (Exception e) {
            PayParser.LOGGER.debug("[PayAnim] Mojang skin lookup failed for {}", name, e);
        }
        if (px == null) {
            try {
                px = facePixels(download("https://mc-heads.net/skin/" + name));
            } catch (Exception e) {
                PayParser.LOGGER.debug("[PayAnim] mc-heads skin lookup failed for {}", name, e);
            }
        }
        if (px != null) {
            FACES.put(key, px);
            PENDING.remove(key);
        } else {
            PENDING.put(key, -System.currentTimeMillis()); // negative = failed at that time, retry later
            PayParser.LOGGER.info("[PayAnim] Could not load the skin for {}", name);
        }
    }

    private static int[] fromMojang(String name) throws Exception {
        String prof = new String(download("https://api.mojang.com/users/profiles/minecraft/" + name), StandardCharsets.UTF_8);
        Matcher m = ID.matcher(prof);
        if (!m.find()) return null;
        String sess = new String(download("https://sessionserver.mojang.com/session/minecraft/profile/" + m.group(1)), StandardCharsets.UTF_8);
        Matcher v = VALUE.matcher(sess);
        if (!v.find()) return null;
        String tex = new String(Base64.getDecoder().decode(v.group(1)), StandardCharsets.UTF_8);
        Matcher s = SKIN.matcher(tex);
        if (!s.find()) return null;
        String url = s.group(1).replace("http://", "https://");
        return facePixels(download(url));
    }

    private static byte[] download(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "PayAnim-Mod");
        int code = c.getResponseCode();
        if (code != 200) throw new IllegalStateException("HTTP " + code + " for " + url);
        try (InputStream in = c.getInputStream()) {
            return in.readAllBytes();
        } finally {
            c.disconnect();
        }
    }

    /** Face = skin pixels (8..15, 8..15); hat = (40..47, 8..15). */
    private static int[] facePixels(byte[] png) throws Exception {
        Img img = decodePng(png);
        if (img == null || img.w < 48 || img.h < 16) return null;
        int[] out = new int[128];
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                out[y * 8 + x] = img.px[(8 + y) * img.w + 8 + x] | 0xFF000000;
                out[64 + y * 8 + x] = img.px[(8 + y) * img.w + 40 + x];
            }
        }
        return out;
    }

    // ------------------------------------------------------------ tiny PNG reader (no Minecraft or AWT needed)
    private record Img(int w, int h, int[] px) {}

    private static Img decodePng(byte[] d) throws Exception {
        if (d.length < 8 || (d[1] & 0xFF) != 'P' || (d[2] & 0xFF) != 'N' || (d[3] & 0xFF) != 'G') return null;
        int pos = 8, w = 0, h = 0, depth = 0, type = 0, interlace = 0;
        int[] palette = null;
        byte[] trns = null;
        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        while (pos + 8 <= d.length) {
            int len = ((d[pos] & 0xFF) << 24) | ((d[pos + 1] & 0xFF) << 16) | ((d[pos + 2] & 0xFF) << 8) | (d[pos + 3] & 0xFF);
            String typ = new String(d, pos + 4, 4, StandardCharsets.ISO_8859_1);
            int data = pos + 8;
            if (data + len > d.length) break;
            switch (typ) {
                case "IHDR" -> {
                    w = readInt(d, data);
                    h = readInt(d, data + 4);
                    depth = d[data + 8] & 0xFF;
                    type = d[data + 9] & 0xFF;
                    interlace = d[data + 12] & 0xFF;
                }
                case "PLTE" -> {
                    palette = new int[len / 3];
                    for (int i = 0; i < palette.length; i++) {
                        palette[i] = 0xFF000000 | ((d[data + i * 3] & 0xFF) << 16) | ((d[data + i * 3 + 1] & 0xFF) << 8) | (d[data + i * 3 + 2] & 0xFF);
                    }
                }
                case "tRNS" -> {
                    trns = new byte[len];
                    System.arraycopy(d, data, trns, 0, len);
                }
                case "IDAT" -> idat.write(d, data, len);
                default -> { }
            }
            if (typ.equals("IEND")) break;
            pos = data + len + 4;
        }
        if (w <= 0 || h <= 0 || w > 1024 || h > 1024 || depth != 8 || interlace != 0) return null;
        int ch = switch (type) {
            case 0 -> 1;
            case 2 -> 3;
            case 3 -> 1;
            case 4 -> 2;
            case 6 -> 4;
            default -> -1;
        };
        if (ch < 0) return null;
        int stride = w * ch;
        byte[] raw = new byte[(stride + 1) * h];
        Inflater inf = new Inflater();
        inf.setInput(idat.toByteArray());
        int got = 0;
        while (got < raw.length && !inf.finished()) {
            int n = inf.inflate(raw, got, raw.length - got);
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
            got += n;
        }
        inf.end();
        if (got < raw.length) return null;
        byte[] cur = new byte[stride];
        byte[] prev = new byte[stride];
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            int f = raw[y * (stride + 1)] & 0xFF;
            int off = y * (stride + 1) + 1;
            for (int i = 0; i < stride; i++) {
                int x = raw[off + i] & 0xFF;
                int a = i >= ch ? cur[i - ch] & 0xFF : 0;
                int b = prev[i] & 0xFF;
                int c = i >= ch ? prev[i - ch] & 0xFF : 0;
                int v = switch (f) {
                    case 1 -> x + a;
                    case 2 -> x + b;
                    case 3 -> x + ((a + b) >> 1);
                    case 4 -> x + paeth(a, b, c);
                    default -> x;
                };
                cur[i] = (byte) v;
            }
            for (int xx = 0; xx < w; xx++) {
                int o = xx * ch;
                int argb;
                switch (type) {
                    case 6 -> argb = ((cur[o + 3] & 0xFF) << 24) | ((cur[o] & 0xFF) << 16) | ((cur[o + 1] & 0xFF) << 8) | (cur[o + 2] & 0xFF);
                    case 2 -> argb = 0xFF000000 | ((cur[o] & 0xFF) << 16) | ((cur[o + 1] & 0xFF) << 8) | (cur[o + 2] & 0xFF);
                    case 3 -> {
                        int idx = cur[o] & 0xFF;
                        argb = palette != null && idx < palette.length ? palette[idx] : 0;
                        if (trns != null && idx < trns.length) argb = (argb & 0xFFFFFF) | ((trns[idx] & 0xFF) << 24);
                    }
                    case 4 -> {
                        int gv = cur[o] & 0xFF;
                        argb = ((cur[o + 1] & 0xFF) << 24) | (gv << 16) | (gv << 8) | gv;
                    }
                    default -> {
                        int gv = cur[o] & 0xFF;
                        argb = 0xFF000000 | (gv << 16) | (gv << 8) | gv;
                    }
                }
                px[y * w + xx] = argb;
            }
            byte[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return new Img(w, h, px);
    }

    private static int readInt(byte[] d, int p) {
        return ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        if (pa <= pb && pa <= pc) return a;
        return pb <= pc ? b : c;
    }
}
