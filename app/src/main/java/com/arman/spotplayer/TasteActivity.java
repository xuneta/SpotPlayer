package com.arman.spotplayer;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Full-screen Taste Onboarding (v5.7.2 redesign).
 *
 * Spotify-style: big bold title, large colorful genre cards with a rotated
 * note, big circular artist photos with a green check when picked, and a
 * pinned green CTA. Replaces the grey AlertDialog of v5.7.1, which looked
 * weak on the user's phone. Back on step 2 returns to step 1; Back on
 * step 1 closes without saving (onboarding shows again next visit).
 */
public final class TasteActivity extends Activity {

    private ScrollView scroll;
    private LinearLayout content;
    private TextView title, subtitle, stepLabel, cta, skip, back;
    private EditText searchBox;
    private TextView searchStatus;
    private final LinkedHashSet<String> selGenres = new LinkedHashSet<>();
    private final LinkedHashSet<String> selArtists = new LinkedHashSet<>();
    private final List<String> gridArtists = new ArrayList<>();
    /** Artists found via live search: name -> CDN photo URL. */
    private final Map<String, String> searchedPhotos = new java.util.LinkedHashMap<>();
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchPending;
    private int searchSeq;
    private final Map<String, View> genreCards = new HashMap<>();
    private int step = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.layout_taste);
        selGenres.addAll(OnlineTaste.getPickedGenres(this));
        selArtists.addAll(OnlineTaste.getPickedArtists(this));
        scroll = findViewById(R.id.tasteScroll);
        content = findViewById(R.id.tasteContent);
        title = findViewById(R.id.tasteTitle);
        subtitle = findViewById(R.id.tasteSubtitle);
        stepLabel = findViewById(R.id.tasteStep);
        cta = findViewById(R.id.tasteCta);
        skip = findViewById(R.id.tasteSkip);
        back = findViewById(R.id.tasteBack);
        searchBox = findViewById(R.id.tasteSearch);
        searchStatus = findViewById(R.id.tasteSearchStatus);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (searchPending != null) searchHandler.removeCallbacks(searchPending);
                final String q = s.toString().trim();
                if (q.length() < 2) {
                    searchStatus.setVisibility(View.GONE);
                    return;
                }
                searchPending = () -> runArtistSearch(q);
                searchHandler.postDelayed(searchPending, 500);
            }
        });
        cta.setOnClickListener(v -> onCta());
        skip.setOnClickListener(v -> {
            OnlineTaste.saveSkipped(this);
            setResult(RESULT_OK);
            finish();
        });
        back.setOnClickListener(v -> {
            if (step == 2) showStep1();
            else finish();
        });
        showStep1();
    }

    @Override
    public void onBackPressed() {
        if (step == 2) showStep1();
        else finish();
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void onCta() {
        if (step == 1) {
            showStep2();
            return;
        }
        if (selArtists.size() < OnlineTaste.MIN_ARTISTS) return;
        OnlineTaste.savePicks(this,
                new ArrayList<>(selGenres), new ArrayList<>(selArtists));
        setResult(RESULT_OK);
        finish();
    }

    // ----- step 1: genres -----

    private void showStep1() {
        step = 1;
        stepLabel.setText("Step 1 of 2");
        back.setVisibility(View.GONE);
        searchBox.setVisibility(View.GONE);
        searchStatus.setVisibility(View.GONE);
        title.setText("What do you like?");
        subtitle.setText("Pick some genres to start with (optional).");
        cta.setText("Next");
        cta.setEnabled(true);
        cta.setAlpha(1f);
        content.removeAllViews();
        genreCards.clear();
        String[] genres = OnlineTaste.GENRES;
        for (int i = 0; i < genres.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(12);
            row.setLayoutParams(rlp);
            row.addView(genreCard(genres[i], 0));
            if (i + 1 < genres.length) {
                row.addView(genreCard(genres[i + 1], 1));
            } else {
                View spacer = new View(this);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                row.addView(spacer);
            }
            content.addView(row);
        }
    }

    /** One large Spotify-style genre card: solid color, bold name, rotated note. */
    private View genreCard(String genre, int indexInRow) {
        FrameLayout card = new FrameLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(84), 1f);
        lp.setMargins(indexInRow == 0 ? 0 : dp(6), 0,
                indexInRow == 0 ? dp(6) : 0, 0);
        card.setLayoutParams(lp);
        card.setClipToOutline(true);

        TextView note = new TextView(this);
        note.setText("♪");
        note.setTextSize(52);
        note.setTextColor(0x40FFFFFF);
        note.setRotation(25f);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.gravity = Gravity.BOTTOM | Gravity.END;
        nlp.bottomMargin = dp(-16);
        nlp.rightMargin = dp(-2);
        note.setLayoutParams(nlp);
        card.addView(note);

        TextView name = new TextView(this);
        name.setText(genre);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(17);
        name.setTypeface(null, Typeface.BOLD);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP | Gravity.START;
        tlp.leftMargin = dp(12);
        tlp.topMargin = dp(10);
        name.setLayoutParams(tlp);
        card.addView(name);

        TextView check = new TextView(this);
        check.setText("✓");
        check.setGravity(Gravity.CENTER);
        check.setTextColor(0xFFFFFFFF);
        check.setTextSize(13);
        check.setTypeface(null, Typeface.BOLD);
        check.setBackgroundResource(R.drawable.bg_circle_green);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(24), dp(24));
        clp.gravity = Gravity.TOP | Gravity.END;
        clp.topMargin = dp(8);
        clp.rightMargin = dp(8);
        check.setLayoutParams(clp);
        card.addView(check);

        card.setOnClickListener(v -> {
            if (selGenres.contains(genre)) selGenres.remove(genre);
            else selGenres.add(genre);
            refreshGenreCard(card, genre);
        });
        refreshGenreCard(card, genre);
        genreCards.put(genre, card);
        return card;
    }

    private void refreshGenreCard(View card, String genre) {
        boolean sel = selGenres.contains(genre);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(12));
        bg.setColor(OnlineTaste.genreColor(genre));
        if (sel) bg.setStroke(dp(2), 0xFFFFFFFF);
        card.setBackground(bg);
        FrameLayout f = (FrameLayout) card;
        f.getChildAt(f.getChildCount() - 1)
                .setVisibility(sel ? View.VISIBLE : View.GONE);
    }

    // ----- step 2: artists -----

    private void showStep2() {
        step = 2;
        stepLabel.setText("Step 2 of 2");
        back.setVisibility(View.VISIBLE);
        searchBox.setVisibility(View.VISIBLE);
        searchStatus.setVisibility(View.GONE);
        title.setText("Pick at least " + OnlineTaste.MIN_ARTISTS + " artists");
        cta.setText("Continue");
        content.removeAllViews();
        gridArtists.clear();
        gridArtists.addAll(OnlineTaste.artistsForGenres(new ArrayList<>(selGenres)));
        for (String a : selArtists) {
            if (!gridArtists.contains(a)) gridArtists.add(0, a);
        }
        for (String a : searchedPhotos.keySet()) {
            if (!gridArtists.contains(a)) gridArtists.add(a);
        }
        rebuildArtistGrid();
        refreshCounter();
    }

    /** Live artist search (debounced): results are ADDED to the grid. */
    private void runArtistSearch(String q) {
        final int seq = ++searchSeq;
        searchStatus.setText("Searching…");
        searchStatus.setVisibility(View.VISIBLE);
        OnlineTaste.searchArtists(this, q, hits -> {
            if (seq != searchSeq) return; // stale response
            int added = 0;
            for (OnlineTaste.ArtistHit h : hits) {
                if (h.photo == null || h.photo.isEmpty()) continue; // skip photo-less
                if (!gridArtists.contains(h.name)) {
                    gridArtists.add(h.name);
                    searchedPhotos.put(h.name, h.photo);
                    added++;
                }
            }
            if (added > 0) rebuildArtistGrid();
            searchStatus.setText(added > 0
                    ? "Added " + added + " artist" + (added == 1 ? "" : "s")
                    : "No new artists found");
        });
    }

    private void rebuildArtistGrid() {
        int y = scroll.getScrollY();
        content.removeAllViews();
        for (int i = 0; i < gridArtists.size(); i += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(18);
            row.setLayoutParams(rlp);
            int inRow = Math.min(3, gridArtists.size() - i);
            for (int j = 0; j < inRow; j++) {
                row.addView(artistCell(gridArtists.get(i + j)));
            }
            for (int j = inRow; j < 3; j++) {
                View spacer = new View(this);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                row.addView(spacer);
            }
            content.addView(row);
        }
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private View artistCell(String artist) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cell.setLayoutParams(lp);

        FrameLayout frame = new FrameLayout(this);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(dp(92), dp(92));
        frame.setLayoutParams(flp);

        TextView letter = new TextView(this);
        letter.setGravity(Gravity.CENTER);
        letter.setTextColor(0xFFFFFFFF);
        letter.setTextSize(30);
        letter.setTypeface(null, Typeface.BOLD);
        letter.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(letter);

        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(art);

        TextView check = new TextView(this);
        check.setText("✓");
        check.setGravity(Gravity.CENTER);
        check.setTextColor(0xFFFFFFFF);
        check.setTextSize(13);
        check.setTypeface(null, Typeface.BOLD);
        check.setBackgroundResource(R.drawable.bg_circle_green);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(26), dp(26));
        clp.gravity = Gravity.BOTTOM | Gravity.END;
        check.setLayoutParams(clp);
        frame.addView(check);

        cell.addView(frame);

        TextView name = new TextView(this);
        name.setGravity(Gravity.CENTER);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(13);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(8);
        name.setLayoutParams(nlp);
        cell.addView(name);

        cell.setTag(new View[]{frame, letter, art, name, check});
        cell.setOnClickListener(v -> {
            if (selArtists.contains(artist)) {
                selArtists.remove(artist);
            } else {
                selArtists.add(artist);
                suggestSimilar(artist);
            }
            refreshArtistCell(cell, artist);
            refreshCounter();
        });
        refreshArtistCell(cell, artist);
        return cell;
    }

    private void refreshArtistCell(View cellView, String artist) {
        View[] held = (View[]) cellView.getTag();
        FrameLayout frame = (FrameLayout) held[0];
        TextView letter = (TextView) held[1];
        ImageView art = (ImageView) held[2];
        TextView name = (TextView) held[3];
        TextView check = (TextView) held[4];
        name.setText(artist);
        boolean sel = selArtists.contains(artist);
        name.setTextColor(sel ? 0xFF1ABC54 : 0xFFFFFFFF);
        check.setVisibility(sel ? View.VISIBLE : View.GONE);
        if (sel) {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setStroke(dp(3), 0xFF1ABC54);
            frame.setBackground(ring);
            frame.setPadding(dp(3), dp(3), dp(3), dp(3));
        } else {
            frame.setBackground(null);
            frame.setPadding(0, 0, 0, 0);
        }
        String initial = artist.isEmpty() ? "?" : artist.substring(0, 1).toUpperCase();
        letter.setText(initial);
        GradientDrawable tile = new GradientDrawable();
        tile.setShape(GradientDrawable.OVAL);
        tile.setColor(OnlineTaste.tileColor(artist));
        letter.setBackground(tile);
        letter.setVisibility(View.VISIBLE);
        art.setImageBitmap(null);
        art.setTag(artist);
        bindCellPhoto(art, letter, artist);
    }

    /** Photo order: searched-artist CDN URL via /photo proxy, else bundled/network. */
    private void bindCellPhoto(ImageView art, TextView letter, String artist) {
        String url = searchedPhotos.get(artist);
        if (url != null && !url.isEmpty()) {
            OnlineTaste.fetchArtistImageByUrl(TasteActivity.this, url, bmp -> {
                if (bmp == null) return;
                if (!artist.equals(art.getTag())) return; // recycled cell
                art.setImageBitmap(OnlineTaste.circleCrop(bmp));
                letter.setVisibility(View.GONE);
            });
            return;
        }
        OnlineTaste.fetchArtistImage(TasteActivity.this, artist, bmp -> {
            if (bmp == null) return;
            if (!artist.equals(art.getTag())) return; // recycled cell
            art.setImageBitmap(OnlineTaste.circleCrop(bmp));
            letter.setVisibility(View.GONE);
        });
    }

    private void refreshCounter() {
        subtitle.setText(selArtists.size() + "/" + OnlineTaste.MIN_ARTISTS
                + " artists — the more you pick, the better your mixes.");
        boolean ok = selArtists.size() >= OnlineTaste.MIN_ARTISTS;
        cta.setEnabled(ok);
        cta.setAlpha(ok ? 1f : 0.4f);
    }

    /** Spotify-style: after picking an artist, suggest up to 3 same-genre ones. */
    private void suggestSimilar(String picked) {
        Set<String> exclude = new LinkedHashSet<>(gridArtists);
        exclude.addAll(selArtists);
        List<String> more = OnlineTaste.similarArtists(picked, exclude, 3);
        if (more.isEmpty()) return;
        gridArtists.addAll(more);
        rebuildArtistGrid();
        refreshCounter();
    }
}
