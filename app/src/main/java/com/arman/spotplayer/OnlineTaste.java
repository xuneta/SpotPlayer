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
 * from the free keyless Deezer API (picture_big) with the own yt-dlp
 * resolver's YouTube thumbnail as fallback and a plain initial-letter tile
 * as last resort; images are cached in memory only. No Spotify creds needed.
 * (v5.7.1/5.7.2 used iTunes Search for artwork — its musicArtist results
 * carry NO artworkUrl100 field, so every artist showed a letter tile.)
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
        CATALOG.put("Hip-Hop", new String[]{
                "Drake", "Kendrick Lamar", "Eminem", "Travis Scott", "J. Cole",
                "21 Savage", "Nicki Minaj", "Post Malone", "Kanye West", "Lil Wayne",
                "Nas", "2Pac", "The Notorious B.I.G.", "Snoop Dogg", "Ice Cube",
                "Dr. Dre", "50 Cent", "DMX", "LL Cool J", "Run-DMC",
                "Public Enemy", "Beastie Boys", "Outkast", "Wu-Tang Clan", "Rakim",
                "KRS-One", "Big Daddy Kane", "Slick Rick", "Eazy-E", "N.W.A",
                "Cypress Hill", "Bone Thugs-n-Harmony", "Lauryn Hill", "Missy Elliott", "T.I.",
                "Ludacris", "Nelly", "Rick Ross", "Meek Mill", "Big Sean",
                "Wiz Khalifa", "Kid Cudi", "2 Chainz", "Migos", "Lil Baby",
                "Gunna", "Young Thug", "Future", "Lil Uzi Vert", "Playboi Carti",
                "A$AP Rocky", "Mac Miller", "Logic", "Juice WRLD", "XXXTentacion",
                "Lil Peep", "Pop Smoke", "Polo G", "Roddy Ricch", "DaBaby",
                "Jack Harlow", "Lil Nas X", "Doja Cat", "Cardi B", "Megan Thee Stallion",
                "Ice Spice", "GloRilla", "Lil Durk", "Yeat", "Central Cee",
                "Stormzy", "Skepta", "J Hus", "Headie One", "Little Simz",
                "Dizzee Rascal", "AJ Tracey", "Hichkas", "Yas", "Reza Pishro",
                "Bahram", "Amir Tataloo", "Tohi", "Sepehr Khalse", "Saman Wilson",
                "Mehrad Hidden", "Sohrab MJ", "Alireza JJ", "Ali Sorena", "Shahin Najafi",
                "Fadaei", "Gdaal", "Sadegh", "Hamed Fard", "Zedbazi",
                "Jay-Z", "Tyler the Creator", "NBA YoungBoy", "Ice-T", "Dave"
                });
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
                "Andy", "Arash",
                "Hichkas", "Yas", "Reza Pishro", "Bahram", "Amir Tataloo", "Tohi",
                "Sepehr Khalse", "Pootak", "Saman Wilson", "Mehrad Hidden",
                "Sohrab MJ", "Alireza JJ", "Erfan Paydar", "Ali Sorena",
                "Shahin Najafi", "Fadaei", "Gdaal", "Sadegh", "Hamed Fard",
                "Zedbazi"});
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
    private static final ExecutorService IMG_EXEC = Executors.newFixedThreadPool(4);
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
        if (res.size() > 200) res = res.subList(0, 200);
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

    // ----- artist images (v5.7.3) -----
    //
    // Order: (1) bundled drawable (ArtistPhotos, ~100 rappers, generated
    // from the own resolver /artists endpoint); (2) Deezer search for the
    // artist, photo bytes loaded through the own resolver /photo proxy
    // (so images work even if Deezer/Apple CDNs are blocked from the phone);
    // (3) letter tile. v5.7.1/5.7.2 used iTunes directly — its musicArtist
    // results carry NO artworkUrl100 field, so every artist showed a letter.

    public interface ImageCallback {
        void onImage(Bitmap bmp); // main thread, null on failure
    }

    /** Photo for an artist: bundled drawable first, else network via /photo. */
    public static void fetchArtistImage(Context ctx, String artist, ImageCallback cb) {
        synchronized (IMAGE_CACHE) {
            Bitmap cached = IMAGE_CACHE.get(artist);
            if (cached != null) {
                MAIN.post(() -> { try { cb.onImage(cached); } catch (Throwable ignored) {} });
                return;
            }
        }
        final Context appCtx = ctx == null ? null : ctx.getApplicationContext();
        IMG_EXEC.execute(() -> {
            Bitmap bmp = null;
            // 1) Bundled drawable.
            if (appCtx != null) {
                int res = ArtistPhotos.resFor(artist);
                if (res != 0) {
                    try { bmp = BitmapFactory.decodeResource(appCtx.getResources(), res); }
                    catch (Exception ignored) {}
                }
            }
            // 2) Deezer search -> picture URL -> bytes via /photo proxy.
            if (bmp == null) {
                try {
                    String url = "https://api.deezer.com/search/artist?q="
                            + URLEncoder.encode(artist, "UTF-8") + "&limit=1";
                    byte[] data = httpBytes(url);
                    if (data != null) {
                        JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
                        JSONArray arr = root.optJSONArray("data");
                        if (arr != null && arr.length() > 0) {
                            JSONObject a = arr.optJSONObject(0);
                            String art = a.optString("picture_big", "");
                            if (art.isEmpty()) art = a.optString("picture_medium", "");
                            if (!art.isEmpty()) bmp = fetchViaPhotoProxy(appCtx, art);
                        }
                    }
                } catch (Exception ignored) {}
            }
            if (bmp != null) {
                synchronized (IMAGE_CACHE) {
                    if (IMAGE_CACHE.size() > 96) IMAGE_CACHE.clear();
                    IMAGE_CACHE.put(artist, bmp);
                }
            }
            final Bitmap out = bmp;
            MAIN.post(() -> { try { cb.onImage(out); } catch (Throwable ignored) {} });
        });
    }

    /** Photo for a known CDN URL, loaded through the own resolver /photo proxy. */
    public static void fetchArtistImageByUrl(Context ctx, String cdnUrl, ImageCallback cb) {
        if (cdnUrl == null || cdnUrl.isEmpty()) {
            MAIN.post(() -> { try { cb.onImage(null); } catch (Throwable ignored) {} });
            return;
        }
        final String key = "url:" + cdnUrl;
        synchronized (IMAGE_CACHE) {
            Bitmap cached = IMAGE_CACHE.get(key);
            if (cached != null) {
                MAIN.post(() -> { try { cb.onImage(cached); } catch (Throwable ignored) {} });
                return;
            }
        }
        final Context appCtx = ctx == null ? null : ctx.getApplicationContext();
        IMG_EXEC.execute(() -> {
            Bitmap bmp = fetchViaPhotoProxy(appCtx, cdnUrl);
            if (bmp != null) {
                synchronized (IMAGE_CACHE) {
                    if (IMAGE_CACHE.size() > 96) IMAGE_CACHE.clear();
                    IMAGE_CACHE.put(key, bmp);
                }
            }
            final Bitmap out = bmp;
            MAIN.post(() -> { try { cb.onImage(out); } catch (Throwable ignored) {} });
        });
    }

    /** GET {resolver}/photo?url=<encoded CDN URL> -> image bytes. */
    private static Bitmap fetchViaPhotoProxy(Context appCtx, String cdnUrl) {
        try {
            String base = resolverBase(appCtx);
            String url = base + "/photo?url=" + URLEncoder.encode(cdnUrl, "UTF-8");
            byte[] img = httpBytes(url, 8000, 30000);
            if (img != null && img.length > 0) {
                return BitmapFactory.decodeByteArray(img, 0, img.length);
            }
        } catch (Exception ignored) {}
        return null;
    }

    // ----- live artist search (resolver /artists) -----

    public static final class ArtistHit {
        public final String name;
        public final String photo;
        public ArtistHit(String name, String photo) {
            this.name = name;
            this.photo = photo;
        }
    }

    public interface ArtistSearchCallback {
        void onResult(List<ArtistHit> hits); // main thread, never null
    }

    /** Live search: GET {resolver}/artists?q=... -> [{name, photo}]. */
    public static void searchArtists(Context ctx, String query, ArtistSearchCallback cb) {
        final Context appCtx = ctx == null ? null : ctx.getApplicationContext();
        IMG_EXEC.execute(() -> {
            List<ArtistHit> out = new ArrayList<>();
            try {
                String base = resolverBase(appCtx);
                String url = base + "/artists?q=" + URLEncoder.encode(query, "UTF-8");
                byte[] data = httpBytes(url, 8000, 30000);
                if (data != null) {
                    JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
                    JSONArray arr = root.optJSONArray("results");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            String n = o.optString("name", "");
                            if (!n.isEmpty()) {
                                out.add(new ArtistHit(n, o.optString("photo", "")));
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
            final List<ArtistHit> res = out;
            MAIN.post(() -> { try { cb.onResult(res); } catch (Throwable ignored) {} });
        });
    }

    /** Resolver base URL from the same "online" prefs OnlineApi uses. */
    private static String resolverBase(Context appCtx) {
        try {
            String base = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString("resolver_base", OnlineApi.DEFAULT_BASE);
            if (base != null && !base.trim().isEmpty()) return base.trim();
        } catch (Exception ignored) {}
        return OnlineApi.DEFAULT_BASE;
    }

    private static byte[] httpBytes(String url) throws Exception {
        return httpBytes(url, 8000, 15000);
    }

    private static byte[] httpBytes(String url, int connectMs, int readMs) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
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
