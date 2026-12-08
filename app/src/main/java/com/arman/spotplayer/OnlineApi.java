package com.arman.spotplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Online search for the Online tab (v5.7.0, Spotube-style).
 *
 * Path A (default, no keys): our own resolver on the Turkey server.
 *   GET {base}/search?q=... -> {"results":[{"id","title","artist",
 *   "duration","thumb"}]} (duration in seconds)
 *   GET {base}/stream?v=VIDEO_ID -> audio/mp4 bytes, Range-capable.
 *   The app ALWAYS plays the /stream proxy URL, never a direct YouTube
 *   URL: raw googlevideo URLs are IP-locked and die on the phone.
 *
 * Path B (optional): Spotify Web API metadata via client-credentials flow.
 *   No user login, no Premium needed for search. Client ID + secret live
 *   only in SharedPreferences ("online") — never hardcoded, never committed.
 *   A Spotify hit has no audio of its own: tapping it resolves audio by
 *   asking the resolver for "artist - title" and playing the first hit.
 *
 * All network runs on a background executor; callbacks post to main.
 */
public final class OnlineApi {

    /** Default resolver base. Changeable from the Online settings dialog. */
    public static final String DEFAULT_BASE = "http://45.136.5.27:8894";

    private static final String PREFS = "online";
    private static final String K_BASE = "resolver_base";
    private static final String K_SPOTIFY_ID = "spotify_id";
    private static final String K_SPOTIFY_SECRET = "spotify_secret";

    private static final String SPOTIFY_TOKEN_URL = "https://accounts.spotify.com/api/token";
    private static final String SPOTIFY_SEARCH_URL = "https://api.spotify.com/v1/search";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);

    // Spotify client-credentials token cache (app-wide, in memory only).
    private static String cachedToken;
    private static long tokenExpiresAtMs;

    private OnlineApi() {}

    public interface SearchCallback {
        void onResult(List<OnlineTrack> tracks); // main thread
        void onError(String message);            // main thread
    }

    public interface AudioCallback {
        void onReady(String streamUrl, long durationMs); // main thread
        void onError(String message);                     // main thread
    }

    // ----- settings -----

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getResolverBase(Context ctx) {
        String base = prefs(ctx).getString(K_BASE, DEFAULT_BASE);
        if (base == null || base.trim().isEmpty()) base = DEFAULT_BASE;
        base = base.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base;
    }

    public static String getSpotifyId(Context ctx) {
        return prefs(ctx).getString(K_SPOTIFY_ID, "");
    }

    public static String getSpotifySecret(Context ctx) {
        return prefs(ctx).getString(K_SPOTIFY_SECRET, "");
    }

    public static void saveSettings(Context ctx, String spotifyId,
                                    String spotifySecret, String resolverBase) {
        SharedPreferences.Editor e = prefs(ctx).edit();
        e.putString(K_SPOTIFY_ID, spotifyId == null ? "" : spotifyId.trim());
        e.putString(K_SPOTIFY_SECRET, spotifySecret == null ? "" : spotifySecret.trim());
        String base = resolverBase == null || resolverBase.trim().isEmpty()
                ? DEFAULT_BASE : resolverBase.trim();
        e.putString(K_BASE, base);
        e.apply();
        // A changed secret must not keep using a token minted with the old one.
        cachedToken = null;
        tokenExpiresAtMs = 0;
    }

    public static boolean hasSpotifyCreds(Context ctx) {
        return !getSpotifyId(ctx).isEmpty() && !getSpotifySecret(ctx).isEmpty();
    }

    /** Full playable stream URL for a resolver video id. */
    public static String streamUrl(Context ctx, String videoId) {
        return getResolverBase(ctx) + "/stream?v=" + enc(videoId);
    }

    // ----- search -----

    /** Path A unless Spotify creds are set, in which case path B. */
    public static void search(Context ctx, String query, SearchCallback cb) {
        final Context app = ctx.getApplicationContext();
        final String q = query == null ? "" : query.trim();
        EXECUTOR.execute(() -> {
            try {
                List<OnlineTrack> out;
                if (hasSpotifyCreds(app)) {
                    out = searchSpotify(app, q);
                } else {
                    out = searchResolver(getResolverBase(app), q);
                }
                final List<OnlineTrack> res = out;
                MAIN.post(() -> {
                    try { cb.onResult(res); } catch (Throwable ignored) {}
                });
            } catch (Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : "Search failed";
                MAIN.post(() -> {
                    try { cb.onError(msg); } catch (Throwable ignored) {}
                });
            }
        });
    }

    /** Resolve playable audio for a track (Spotify hit -> resolver lookup). */
    public static void resolveAudio(Context ctx, OnlineTrack track, AudioCallback cb) {
        final Context app = ctx.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                String base = getResolverBase(app);
                List<OnlineTrack> hits = searchResolver(base, track.audioQuery());
                if (hits.isEmpty()) throw new Exception("No playable audio found");
                OnlineTrack first = hits.get(0);
                final String url = base + "/stream?v=" + enc(first.id);
                final long dur = first.durationMs > 0 ? first.durationMs : track.durationMs;
                MAIN.post(() -> {
                    try { cb.onReady(url, dur); } catch (Throwable ignored) {}
                });
            } catch (Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : "Resolve failed";
                MAIN.post(() -> {
                    try { cb.onError(msg); } catch (Throwable ignored) {}
                });
            }
        });
    }

    // ----- resolver (path A) -----

    private static List<OnlineTrack> searchResolver(String base, String q) throws Exception {
        List<OnlineTrack> out = new ArrayList<>();
        String json = httpGet(base + "/search?q=" + enc(q), null);
        if (json == null) throw new Exception("Resolver unreachable");
        JSONObject root = new JSONObject(json);
        JSONArray results = root.optJSONArray("results");
        if (results == null) return out;
        for (int i = 0; i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "");
            if (id.isEmpty()) continue;
            long durMs = o.optLong("duration", 0) * 1000L;
            out.add(new OnlineTrack(OnlineTrack.SOURCE_RESOLVER, id,
                    o.optString("title", ""), o.optString("artist", ""),
                    "", durMs, o.optString("thumb", "")));
        }
        return out;
    }

    // ----- Spotify (path B) -----

    private static List<OnlineTrack> searchSpotify(Context ctx, String q) throws Exception {
        String token = spotifyToken(ctx, false);
        String json = httpGet(SPOTIFY_SEARCH_URL + "?q=" + enc(q)
                + "&type=track&limit=10", "Bearer " + token);
        if (json == null) {
            // Token may have died early: mint a fresh one and retry once.
            token = spotifyToken(ctx, true);
            json = httpGet(SPOTIFY_SEARCH_URL + "?q=" + enc(q)
                    + "&type=track&limit=10", "Bearer " + token);
        }
        if (json == null) throw new Exception("Spotify search failed");
        List<OnlineTrack> out = new ArrayList<>();
        JSONObject tracks = new JSONObject(json).optJSONObject("tracks");
        if (tracks == null) return out;
        JSONArray items = tracks.optJSONArray("items");
        if (items == null) return out;
        for (int i = 0; i < items.length(); i++) {
            JSONObject t = items.optJSONObject(i);
            if (t == null) continue;
            String id = t.optString("id", "");
            if (id.isEmpty()) continue;
            StringBuilder artists = new StringBuilder();
            JSONArray arr = t.optJSONArray("artists");
            if (arr != null) {
                for (int j = 0; j < arr.length(); j++) {
                    JSONObject a = arr.optJSONObject(j);
                    if (a == null) continue;
                    if (artists.length() > 0) artists.append(", ");
                    artists.append(a.optString("name", ""));
                }
            }
            JSONObject album = t.optJSONObject("album");
            String albumName = "";
            String cover = "";
            if (album != null) {
                albumName = album.optString("name", "");
                JSONArray images = album.optJSONArray("images");
                if (images != null && images.length() > 0) {
                    JSONObject img = images.optJSONObject(0);
                    if (img != null) cover = img.optString("url", "");
                }
            }
            out.add(new OnlineTrack(OnlineTrack.SOURCE_SPOTIFY, id,
                    t.optString("name", ""), artists.toString(),
                    albumName, t.optLong("duration_ms", 0), cover));
        }
        return out;
    }

    /** Client-credentials token, cached until shortly before expiry. */
    private static synchronized String spotifyToken(Context ctx, boolean forceRefresh)
            throws Exception {
        long now = System.currentTimeMillis();
        if (!forceRefresh && cachedToken != null && now < tokenExpiresAtMs) {
            return cachedToken;
        }
        String id = getSpotifyId(ctx);
        String secret = getSpotifySecret(ctx);
        String basic = Base64.encodeToString(
                (id + ":" + secret).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(SPOTIFY_TOKEN_URL).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Basic " + basic);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] body = "grant_type=client_credentials".getBytes(StandardCharsets.UTF_8);
            c.setRequestProperty("Content-Length", String.valueOf(body.length));
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            if (c.getResponseCode() != 200) {
                throw new Exception("Spotify login failed (" + c.getResponseCode()
                        + ") — check Client ID / Secret");
            }
            byte[] bytes = readAll(c.getInputStream());
            JSONObject o = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            String token = o.optString("access_token", "");
            if (token.isEmpty()) throw new Exception("Spotify login failed");
            long expiresIn = o.optLong("expires_in", 3600);
            cachedToken = token;
            tokenExpiresAtMs = now + Math.max(60, expiresIn - 60) * 1000L;
            return token;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ----- http -----

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String httpGet(String url, String auth) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            // Resolver search scrapes YouTube and can take ~15 s.
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "SpotPlayer/5.7 (online search)");
            if (auth != null) c.setRequestProperty("Authorization", auth);
            if (c.getResponseCode() != 200) return null;
            return new String(readAll(c.getInputStream()), StandardCharsets.UTF_8);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
