package com.arman.spotplayer;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;

/**
 * Spotify-free-style Shuffle Play for the Online tab (v5.7.1).
 *
 * Plays random tracks from the user's Taste Onboarding picks (or the built-in
 * default artist list when picks are empty / skipped). One random picked
 * artist -> resolver /search -> one random result -> its /stream URL through
 * Player.playStream. The next track is prefetched while the current one
 * plays (resolver search takes ~15 s), so track changes have no long gap.
 *
 * Autoplay: on track end the next random track starts automatically.
 * Next skips to a new random track; Previous walks back through history
 * (restarts the track first if >3 s in, like the normal player).
 * The same video is never played twice in a row (recent-ids set).
 * Audio ALWAYS comes from the resolver /stream proxy URL, never a direct
 * YouTube URL (IP-locked).
 */
public final class OnlineShuffle {

    public interface Listener {
        void onShuffleChanged(boolean active); // main thread
        void onLoadingNext(boolean loading);   // main thread
        void onShuffleError(String message);   // main thread
    }

    /** A resolved, playable track: metadata + proxy stream URL. */
    public static final class Resolved {
        public final String key; // recent-set key: resolver video id or "artist - title"
        public final String title;
        public final String artist;
        public final String album;
        public final long durationMs;
        public final String thumbUrl;
        public final String streamUrl;

        public Resolved(String key, String title, String artist, String album,
                        long durationMs, String thumbUrl, String streamUrl) {
            this.key = key == null ? "" : key;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.durationMs = durationMs;
            this.thumbUrl = thumbUrl;
            this.streamUrl = streamUrl;
        }
    }

    private static final int MAX_TRIES = 3;
    private static final int MAX_RECENT = 30;
    private static final int MAX_HISTORY = 60;

    private final Context appCtx;
    private final Random random = new Random();
    private final Handler main = new Handler(Looper.getMainLooper());

    private Listener listener;
    private boolean active;
    private boolean loadingNext;
    private List<String> pool = new ArrayList<>();
    private final List<Resolved> history = new ArrayList<>();
    private int historyPos = -1;
    private final LinkedHashSet<String> recentIds = new LinkedHashSet<>();
    private Resolved pending;
    private boolean prefetching;
    private int generation;

    public OnlineShuffle(Context ctx) {
        appCtx = ctx.getApplicationContext();
    }

    public void setListener(Listener l) { listener = l; }

    public boolean isActive() { return active; }

    public boolean isLoadingNext() { return loadingNext; }

    // ----- lifecycle -----

    public void start() {
        pool = new ArrayList<>(OnlineTaste.getPickedArtists(appCtx));
        if (pool.isEmpty()) {
            for (String a : OnlineTaste.DEFAULT_ARTISTS) pool.add(a);
        }
        active = true;
        history.clear();
        historyPos = -1;
        recentIds.clear();
        pending = null;
        prefetching = false;
        generation++;
        setLoading(true);
        notifyChanged(true);
        requestTrack(true, 1);
    }

    public void stop() {
        if (!active) return;
        active = false;
        generation++;
        pending = null;
        prefetching = false;
        setLoading(false);
        notifyChanged(false);
    }

    /** Track ended (Player hook): advance to the next random track. */
    public void onTrackEnded() {
        if (active) advanceForward();
    }

    /** Next button / skip: same as track end. */
    public void next() {
        if (active) advanceForward();
    }

    /** Previous button: restart if >3 s in, else walk back through history. */
    public void prev() {
        if (!active) return;
        if (Player.get().position() > 3000) {
            Player.get().seekTo(0);
            return;
        }
        if (historyPos > 0) {
            historyPos--;
            playHistoryCurrent();
        }
    }

    // ----- core flow -----

    private void advanceForward() {
        if (historyPos < history.size() - 1) {
            historyPos++;
            playHistoryCurrent();
            return;
        }
        if (pending != null) {
            Resolved r = pending;
            pending = null;
            playResolved(r);
            return;
        }
        setLoading(true);
        requestTrack(true, 1);
    }

    private void playHistoryCurrent() {
        Resolved r = history.get(historyPos);
        Player.get().playStream(appCtx, r.title, r.artist, r.album,
                r.durationMs, r.streamUrl, r.thumbUrl);
        if (historyPos == history.size() - 1) prefetchNext();
    }

    private void playResolved(Resolved r) {
        // If the user went back and a brand-new track plays, drop the "future".
        while (history.size() > historyPos + 1) history.remove(history.size() - 1);
        history.add(r);
        if (history.size() > MAX_HISTORY) history.remove(0);
        historyPos = history.size() - 1;
        recentIds.add(r.key);
        while (recentIds.size() > MAX_RECENT) {
            recentIds.remove(recentIds.iterator().next());
        }
        Player.get().playStream(appCtx, r.title, r.artist, r.album,
                r.durationMs, r.streamUrl, r.thumbUrl);
        prefetchNext();
    }

    /** Fetch the following track while the current one plays. */
    private void prefetchNext() {
        if (!active || pending != null || prefetching) return;
        prefetching = true;
        requestTrack(false, 1);
    }

    /**
     * Pick a random artist from the pool, search it, pick a random result,
     * resolve its audio. playNow=true plays the result immediately,
     * playNow=false stores it as the prefetched pending track.
     */
    private void requestTrack(final boolean playNow, final int attempt) {
        if (!active || pool.isEmpty()) return;
        final int gen = generation;
        final String artist = pool.get(random.nextInt(pool.size()));
        OnlineApi.search(appCtx, artist, new OnlineApi.SearchCallback() {
            @Override public void onResult(List<OnlineTrack> tracks) {
                if (!active || gen != generation) return;
                if (tracks == null || tracks.isEmpty()) {
                    retryOrFail(playNow, attempt, "No results for " + artist);
                    return;
                }
                List<OnlineTrack> cands = new ArrayList<>();
                for (OnlineTrack t : tracks) {
                    if (!recentIds.contains(trackKey(t))) cands.add(t);
                }
                if (cands.isEmpty()) cands = new ArrayList<>(tracks);
                // Never repeat the immediately-last track when a choice exists.
                if (cands.size() > 1 && !history.isEmpty()) {
                    String lastKey = history.get(history.size() - 1).key;
                    List<OnlineTrack> filtered = new ArrayList<>();
                    for (OnlineTrack t : cands) {
                        if (!trackKey(t).equals(lastKey)) filtered.add(t);
                    }
                    if (!filtered.isEmpty()) cands = filtered;
                }
                OnlineTrack pick = cands.get(random.nextInt(cands.size()));
                resolveAndDeliver(pick, gen, playNow, attempt);
            }

            @Override public void onError(String message) {
                if (!active || gen != generation) return;
                retryOrFail(playNow, attempt, message);
            }
        });
    }

    private void resolveAndDeliver(final OnlineTrack pick, final int gen,
                                   final boolean playNow, final int attempt) {
        if (pick.source == OnlineTrack.SOURCE_RESOLVER) {
            deliver(new Resolved(pick.id, pick.title, pick.artist, pick.album,
                    pick.durationMs, pick.thumbUrl,
                    OnlineApi.streamUrl(appCtx, pick.id)), gen, playNow);
            return;
        }
        OnlineApi.resolveAudio(appCtx, pick, new OnlineApi.AudioCallback() {
            @Override public void onReady(String streamUrl, long durationMs) {
                if (!active || gen != generation) return;
                String vid = "";
                try {
                    vid = Uri.parse(streamUrl).getQueryParameter("v");
                } catch (Exception ignored) {}
                if (vid == null) vid = "";
                deliver(new Resolved(vid.isEmpty() ? trackKey(pick) : "v:" + vid,
                        pick.title, pick.artist, pick.album, durationMs,
                        pick.thumbUrl, streamUrl), gen, playNow);
            }

            @Override public void onError(String message) {
                if (!active || gen != generation) return;
                retryOrFail(playNow, attempt, message);
            }
        });
    }

    private void deliver(Resolved r, int gen, boolean playNow) {
        if (!active || gen != generation) return;
        if (playNow) {
            setLoading(false);
            playResolved(r);
        } else {
            pending = r;
            prefetching = false;
        }
    }

    private void retryOrFail(boolean playNow, int attempt, String why) {
        if (!active) return;
        if (attempt < MAX_TRIES) {
            // Keep prefetching=true during a prefetch retry so a second
            // parallel prefetch cannot start while this one is in flight.
            requestTrack(playNow, attempt + 1);
            return;
        }
        if (!playNow) prefetching = false;
        setLoading(false);
        if (playNow && listener != null) {
            final String msg = "Couldn't find a track (" + why + ") — check connection";
            main.post(() -> { try { listener.onShuffleError(msg); } catch (Throwable ignored) {} });
        }
    }

    /** Recent-set key: resolver video id, or "artist - title" for Spotify hits. */
    private static String trackKey(OnlineTrack t) {
        if (t.source == OnlineTrack.SOURCE_RESOLVER) return "v:" + t.id;
        return "s:" + t.artist + " - " + t.title;
    }

    // ----- listener plumbing -----

    private void notifyChanged(final boolean on) {
        if (listener == null) return;
        main.post(() -> { try { listener.onShuffleChanged(on); } catch (Throwable ignored) {} });
    }

    private void setLoading(final boolean loading) {
        if (loadingNext == loading) return;
        loadingNext = loading;
        if (listener == null) return;
        main.post(() -> { try { listener.onLoadingNext(loading); } catch (Throwable ignored) {} });
    }
}
