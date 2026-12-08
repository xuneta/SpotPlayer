package com.arman.spotplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Online search results, reusing the local item_song row layout. */
public class OnlineAdapter extends BaseAdapter {

    private final Context ctx;
    private final LayoutInflater inflater;
    private final List<OnlineTrack> tracks = new ArrayList<>();

    public OnlineAdapter(Context ctx) {
        this.ctx = ctx;
        this.inflater = LayoutInflater.from(ctx);
    }

    public void setTracks(List<OnlineTrack> in) {
        tracks.clear();
        if (in != null) tracks.addAll(in);
        notifyDataSetChanged();
    }

    public void clear() {
        tracks.clear();
        notifyDataSetChanged();
    }

    @Override public int getCount() { return tracks.size(); }

    @Override public OnlineTrack getItem(int position) { return tracks.get(position); }

    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        if (v == null) {
            v = inflater.inflate(R.layout.item_song, parent, false);
        }
        OnlineTrack t = getItem(position);
        ImageView art = v.findViewById(R.id.songArt);
        TextView title = v.findViewById(R.id.songTitle);
        TextView artist = v.findViewById(R.id.songArtist);
        TextView duration = v.findViewById(R.id.songDuration);
        ImageView eq = v.findViewById(R.id.songEq);
        eq.setVisibility(View.GONE);

        title.setText(t.title);
        title.setTextColor(ctx.getColor(R.color.spotify_white));
        artist.setText(t.artist + (t.album.isEmpty() ? "" : "  ·  " + t.album));
        duration.setText(t.durationMs > 0
                ? Song.formatTime(t.durationMs) : "");

        art.setTag(t.thumbUrl);
        art.clearColorFilter();
        if (t.thumbUrl.isEmpty()) {
            art.setImageResource(R.drawable.ic_note);
            art.setColorFilter(ctx.getColor(R.color.spotify_gray));
        } else {
            art.setImageResource(R.drawable.ic_note);
            art.setColorFilter(ctx.getColor(R.color.spotify_gray));
            final String url = t.thumbUrl;
            CoverFetcher.download(url, data -> {
                if (data == null || data.length == 0) return;
                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bmp == null) return;
                art.post(() -> {
                    Object tag = art.getTag();
                    if (url.equals(tag)) {
                        art.clearColorFilter();
                        art.setImageBitmap(bmp);
                    }
                });
            });
        }
        return v;
    }
}
