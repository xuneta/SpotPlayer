package com.arman.spotplayer;

/**
 * One online search hit.
 * source RESOLVER: a YouTube result from our own resolver (id = video id,
 * audio comes from resolver /stream). source SPOTIFY: Spotify Web API
 * metadata (id = Spotify track id, audio is resolved through the resolver
 * by "artist - title" at tap time).
 */
public final class OnlineTrack {
    public static final int SOURCE_RESOLVER = 0;
    public static final int SOURCE_SPOTIFY = 1;

    public final int source;
    public final String id;
    public final String title;
    public final String artist;
    public final String album;
    public final long durationMs;
    public final String thumbUrl;

    public OnlineTrack(int source, String id, String title, String artist,
                       String album, long durationMs, String thumbUrl) {
        this.source = source;
        this.id = id == null ? "" : id;
        this.title = title == null || title.isEmpty() ? "Unknown title" : title;
        this.artist = artist == null || artist.isEmpty() ? "Unknown artist" : artist;
        this.album = album == null ? "" : album;
        this.durationMs = Math.max(0, durationMs);
        this.thumbUrl = thumbUrl == null ? "" : thumbUrl;
    }

    /** Query used to find playable audio for this track on the resolver. */
    public String audioQuery() {
        return artist + " - " + title;
    }
}
