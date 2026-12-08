package com.arman.spotplayer;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Spotify-style Taste Onboarding (v5.7.1, UI redesigned v5.7.2).
 *
 * Data + artist-image layer only. The UI lives in TasteActivity (full-screen,
 * v5.7.2) — the grey AlertDialog of v5.7.1 looked weak on the user's phone.
 *
 * Like Spotify, at least MIN_ARTISTS artists must be picked before Continue
 * enables (counter shows e.g. "2/3 artists"); Skip saves an empty pick set
 * and Shuffle falls back to DEFAULT_ARTISTS. Picks live in
 * SharedPreferences "online" (same file as OnlineApi). Artist images come
 * from the free keyless iTunes Search API with a plain initial-letter tile
 * as fallback; images are cached in memory only. No Spotify creds needed.
 */
public final class OnlineTaste {

    /** Minimum artists before Continue enables (user-corrected: 3, not 5). */
    public static final int MIN_ARTISTS = 3;

    /** Request code for the full-screen TasteActivity (v5.7.2). */
    public static final int REQ_TASTE = 4712;

    public static final String[] GENRES = {
            "Pop", "Hip-Hop", "Rock", "R&B", "Electronic", "Dance",
            "Latin", "K-Pop", "Indie", "Metal", "Jazz", "Classical",
            "Persian", "Country"
    };

    /** Spotify-style solid colors for the large genre cards (v5.7.2). */
    private static final LinkedHashMap<String, Integer> GENRE_COLORS = new LinkedHashMap<>();
    static {
        GENRE_COLORS.put("Pop", 0xFFE13300);
        GENRE_COLORS.put("Hip-Hop", 0xFF8D67AB);
        GENRE_COLORS.put("Rock", 0xFFE8115B);
        GENRE_COLORS.put("R&B", 0xFFDC148C);
        GENRE_COLORS.put("Electronic", 0xFF477D95);
        GENRE_COLORS.put("Dance", 0xFFBA5A00);
        GENRE_COLORS.put("Latin", 0xFFE1118B);
        GENRE_COLORS.put("K-Pop", 0xFF148A08);
        GENRE_COLORS.put("Indie", 0xFFE91429);
        GENRE_COLORS.put("Metal", 0xFF777777);
        GENRE_COLORS.put("Jazz", 0xFF0D73EC);
        GENRE_COLORS.put("Classical", 0xFFC39636);
        GENRE_COLORS.put("Persian", 0xFF1E3264);
        GENRE_COLORS.put("Country", 0xFF8B5A2B);
    }

    /** Card color for a genre; neutral grey for unknown genres. */
    public static int genreColor(String genre) {
        Integer c = GENRE_COLORS.get(genre);
        return c != null ? c : 0xFF535353;
    }

    private static final LinkedHashMap<String, String[]> CATALOG = new LinkedHashMap<>();
    static {
        CATALOG.put("Pop", new String[]{"Taylor Swift", "Ed Sheeran", "Ariana Grande",
                "Dua Lipa", "The Weeknd", "Billie Eilish", "Bruno Mars", "Adele"});
        CATALOG.put("Hip-Hop", new String[]{"Drake", "Kendrick Lamar", "Eminem",
                "Travis Scott", "J. Cole", "21 Savage", "Nicki Minaj", "Post Malone"});
        CATALOG.put("Rock", new String[]{"Coldplay", "Imagine Dragons", "Linkin Park",
                "Queen", "Arctic Monkeys", "Red Hot Chili Peppers", "Nirvana", "The Beatles"});
        CATALOG.put("R&B", new String[]{"SZA", "Frank Ocean", "Beyoncé",
                "Rihanna", "Usher", "H.E.R.", "Daniel Caesar", "The Weeknd"});
        CATALOG.put("Electronic", new String[]{"Calvin Harris", "David Guetta", "Marshmello",
                "Martin Garrix", "Daft Punk", "Skrillex", "Zedd", "Alan Walker"});
        CATALOG.put("Dance", new String[]{"Avicii", "Tiësto", "Swedish House Mafia",
                "Dua Lipa", "Calvin Harris", "David Guetta", "Marshmello", "Zedd"});
        CATALOG.put("Latin", new String[]{"Bad Bunny", "Shakira", "J Balvin",
                "Maluma", "Karol G", "Ozuna", "Daddy Yankee", "Enrique Iglesias"});
        CATALOG.put("K-Pop", new String[]{"BTS", "BLACKPINK", "NewJeans", "Stray Kids",
                "TWICE", "SEVENTEEN", "LE SSERAFIM", "aespa"});
        CATALOG.put("Indie", new String[]{"Tame Impala", "Lana Del Rey", "The 1975",
                "Florence + The Machine", "Hozier", "Arctic Monkeys", "Billie Eilish", "Clairo"});
        CATALOG.put("Metal", new String[]{"Metallica", "Iron Maiden", "Slipknot",
                "System of a Down", "Rammstein", "Pantera", "Avenged Sevenfold", "Linkin Park"});
        CATALOG.put("Jazz", new String[]{"Miles Davis", "John Coltrane", "Norah Jones",
                "Diana Krall", "Louis Armstrong", "Ella Fitzgerald", "Kamasi Washington", "Chet Baker"});
        CATALOG.put("Classical", new String[]{"Ludovico Einaudi", "Hans Zimmer", "Beethoven",
                "Mozart", "Chopin", "Bach", "Yiruma", "Max Richter"});
        CATALOG.put("Persian", new String[]{"Ebi", "Googoosh", "Dariush", "Shadmehr Aghili",
                "Mohsen Yeganeh", "Homayoun Shajarian", "Siavash Ghomayshi", "Hayedeh",
                "Andy", "Arash"});
        CATALOG.put("Country", new String[]{"Morgan Wallen", "Luke Combs", "Chris Stapleton",
                "Dolly Parton", "Johnny Cash", "Taylor Swift", "Kacey Musgraves", "Shania Twain"});
    }

    /** Used by Shuffle Play when the user skipped onboarding (empty picks). */
    public static final String[] DEFAULT_ARTISTS = {
            "Taylor Swift", "Drake", "Ed Sheeran", "The Weeknd", "Ebi",
            "BTS", "Coldplay", "Eminem", "Dua Lipa", "Shadmehr Aghili"
    };

    private static final int[] TILE_COLORS = {
            0xFF1ABC54, 0xFFE91E63, 0xFF9C27B0, 0xFF3F51B5, 0xFF009688,
            0xFFFF9800, 0xFF795548, 0xFF607D8B, 0xFFC2185B, 0xFF00796B
    };

    /** Fallback letter-tile color for an artist (stable per name). */
    public static int tileColor(String artist) {
        return TILE_COLORS[Math.abs((artist == null ? "" : artist).hashCode())
                % TILE_COLORS.length];
    }

    private static final String PREFS = "online";
    private static final String K_ONBOARDED = "taste_onboarded";
    private static final String K_GENRES = "taste_genres";
    private static final String K_ARTISTS = "taste_artists";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IMG_EXEC = Executors.newFixedThreadPool(2);
    private static final Map<String, Bitmap> IMAGE_CACHE = new HashMap<>();

    private OnlineTaste() {}

    /** Opens the full-screen Taste Onboarding; result arrives via onActivityResult. */
    public static void launch(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        activity.startActivityForResult(
                new Intent(activity, TasteActivity.class), REQ_TASTE);
    }

    // ----- prefs -----

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isOnboarded(Context ctx) {
        return prefs(ctx).getBoolean(K_ONBOARDED, false);
    }

    public static List<String> getPickedArtists(Context ctx) {
        return readList(prefs(ctx).getString(K_ARTISTS, "[]"));
    }

    public static List<String> getPickedGenres(Context ctx) {
        return readList(prefs(ctx).getString(K_GENRES, "[]"));
    }

    public static void savePicks(Context ctx, List<String> genres, List<String> artists) {
        SharedPreferences.Editor e = prefs(ctx).edit();
        e.putBoolean(K_ONBOARDED, true);
        e.putString(K_GENRES, writeList(genres));
        e.putString(K_ARTISTS, writeList(artists));
        e.apply();
    }

    /** Skip: onboarding is done, but with an empty pick set (defaults apply). */
    public static void saveSkipped(Context ctx) {
        SharedPreferences.Editor e = prefs(ctx).edit();
        e.putBoolean(K_ONBOARDED, true);
        e.putString(K_GENRES, "[]");
        e.putString(K_ARTISTS, "[]");
        e.apply();
    }

    private static List<String> readList(String json) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "");
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static String writeList(List<String> in) {
        JSONArray a = new JSONArray();
        if (in != null) {
            for (String s : in) if (s != null && !s.isEmpty()) a.put(s);
        }
        return a.toString();
    }

    /** Artists for the given genres (deduped, order kept); all if none given. */
    public static List<String> artistsForGenres(List<String> genres) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (genres == null || genres.isEmpty()) {
            for (String[] names : CATALOG.values()) {
                for (String n : names) out.add(n);
            }
        } else {
            for (String g : genres) {
                String[] names = CATALOG.get(g);
                if (names == null) continue;
                for (String n : names) out.add(n);
            }
        }
        List<String> res = new ArrayList<>(out);
        if (res.size() > 48) res = res.subList(0, 48);
        return res;
    }

    /** Genres an artist belongs to (for "similar artists" suggestions). */
    private static List<String> genresOf(String artist) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String[]> e : CATALOG.entrySet()) {
            for (String n : e.getValue()) {
                if (n.equals(artist)) { out.add(e.getKey()); break; }
            }
        }
        return out;
    }

    /** Up to `limit` same-genre artists for a picked one, excluding `exclude`. */
    public static List<String> similarArtists(String artist, Set<String> exclude, int limit) {
        List<String> out = new ArrayList<>();
        for (String g : genresOf(artist)) {
            String[] names = CATALOG.get(g);
            if (names == null) continue;
            for (String n : names) {
                if (out.size() >= limit) break;
                if (!n.equals(artist)
                        && (exclude == null || !exclude.contains(n))
                        && !out.contains(n)) {
                    out.add(n);
                }
            }
            if (out.size() >= limit) break;
        }
        return out;
    }

    // ----- artist images (iTunes Search API, keyless) -----

    public interface ImageCallback {
        void onImage(Bitmap bmp); // main thread, null on failure
    }

    public static void fetchArtistImage(String artist, ImageCallback cb) {
        synchronized (IMAGE_CACHE) {
            Bitmap cached = IMAGE_CACHE.get(artist);
            if (cached != null) {
                MAIN.post(() -> { try { cb.onImage(cached); } catch (Throwable ignored) {} });
                return;
            }
        }
        IMG_EXEC.execute(() -> {
            Bitmap bmp = null;
            try {
                String url = "https://itunes.apple.com/search?term="
                        + URLEncoder.encode(artist, "UTF-8")
                        + "&entity=musicArtist&limit=1";
                byte[] data = httpBytes(url);
                if (data != null) {
                    JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
                    JSONArray res = root.optJSONArray("results");
                    if (res != null && res.length() > 0) {
                        String art = res.optJSONObject(0).optString("artworkUrl100", "");
                        if (!art.isEmpty()) {
                            art = art.replace("100x100bb", "600x600bb");
                            byte[] img = httpBytes(art);
                            if (img != null && img.length > 0) {
                                bmp = BitmapFactory.decodeByteArray(img, 0, img.length);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
            if (bmp != null) {
                synchronized (IMAGE_CACHE) {
                    if (IMAGE_CACHE.size() > 64) IMAGE_CACHE.clear();
                    IMAGE_CACHE.put(artist, bmp);
                }
            }
            final Bitmap out = bmp;
            MAIN.post(() -> { try { cb.onImage(out); } catch (Throwable ignored) {} });
        });
    }

    private static byte[] httpBytes(String url) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "SpotPlayer/5.7 (taste onboarding)");
            if (c.getResponseCode() != 200) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Center-cropped circle, for artist avatars. */
    public static Bitmap circleCrop(Bitmap src) {
        if (src == null) return null;
        int size = Math.min(src.getWidth(), src.getHeight());
        if (size <= 0) return null;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        float scale = Math.max((float) size / src.getWidth(), (float) size / src.getHeight());
        m.setScale(scale, scale);
        m.postTranslate((size - src.getWidth() * scale) / 2f,
                (size - src.getHeight() * scale) / 2f);
        shader.setLocalMatrix(m);
        paint.setShader(shader);
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
        return out;
    }
}
