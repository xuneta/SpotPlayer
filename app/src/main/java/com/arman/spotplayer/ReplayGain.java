package com.arman.spotplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ReplayGain, following Poweramp's rules verbatim:
 * - source: Track or Album gain (falls back to the other if absent)
 * - mode: Apply Gain / Apply Gain + prevent clipping according to Peak / off
 * - RG preamp added when tags exist; a separate default preamp when no tags
 * Tags are read from MP3 ID3v2 TXXX frames or FLAC/OGG Vorbis comments,
 * cached per song id in SharedPreferences "rggains".
 */
public final class ReplayGain {

    private static final String PREFS = "rggains";
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ReplayGain() {}

    /** Parsed RG values; NaN = absent. */
    static final class Rg {
        float trackDb = Float.NaN;
        float albumDb = Float.NaN;
        float trackPeak = Float.NaN;
        float albumPeak = Float.NaN;
        boolean any = false;

        void set(String key, float v) {
            if (key.equals("REPLAYGAIN_TRACK_GAIN")) trackDb = v;
            else if (key.equals("REPLAYGAIN_ALBUM_GAIN")) albumDb = v;
            else if (key.equals("REPLAYGAIN_TRACK_PEAK")) trackPeak = v;
            else if (key.equals("REPLAYGAIN_ALBUM_PEAK")) albumPeak = v;
            else return;
            any = true;
        }
    }

    public static boolean hasCache(Context ctx, long songId) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("g_" + songId + "_ok", false);
    }

    /** True when the cache holds a real track or album value (tag or scanned). */
    public static boolean hasAnyValue(Context ctx, long songId) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.getBoolean("g_" + songId + "_ok", false)) return false;
        float t = p.getFloat("g_" + songId + "_t", Float.NaN);
        float a = p.getFloat("g_" + songId + "_a", Float.NaN);
        return !Float.isNaN(t) || !Float.isNaN(a);
    }

    /** Parses RG tags in the background if not cached, then runs cb on the main thread. */
    public static void ensureAsync(Context ctx, Song song, Runnable cb) {
        final Context app = ctx.getApplicationContext();
        final long id = song.id;
        SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean("g_" + id + "_ok", false)) {
            if (cb != null) MAIN.post(cb);
            return;
        }
        EXEC.execute(() -> {
            Rg rg = parse(app, song);
            boolean ok = rg != null
                    && (!Float.isNaN(rg.trackDb) || !Float.isNaN(rg.albumDb));
            SharedPreferences.Editor e = p.edit()
                    .putBoolean("g_" + id + "_ok", ok);
            if (rg != null) {
                e.putFloat("g_" + id + "_t", rg.trackDb)
                 .putFloat("g_" + id + "_a", rg.albumDb)
                 .putFloat("g_" + id + "_tp", rg.trackPeak)
                 .putFloat("g_" + id + "_ap", rg.albumPeak);
            } else {
                e.putFloat("g_" + id + "_t", Float.NaN)
                 .putFloat("g_" + id + "_a", Float.NaN)
                 .putFloat("g_" + id + "_tp", Float.NaN)
                 .putFloat("g_" + id + "_ap", Float.NaN);
            }
            e.apply();
            if (cb != null) MAIN.post(cb);
        });
    }

    /**
     * Final ReplayGain offset in dB, or NaN when RG is off or no tags are known.
     * Mode 2 caps the gain so peak * 10^(gain/20) <= 1.0 (no clipping).
     */
    public static float applyDb(Context ctx, SharedPreferences fx, long songId) {
        int mode = fx.getInt("rg_mode", 0);
        if (mode == 0) return Float.NaN;
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.getBoolean("g_" + songId + "_ok", false)) return Float.NaN;
        String base = "g_" + songId + "_";
        int src = fx.getInt("rg_source", 0);
        float db = p.getFloat(base + (src == 0 ? "t" : "a"), Float.NaN);
        if (Float.isNaN(db)) db = p.getFloat(base + (src == 0 ? "a" : "t"), Float.NaN);
        if (Float.isNaN(db)) return Float.NaN;
        float gdb = db + fx.getInt("rg_preamp", 0);
        if (mode == 2) {
            float peak = p.getFloat(base + (src == 0 ? "tp" : "ap"), Float.NaN);
            if (Float.isNaN(peak)) peak = p.getFloat(base + (src == 0 ? "ap" : "tp"), Float.NaN);
            if (!Float.isNaN(peak) && peak > 0) {
                float maxDb = (float) (20.0 * Math.log10(1.0 / peak));
                if (gdb > maxDb) gdb = maxDb;
            }
        }
        return gdb;
    }

    // ----- tag parsing -----

    // Walk bounds so tag parsing streams from the file instead of buffering it:
    // ID3/FLAC/Ogg metadata all live at the start, and embedded artwork (the
    // reason the old 12MB read cap was raised) is skipped, never buffered.
    private static final int ID3_WALK_CAP = 64 * 1024 * 1024;
    private static final int FLAC_WALK_CAP = 64 * 1024 * 1024;
    private static final int OGG_SCAN_CAP = 4 * 1024 * 1024;
    private static final int TXXX_BODY_CAP = 64 * 1024;

    private static Rg parse(Context ctx, Song song) {
        try (InputStream in = ctx.getContentResolver().openInputStream(song.uri)) {
            if (in == null) return null;
            Rg rg = new Rg();
            byte[] head = new byte[10];
            int got = readFully(in, head, 0, 4);
            if (got >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                if (got == 4 && readFully(in, head, 4, 6) == 6) parseId3(in, head, rg);
            } else if (got == 4 && head[0] == 'f' && head[1] == 'L'
                    && head[2] == 'a' && head[3] == 'C') {
                parseFlac(in, rg);
            } else if (got == 4 && head[0] == 'O' && head[1] == 'g'
                    && head[2] == 'g' && head[3] == 'S') {
                parseOgg(in, head, rg);
            }
            return rg.any ? rg : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Reads exactly b.length bytes (or fewer at EOF); returns bytes read. */
    private static int readFully(InputStream in, byte[] b, int off, int len)
            throws IOException {
        int got = 0;
        while (got < len) {
            int n = in.read(b, off + got, len - got);
            if (n < 0) break;
            got += n;
        }
        return got;
    }

    private static int readFully(InputStream in, byte[] b) throws IOException {
        return readFully(in, b, 0, b.length);
    }

    /** Skip exactly n bytes, even on streams whose skip() is lazy. */
    private static void skipFully(InputStream in, long n) throws IOException {
        long left = n;
        while (left > 0) {
            long s = in.skip(left);
            if (s > 0) { left -= s; continue; }
            int b = in.read();
            if (b < 0) throw new IOException("truncated while skipping");
            left--;
        }
    }

    private static int syncsafe(byte[] d, int off) {
        return ((d[off] & 0x7F) << 21) | ((d[off + 1] & 0x7F) << 14)
                | ((d[off + 2] & 0x7F) << 7) | (d[off + 3] & 0x7F);
    }

    private static int be32(byte[] d, int off) {
        return ((d[off] & 0xFF) << 24) | ((d[off + 1] & 0xFF) << 16)
                | ((d[off + 2] & 0xFF) << 8) | (d[off + 3] & 0xFF);
    }

    private static int leInt(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8)
                | ((d[off + 2] & 0xFF) << 16) | ((d[off + 3] & 0xFF) << 24);
    }

    private static void parseId3(InputStream in, byte[] head, Rg rg) {
        try {
            int ver = head[3] & 0xFF;
            if (ver == 2) { parseId3v22(in, head, rg); return; }
            if (ver < 3 || ver > 4) return;
            // ID3 header size is always syncsafe (v2.3 too; only frame sizes differ)
            long tagSize = syncsafe(head, 6);
            long end = 10 + Math.min(tagSize, (long) ID3_WALK_CAP);
            long pos = 10;
            if ((head[5] & 0x40) != 0) {
                byte[] eb = new byte[4];
                if (readFully(in, eb) < 4) return;
                int extLen = ver == 4 ? syncsafe(eb, 0) : 4 + be32(eb, 0);
                if (extLen <= 0 || pos + extLen > end) return;
                skipFully(in, extLen - 4);
                pos += extLen;
            }
            byte[] h = new byte[10];
            while (pos + 10 <= end) {
                if (readFully(in, h) < 10) return;
                pos += 10;
                String id = new String(h, 0, 4, StandardCharsets.ISO_8859_1);
                if (id.charAt(0) == 0) return;
                int fsize = ver == 4 ? syncsafe(h, 4) : be32(h, 4);
                if (fsize <= 0 || pos + fsize > end) return;
                if (id.equals("TXXX")) {
                    byte[] body = new byte[Math.min(fsize, TXXX_BODY_CAP)];
                    int n = readFully(in, body);
                    decodeTxxx(body, 0, n, rg);
                    skipFully(in, fsize - n);
                } else {
                    skipFully(in, fsize);
                }
                pos += fsize;
            }
        } catch (Exception ignored) {}
    }

    private static void parseId3v22(InputStream in, byte[] head, Rg rg) {
        try {
            long tagSize = syncsafe(head, 6);
            long end = 10 + Math.min(tagSize, (long) ID3_WALK_CAP);
            long pos = 10;
            byte[] h = new byte[6];
            while (pos + 6 <= end) {
                if (readFully(in, h) < 6) return;
                pos += 6;
                String id = new String(h, 0, 3, StandardCharsets.ISO_8859_1);
                if (id.charAt(0) == 0) return;
                int fsize = ((h[3] & 0xFF) << 16) | ((h[4] & 0xFF) << 8)
                        | (h[5] & 0xFF);
                if (fsize <= 0 || pos + fsize > end) return;
                if (id.equals("TXX")) {
                    byte[] body = new byte[Math.min(fsize, TXXX_BODY_CAP)];
                    int n = readFully(in, body);
                    decodeTxxx(body, 0, n, rg);
                    skipFully(in, fsize - n);
                } else {
                    skipFully(in, fsize);
                }
                pos += fsize;
            }
        } catch (Exception ignored) {}
    }

    private static void decodeTxxx(byte[] d, int off, int len, Rg rg) {
        try {
            int enc = d[off] & 0xFF;
            int limit = off + len;
            int p = off + 1;
            int descEnd;
            if (enc == 1 || enc == 2) {
                descEnd = p;
                while (descEnd + 1 < limit && !(d[descEnd] == 0 && d[descEnd + 1] == 0)) descEnd += 2;
                p = descEnd + 2;
            } else {
                descEnd = p;
                while (descEnd < limit && d[descEnd] != 0) descEnd++;
                p = descEnd + 1;
            }
            if (p >= limit) return;
            Charset cs = charset(enc);
            String desc = new String(d, off + 1, Math.max(0, descEnd - off - 1), cs)
                    .replace("\u0000", "").trim().toUpperCase();
            String val = new String(d, p, limit - p, cs).replace("\u0000", "").trim();
            float v = parseNumber(val);
            if (Float.isNaN(v)) return;
            if (desc.startsWith("REPLAYGAIN_")) rg.set(desc, v);
        } catch (Exception ignored) {}
    }

    private static Charset charset(int enc) {
        switch (enc) {
            case 1: return StandardCharsets.UTF_16;
            case 2: return StandardCharsets.UTF_16BE;
            case 3: return StandardCharsets.UTF_8;
            default: return StandardCharsets.ISO_8859_1;
        }
    }

    /** First number in a string like "-7.32 dB" or "0.987654". NaN if none. */
    private static float parseNumber(String s) {
        try {
            StringBuilder b = new StringBuilder();
            boolean started = false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E') {
                    b.append(c);
                    started = true;
                } else if (started) {
                    break;
                }
            }
            if (b.length() == 0) return Float.NaN;
            return Float.parseFloat(b.toString());
        } catch (Exception e) {
            return Float.NaN;
        }
    }

    private static void parseVorbisEntries(byte[] d, int off, int limit, Rg rg) {
        try {
            int p = off;
            int vendor = leInt(d, p);
            p += 4 + vendor;
            int count = leInt(d, p);
            p += 4;
            for (int i = 0; i < count && p + 4 <= limit; i++) {
                int elen = leInt(d, p);
                p += 4;
                if (elen <= 0 || p + elen > limit) break;
                String entry = new String(d, p, elen, StandardCharsets.UTF_8);
                p += elen;
                int eq = entry.indexOf('=');
                if (eq > 0) {
                    String key = entry.substring(0, eq).trim().toUpperCase();
                    if (key.startsWith("REPLAYGAIN_")) {
                        float v = parseNumber(entry.substring(eq + 1).trim());
                        if (!Float.isNaN(v)) rg.set(key, v);
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private static void parseFlac(InputStream in, Rg rg) {
        try {
            long walked = 4; // 'fLaC' magic already consumed by parse()
            byte[] h = new byte[4];
            while (walked + 4 <= FLAC_WALK_CAP) {
                if (readFully(in, h) < 4) return;
                walked += 4;
                boolean last = (h[0] & 0x80) != 0;
                int type = h[0] & 0x7F;
                int len = ((h[1] & 0xFF) << 16) | ((h[2] & 0xFF) << 8)
                        | (h[3] & 0xFF);
                if (type == 4) { // VORBIS_COMMENT: the only block we buffer
                    if (len <= 0 || walked + len > FLAC_WALK_CAP) return;
                    byte[] blk = new byte[len];
                    if (readFully(in, blk) < len) return;
                    parseVorbisEntries(blk, 0, blk.length, rg);
                    return;
                }
                if (walked + len > FLAC_WALK_CAP) return;
                skipFully(in, len);
                walked += len;
                if (last) return;
            }
        } catch (Exception ignored) {}
    }

    private static void parseOgg(InputStream in, byte[] head, Rg rg) {
        try {
            long consumed = 0; // head[0..3] are the first page's magic
            boolean first = true;
            ByteArrayOutputStream pkt = null;
            byte[] page = new byte[27];
            byte[] segTable = new byte[255];
            byte[] seg = new byte[255];
            while (consumed + 27 <= OGG_SCAN_CAP) {
                if (first) {
                    System.arraycopy(head, 0, page, 0, 4);
                    if (readFully(in, page, 4, 23) < 23) return;
                    first = false;
                } else {
                    if (readFully(in, page) < 27) return;
                }
                consumed += 27;
                if (!(page[0] == 'O' && page[1] == 'g'
                        && page[2] == 'g' && page[3] == 'S')) return;
                int segCount = page[26] & 0xFF;
                if (readFully(in, segTable, 0, segCount) < segCount) return;
                consumed += segCount;
                for (int i = 0; i < segCount && consumed <= OGG_SCAN_CAP; i++) {
                    int segLen = segTable[i] & 0xFF;
                    if (readFully(in, seg, 0, segLen) < segLen) return;
                    consumed += segLen;
                    if (pkt == null) pkt = new ByteArrayOutputStream();
                    pkt.write(seg, 0, segLen);
                    if (segLen < 255) {
                        byte[] b = pkt.toByteArray();
                        pkt = null;
                        if (b.length > 7 && b[0] == 0x03 && b[1] == 'v' && b[2] == 'o'
                                && b[3] == 'r' && b[4] == 'b' && b[5] == 'i' && b[6] == 's') {
                            parseVorbisEntries(b, 7, b.length, rg);
                            return;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }
}
