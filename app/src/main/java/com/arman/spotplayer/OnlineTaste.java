package com.arman.spotplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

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
 * Spotify-style Taste Onboarding (v5.7.1).
 *
 * First time the Online tab opens, the user picks genres (step 1, optional)
 * and then artists (step 2). Like Spotify, at least MIN_ARTISTS artists
 * must be picked before Continue enables (counter shows e.g. "2/3 artists");
 * Skip saves an empty pick set and Shuffle falls back to DEFAULT_ARTISTS.
 * Picks live in SharedPreferences "online" (same file as OnlineApi).
 * Artist images come from the free keyless iTunes Search API with a plain
 * initial-letter tile as fallback; images are cached in memory only.
 * No Spotify creds are needed for onboarding.
 */
public final class OnlineTaste {

    /** Minimum artists before Continue enables (user-corrected: 3, not 5). */
    public static final int MIN_ARTISTS = 3;

    public static final String[] GENRES = {
            "Pop", "Hip-Hop", "Rock", "R&B", "Electronic", "Dance",
            "Latin", "K-Pop", "Indie", "Metal", "Jazz", "Classical",
            "Persian", "Country"
    };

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

    private static final String PREFS = "online";
    private static final String K_ONBOARDED = "taste_onboarded";
    private static final String K_GENRES = "taste_genres";
    private static final String K_ARTISTS = "taste_artists";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IMG_EXEC = Executors.newFixedThreadPool(2);
    private static final Map<String, Bitmap> IMAGE_CACHE = new HashMap<>();

    private OnlineTaste() {}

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

    private static int dp(Context ctx, float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    // ----- onboarding dialog -----

    /**
     * Two-step Taste Onboarding. Step 1: genre chips (optional). Step 2:
     * artist grid, at least MIN_ARTISTS to Continue (Skip saves empty picks).
     * onDone runs on the UI thread after Save or Skip. Pre-selects any
     * previously saved picks (used by "Edit your picks").
     */
    public static void showOnboarding(Activity activity, Runnable onDone) {
        if (activity == null || activity.isFinishing()) return;
        final Context ctx = activity;

        final LinkedHashSet<String> selGenres = new LinkedHashSet<>(getPickedGenres(ctx));
        final LinkedHashSet<String> selArtists = new LinkedHashSet<>(getPickedArtists(ctx));
        final List<String> gridArtists = new ArrayList<>();
        final ArtistAdapter[] adapterHolder = new ArtistAdapter[1];

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, 20);
        root.setPadding(pad, dp(ctx, 8), pad, pad);

        // ---- step 1: genres ----
        ScrollView step1 = new ScrollView(ctx);
        LinearLayout step1Inner = new LinearLayout(ctx);
        step1Inner.setOrientation(LinearLayout.VERTICAL);
        step1.addView(step1Inner);

        TextView t1 = new TextView(ctx);
        t1.setText("What do you like?");
        t1.setTextColor(0xFFFFFFFF);
        t1.setTextSize(22);
        t1.setTypeface(null, android.graphics.Typeface.BOLD);
        step1Inner.addView(t1);

        TextView s1 = new TextView(ctx);
        s1.setText("Pick some genres to start with (optional).");
        s1.setTextColor(0xFFB3B3B3);
        s1.setTextSize(14);
        s1.setPadding(0, dp(ctx, 6), 0, dp(ctx, 16));
        step1Inner.addView(s1);

        GridLayout genreGrid = new GridLayout(ctx);
        genreGrid.setColumnCount(3);
        step1Inner.addView(genreGrid);

        final List<TextView> genreChips = new ArrayList<>();
        for (String g : GENRES) {
            TextView chip = new TextView(ctx);
            chip.setText(g);
            chip.setTextSize(14);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
            chip.setBackgroundResource(R.drawable.bg_sort_chip);
            chip.setTextColor(0xFFFFFFFF);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                if (selGenres.contains(g)) {
                    selGenres.remove(g);
                    chip.setBackgroundResource(R.drawable.bg_sort_chip);
                    chip.setTextColor(0xFFFFFFFF);
                } else {
                    selGenres.add(g);
                    chip.setBackgroundResource(R.drawable.bg_green_btn);
                    chip.setTextColor(0xFF000000);
                }
            });
            if (selGenres.contains(g)) {
                chip.setBackgroundResource(R.drawable.bg_green_btn);
                chip.setTextColor(0xFF000000);
            }
            genreChips.add(chip);
            genreGrid.addView(chip);
        }

        TextView nextBtn = new TextView(ctx);
        nextBtn.setText("Next");
        nextBtn.setGravity(Gravity.CENTER);
        nextBtn.setTextColor(0xFF000000);
        nextBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        nextBtn.setTextSize(15);
        nextBtn.setBackgroundResource(R.drawable.bg_green_btn);
        nextBtn.setPadding(0, dp(ctx, 12), 0, dp(ctx, 12));
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextLp.topMargin = dp(ctx, 20);
        nextBtn.setLayoutParams(nextLp);

        TextView skip1 = new TextView(ctx);
        skip1.setText("Skip");
        skip1.setGravity(Gravity.CENTER);
        skip1.setTextColor(0xFFB3B3B3);
        skip1.setTextSize(14);
        skip1.setPadding(0, dp(ctx, 14), 0, 0);
        step1Inner.addView(nextBtn);
        step1Inner.addView(skip1);

        // ---- step 2: artists ----
        LinearLayout step2 = new LinearLayout(ctx);
        step2.setOrientation(LinearLayout.VERTICAL);
        step2.setVisibility(View.GONE);

        TextView t2 = new TextView(ctx);
        t2.setText("Pick at least " + MIN_ARTISTS + " artists");
        t2.setTextColor(0xFFFFFFFF);
        t2.setTextSize(22);
        t2.setTypeface(null, android.graphics.Typeface.BOLD);
        step2.addView(t2);

        TextView counter = new TextView(ctx);
        counter.setTextColor(0xFFB3B3B3);
        counter.setTextSize(14);
        counter.setPadding(0, dp(ctx, 6), 0, dp(ctx, 12));
        step2.addView(counter);

        GridView grid = new GridView(ctx);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(ctx, 12));
        grid.setVerticalSpacing(dp(ctx, 16));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 380));
        grid.setLayoutParams(gridLp);
        step2.addView(grid);

        TextView hint = new TextView(ctx);
        hint.setText("Tip: pick an artist and similar ones will show up below.");
        hint.setTextColor(0xFFB3B3B3);
        hint.setTextSize(12);
        hint.setPadding(0, dp(ctx, 10), 0, 0);
        step2.addView(hint);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(ctx, 16);
        btnRow.setLayoutParams(rowLp);

        TextView backBtn = new TextView(ctx);
        backBtn.setText("Back");
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setTextColor(0xFFFFFFFF);
        backBtn.setTextSize(14);
        backBtn.setBackgroundResource(R.drawable.bg_sort_chip);
        backBtn.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));

        TextView skip2 = new TextView(ctx);
        skip2.setText("Skip");
        skip2.setGravity(Gravity.CENTER);
        skip2.setTextColor(0xFFB3B3B3);
        skip2.setTextSize(14);
        skip2.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));

        TextView continueBtn = new TextView(ctx);
        continueBtn.setText("Continue");
        continueBtn.setGravity(Gravity.CENTER);
        continueBtn.setTextColor(0xFF000000);
        continueBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        continueBtn.setTextSize(15);
        continueBtn.setBackgroundResource(R.drawable.bg_green_btn);
        continueBtn.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        LinearLayout.LayoutParams contLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        contLp.leftMargin = dp(ctx, 8);
        continueBtn.setLayoutParams(contLp);

        btnRow.addView(backBtn);
        btnRow.addView(skip2);
        btnRow.addView(continueBtn);
        step2.addView(btnRow);

        root.addView(step1);
        root.addView(step2);

        final AlertDialog[] dialogHolder = new AlertDialog[1];

        Runnable refreshCounter = () -> {
            counter.setText(selArtists.size() + "/" + MIN_ARTISTS + " artists");
            boolean ok = selArtists.size() >= MIN_ARTISTS;
            continueBtn.setEnabled(ok);
            continueBtn.setAlpha(ok ? 1f : 0.4f);
        };

        ArtistAdapter adapter = new ArtistAdapter(ctx, gridArtists, selArtists,
                () -> {
                    refreshCounter.run();
                    // Spotify-style: after picking an artist, suggest similar ones.
                    // (Only the most recently picked artist's genre-mates.)
                    if (!gridArtists.isEmpty()) {
                        // find last picked artist present in the grid
                        String last = null;
                        for (int i = gridArtists.size() - 1; i >= 0; i--) {
                            if (selArtists.contains(gridArtists.get(i))) {
                                last = gridArtists.get(i);
                                break;
                            }
                        }
                        if (last != null) {
                            int added = 0;
                            for (String g : genresOf(last)) {
                                String[] names = CATALOG.get(g);
                                if (names == null) continue;
                                for (String n : names) {
                                    if (added >= 3) break;
                                    if (!gridArtists.contains(n) && !selArtists.contains(n)) {
                                        gridArtists.add(n);
                                        added++;
                                    }
                                }
                                if (added >= 3) break;
                            }
                            if (added > 0) adapterHolder[0].notifyDataSetChanged();
                        }
                    }
                });
        adapterHolder[0] = adapter;
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> {
            String name = gridArtists.get(position);
            if (selArtists.contains(name)) selArtists.remove(name);
            else selArtists.add(name);
            adapter.notifyDataSetChanged();
            refreshCounter.run();
            // similar-artists suggestion runs via the adapter callback below
            // (kept here too so a tap always refreshes suggestions)
            adapter.onArtistToggled(name);
        });

        nextBtn.setOnClickListener(v -> {
            gridArtists.clear();
            gridArtists.addAll(artistsForGenres(new ArrayList<>(selGenres)));
            // keep previously picked artists visible even if genres changed
            for (String a : selArtists) {
                if (!gridArtists.contains(a)) gridArtists.add(0, a);
            }
            adapter.notifyDataSetChanged();
            refreshCounter.run();
            step1.setVisibility(View.GONE);
            step2.setVisibility(View.VISIBLE);
        });
        backBtn.setOnClickListener(v -> {
            step2.setVisibility(View.GONE);
            step1.setVisibility(View.VISIBLE);
        });
        Runnable doSkip = () -> {
            saveSkipped(ctx);
            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
            if (onDone != null) onDone.run();
        };
        skip1.setOnClickListener(v -> doSkip.run());
        skip2.setOnClickListener(v -> doSkip.run());
        continueBtn.setOnClickListener(v -> {
            if (selArtists.size() < MIN_ARTISTS) return;
            savePicks(ctx, new ArrayList<>(selGenres), new ArrayList<>(selArtists));
            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
            if (onDone != null) onDone.run();
        });
        refreshCounter.run();

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .setCancelable(false)
                .create();
        dialogHolder[0] = dialog;
        dialog.show();
    }

    // ----- artist grid adapter -----

    private static final class ArtistAdapter extends BaseAdapter {
        private final Context ctx;
        private final List<String> artists;
        private final Set<String> selected;
        private final Runnable onToggle;

        ArtistAdapter(Context ctx, List<String> artists, Set<String> selected,
                      Runnable onToggle) {
            this.ctx = ctx;
            this.artists = artists;
            this.selected = selected;
            this.onToggle = onToggle;
        }

        /** Called after a tap so similar artists can be suggested. */
        void onArtistToggled(String name) {
            if (onToggle != null) onToggle.run();
        }

        @Override public int getCount() { return artists.size(); }
        @Override public String getItem(int position) { return artists.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout cell = convertView instanceof LinearLayout
                    ? (LinearLayout) convertView : null;
            FrameLayout frame;
            TextView letter;
            ImageView art;
            TextView name;
            if (cell == null) {
                cell = new LinearLayout(ctx);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                frame = new FrameLayout(ctx);
                LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                        dp(ctx, 84), dp(ctx, 84));
                frame.setLayoutParams(flp);
                letter = new TextView(ctx);
                letter.setGravity(Gravity.CENTER);
                letter.setTextColor(0xFFFFFFFF);
                letter.setTextSize(28);
                letter.setTypeface(null, android.graphics.Typeface.BOLD);
                letter.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                art = new ImageView(ctx);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                frame.addView(letter);
                frame.addView(art);
                name = new TextView(ctx);
                name.setGravity(Gravity.CENTER);
                name.setTextColor(0xFFFFFFFF);
                name.setTextSize(12);
                name.setMaxLines(1);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.topMargin = dp(ctx, 6);
                name.setLayoutParams(nlp);
                cell.addView(frame);
                cell.addView(name);
                cell.setTag(new View[]{frame, letter, art, name});
            } else {
                View[] held = (View[]) cell.getTag();
                frame = (FrameLayout) held[0];
                letter = (TextView) held[1];
                art = (ImageView) held[2];
                name = (TextView) held[3];
            }

            String artist = getItem(position);
            name.setText(artist);
            boolean isSel = selected.contains(artist);
            name.setTextColor(isSel ? 0xFF1ABC54 : 0xFFFFFFFF);

            // Selected ring around the avatar.
            if (isSel) {
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setStroke(dp(ctx, 3), 0xFF1ABC54);
                frame.setBackground(ring);
                frame.setPadding(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3));
            } else {
                frame.setBackground(null);
                frame.setPadding(0, 0, 0, 0);
            }

            // Letter tile fallback (always underneath the photo).
            String initial = artist.isEmpty() ? "?" : artist.substring(0, 1).toUpperCase();
            letter.setText(initial);
            GradientDrawable tile = new GradientDrawable();
            tile.setShape(GradientDrawable.OVAL);
            tile.setColor(TILE_COLORS[Math.abs(artist.hashCode()) % TILE_COLORS.length]);
            letter.setBackground(tile);
            letter.setVisibility(View.VISIBLE);
            art.setImageBitmap(null);
            art.setTag(artist);
            final String url = artist;
            fetchArtistImage(artist, bmp -> {
                if (bmp == null) return;
                if (!url.equals(art.getTag())) return; // recycled cell
                art.setImageBitmap(circleCrop(bmp));
                letter.setVisibility(View.GONE);
            });
            return cell;
        }
    }
}
