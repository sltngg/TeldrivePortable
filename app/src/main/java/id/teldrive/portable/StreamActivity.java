package id.teldrive.portable;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stream Mode = Drive Player terintegrasi. Tampilan mengikuti PWA:
 * header "Drive Player" + nama koleksi, chip Koleksi/Favorit/Nonton/Tamat,
 * cari judul, baris Kembali · N ITEM · urut · Refresh, grid poster 3 kolom
 * dengan bintang favorit dan badge tontonan (0/12), judul, tahun, genre.
 * File/episode dari rclone langsung (HTTP 8081); data judul/tontonan/
 * favorit dari Worker (sinkron /sync), export/import database tetap ada.
 */
public class StreamActivity extends Activity {
    // Tema Liquid Glass Gelap "Malam" persis PWA (core.js)
    private static final int BG = 0xFF0A0F1E;
    private static final int CARD = 0x66343E64;      // surface rgba(52,62,100,.40)
    private static final int CHIP = 0x66343E64;
    private static final int DIV = 0x33FFFFFF;       // div rgba(255,255,255,.15)+
    private static final int TXT = 0xFFF4F7FF;
    private static final int MUT = 0xFF9AA8C7;
    private static final int ACC = 0xFF64D2FF;
    private static final int ACC_DIM = 0x3364D2FF;

    private static final int REQ_IMPORT = 41;
    private static final int REQ_EXPORT = 42;

    static final class Ep {
        RcClient.Entry entry;
        int season = 1;
        Integer ep;
    }

    static final class Title {
        String path;        // folder judul di rclone (atau file tunggal)
        String folderName;
        String collection;  // folder koleksi di atasnya (Anime/Film/…)
        List<Ep> eps = new ArrayList<>();
        JSONObject meta;
    }

    private ConfigStore cfg;
    private RcClient rc;
    private StreamData data;
    private SharedPreferences prefs;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final List<Title> titles = new ArrayList<>();
    private String filter = "koleksi";
    private String query = "";
    private String sort = "az";
    private String collection = null; // null = semua koleksi
    private Title openTitle = null;

    private FrameLayout frame;
    private TextView subtitle;
    private LinearLayout chipsBox;
    private LinearLayout navRow;
    private GridLayout grid;
    private FrameLayout detailWrap;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cfg = new ConfigStore(this);
        rc = new RcClient(cfg);
        data = new StreamData(this, cfg);
        prefs = getSharedPreferences("stream", MODE_PRIVATE);
        sort = prefs.getString("sort", "az");
        buildSkeleton();
        scanAndSync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyPlayerMarks();
        if (!titles.isEmpty()) renderGrid();
        if (openTitle != null) renderDetail();
    }

    @Override
    protected void onDestroy() {
        exec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (detailWrap.getVisibility() == View.VISIBLE) {
            detailWrap.setVisibility(View.GONE);
            openTitle = null;
            renderGrid();
        } else if (collection != null) {
            collection = null;
            renderGrid();
        } else {
            super.onBackPressed();
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private GradientDrawable roundStroke(int color, int stroke, float r) {
        GradientDrawable g = round(color, r);
        g.setStroke(dp(1), stroke);
        return g;
    }

    private GradientDrawable selGrad(float r) {
        // .tab.active PWA: background accent-dim, border accent
        GradientDrawable g = round(ACC_DIM, r);
        g.setStroke(dp(1), ACC);
        return g;
    }

    /** Latar blob radial Liquid Glass: biru kiri-atas, ungu kanan, hijau bawah. */
    private android.graphics.drawable.Drawable glassBg() {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint paint = new android.graphics.Paint();

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                c.drawColor(BG);
                blob(c, b.width() * 0.12f, b.height() * 0.06f, b.width() * 0.75f, 0x660A84FF);
                blob(c, b.width() * 0.92f, b.height() * 0.24f, b.width() * 0.65f, 0x52BF5AF2);
                blob(c, b.width() * 0.28f, b.height() * 0.98f, b.width() * 0.80f, 0x3D30D158);
                blob(c, b.width() * 0.88f, b.height() * 0.88f, b.width() * 0.55f, 0x470A84FF);
            }

            private void blob(android.graphics.Canvas c, float x, float y, float r, int color) {
                paint.setShader(new android.graphics.RadialGradient(x, y, r,
                        color, 0x00000000, android.graphics.Shader.TileMode.CLAMP));
                c.drawCircle(x, y, r, paint);
                paint.setShader(null);
            }

            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() {
                return android.graphics.PixelFormat.OPAQUE;
            }
        };
    }

    private TextView text(LinearLayout parent, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        parent.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private void buildSkeleton() {
        frame = new FrameLayout(this);
        frame.setBackground(glassBg());

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        frame.addView(main, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(20), dp(18), dp(20), dp(14));
        main.addView(header);

        View sprocket = new View(this) {
            @Override
            protected void onDraw(android.graphics.Canvas c) {
                android.graphics.Paint paint = new android.graphics.Paint();
                paint.setColor(DIV);
                float step = dp(18);
                for (float x = dp(4); x < getWidth(); x += step) {
                    c.drawCircle(x, dp(3), dp(2), paint);
                }
            }
        };
        header.addView(sprocket, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(titleRow);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        titleRow.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        text(col, "Drive Player", 30, TXT, true);
        subtitle = text(col, "Koleksi", 14, MUT, false);
        iconBtn(titleRow, "🗄️", v -> databaseDialog());
        iconBtn(titleRow, "⚙️", v -> settingsDialog());

        chipsBox = new LinearLayout(this);
        chipsBox.setOrientation(LinearLayout.HORIZONTAL);
        chipsBox.setPadding(0, dp(14), 0, 0);
        header.addView(chipsBox);
        renderChips();

        EditText search = new EditText(this);
        search.setHint("🔍  Cari judul...");
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setTextColor(TXT);
        search.setHintTextColor(MUT);
        search.setBackground(roundStroke(CHIP, DIV, 12));
        search.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(12);
        header.addView(search, slp);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s.toString().trim().toLowerCase(Locale.US);
                renderGrid();
            }
            public void afterTextChanged(android.text.Editable s) {}
        });

        navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.setPadding(dp(20), dp(4), dp(20), dp(10));
        main.addView(navRow);

        ScrollView scroll = new ScrollView(this);
        grid = new GridLayout(this);
        grid.setColumnCount(3);
        grid.setPadding(dp(16), dp(6), dp(16), dp(40));
        scroll.addView(grid);
        main.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        detailWrap = new FrameLayout(this);
        detailWrap.setBackground(glassBg());
        detailWrap.setVisibility(View.GONE);
        frame.addView(detailWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(frame);
        InsetsUtil.apply(this, frame);
        InsetsUtil.statusBarIcons(this, false);
    }

    private Button iconBtn(LinearLayout parent, String glyph, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(glyph);
        b.setTextSize(22);
        b.setTextColor(MUT);
        b.setBackgroundColor(0x00000000);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(l);
        parent.addView(b, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return b;
    }

    private void renderChips() {
        chipsBox.removeAllViews();
        String[][] chips = {
                {"koleksi", "Koleksi"}, {"favorit", "★ Favorit"},
                {"nonton", "▶ Nonton"}, {"tamat", "✓ Tamat"}};
        for (String[] c : chips) {
            boolean on = filter.equals(c[0]);
            Button b = new Button(this);
            b.setText(c[1]);
            b.setAllCaps(false);
            b.setTextSize(13);
            b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            b.setTextColor(on ? ACC : MUT);
            b.setBackground(on ? selGrad(999) : roundStroke(CHIP, DIV, 999));
            b.setPadding(dp(12), dp(7), dp(12), dp(7));
            b.setOnClickListener(v -> {
                filter = c[0];
                renderChips();
                renderGrid();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            chipsBox.addView(b, lp);
        }
    }

    // ---------- scan rclone + sinkron worker ----------
    private void scanAndSync() {
        subtitle.setText("Mengambil daftar video…");
        exec.execute(() -> {
            String syncMsg = null;
            if (data.hasWorker()) {
                try {
                    syncMsg = data.syncNow();
                } catch (Exception e) {
                    syncMsg = "Sinkron gagal: " + e.getMessage();
                }
            }
            try {
                List<RcClient.Entry> all = rc.search("", 8000);
                List<Title> built = buildTitles(all);
                String msg = syncMsg;
                runOnUiThread(() -> {
                    titles.clear();
                    titles.addAll(built);
                    // satu koleksi saja -> langsung masuk koleksi itu
                    List<String> cols = collections();
                    if (collection == null && cols.size() == 1) collection = cols.get(0);
                    renderGrid();
                    ensurePosters();
                    if (msg != null) toast(msg);
                    else if (!data.hasWorker()) {
                        toast("Isi kunci akses Worker di ⚙️ supaya data judul/tontonan keambil");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> subtitle.setText(
                        "Gagal: " + e.getMessage() + " (rclone sudah jalan?)"));
            }
        });
    }

    private List<Title> buildTitles(List<RcClient.Entry> all) {
        // Kelompok: koleksi/judul/episode... atau judul/episode.
        // Folder judul = folder terdalam yang langsung berisi video,
        // kecuali folder season (naik ke induknya).
        Map<String, Title> map = new LinkedHashMap<>();
        for (RcClient.Entry e : all) {
            if (e.dir || !isVideo(e.name)) continue;
            String[] seg = e.path.split("/");
            String titlePath, folderName, coll;
            if (seg.length == 1) {
                titlePath = e.path;
                folderName = stripExt(e.name);
                coll = "";
            } else {
                int titleIdx = seg.length - 2;
                if (isSeasonFolder(seg[titleIdx]) && titleIdx > 0) titleIdx--;
                titlePath = join(seg, titleIdx + 1);
                folderName = seg[titleIdx];
                coll = titleIdx > 0 ? seg[0] : "";
                if (titleIdx > 1) coll = join(seg, titleIdx);
            }
            Title t = map.get(titlePath);
            if (t == null) {
                t = new Title();
                t.path = titlePath;
                t.folderName = folderName;
                t.collection = coll;
                map.put(titlePath, t);
            }
            Ep ep = new Ep();
            ep.entry = e;
            ep.season = seasonOf(e.path);
            ep.ep = episodeOf(e.name);
            t.eps.add(ep);
        }
        for (Title t : map.values()) {
            Collections.sort(t.eps, (a, b) -> naturalCompare(a.entry.path, b.entry.path));
            t.meta = data.metaFor(t.path, t.folderName);
        }
        return new ArrayList<>(map.values());
    }

    private static String join(String[] seg, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append('/');
            sb.append(seg[i]);
        }
        return sb.toString();
    }

    private List<String> collections() {
        List<String> out = new ArrayList<>();
        for (Title t : titles) {
            if (!t.collection.isEmpty() && !out.contains(t.collection)) out.add(t.collection);
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    private static boolean isSeasonFolder(String n) {
        return n.trim().toLowerCase(Locale.US)
                .matches("(season|musim|s)\\s*\\d+|specials?|extras?|ova|ovas|oad|movies?|bonus|subs?|sp");
    }

    private static boolean isVideo(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".mkv") || n.endsWith(".mp4") || n.endsWith(".m4v")
                || n.endsWith(".avi") || n.endsWith(".mov") || n.endsWith(".webm")
                || n.endsWith(".ts") || n.endsWith(".m2ts") || n.endsWith(".wmv")
                || n.endsWith(".flv") || n.endsWith(".mpg") || n.endsWith(".mpeg");
    }

    private static int seasonOf(String path) {
        Matcher m = Pattern.compile("(?i)\\b(?:season|musim|s)\\s*0*(\\d{1,2})\\b").matcher(path);
        int s = 1;
        while (m.find()) s = Integer.parseInt(m.group(1));
        Matcher se = Pattern.compile("(?i)S(\\d{1,2})E\\d{1,4}").matcher(path);
        if (se.find()) s = Integer.parseInt(se.group(1));
        return s;
    }

    private static Integer episodeOf(String name) {
        String base = stripExt(name);
        Matcher m = Pattern.compile("(?i)S\\d{1,2}E(\\d{1,4})").matcher(base);
        if (m.find()) return Integer.parseInt(m.group(1));
        m = Pattern.compile("(?i)\\b(?:EP?|episode)\\s*0*(\\d{1,4})\\b").matcher(base);
        if (m.find()) return Integer.parseInt(m.group(1));
        m = Pattern.compile("-\\s*0*(\\d{1,4})(?:v\\d)?\\s*(?:\\[.*)?$").matcher(base.trim());
        if (m.find()) return Integer.parseInt(m.group(1));
        m = Pattern.compile("\\[0*(\\d{1,4})\\]").matcher(base);
        if (m.find()) return Integer.parseInt(m.group(1));
        return null;
    }

    private static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int ia = i, jb = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                long na = Long.parseLong(a.substring(ia, i));
                long nb = Long.parseLong(b.substring(jb, j));
                if (na != nb) return Long.compare(na, nb);
            } else {
                int c = Character.compare(Character.toLowerCase(ca), Character.toLowerCase(cb));
                if (c != 0) return c;
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    // ---------- status tonton ----------
    private String tk(Title t) {
        return StreamData.titleKey(t.meta, cleanName(t.folderName));
    }

    private String epStatus(Title t, Ep ep) {
        if (ep.ep == null) {
            // film satu file: kunci movie
            return data.epStatus(tk(t), 0, 0);
        }
        return data.epStatus(tk(t), ep.season, ep.ep);
    }

    private int[] counts(Title t) {
        int watched = 0, partial = 0;
        for (Ep ep : t.eps) {
            String s = epStatus(t, ep);
            if ("finished".equals(s)) watched++;
            else if ("watching".equals(s)) partial++;
        }
        return new int[]{watched, partial, t.eps.size()};
    }

    private boolean isFinished(Title t) {
        int[] c = counts(t);
        return c[2] > 0 && c[0] >= c[2];
    }

    private boolean isWatching(Title t) {
        int[] c = counts(t);
        return c[0] < c[2] && (c[0] > 0 || c[1] > 0);
    }

    private String displayName(Title t) {
        return t.meta != null && t.meta.has("title")
                ? t.meta.optString("title") : cleanName(t.folderName);
    }

    static String cleanName(String s) {
        String out = s.replace('.', ' ').replace('_', ' ');
        out = out.replaceAll("(?i)\\b(1080p|720p|480p|2160p|4k|bluray|blu-ray|web[- ]?dl|webrip|hdrip|dvdrip|x264|x265|hevc|avc|aac|dts|remux|proper|repack)\\b.*$", "");
        out = out.replaceAll("[\\[\\(].*?[\\]\\)]", " ");
        out = out.replaceAll("\\s+", " ").trim();
        return out.isEmpty() ? s : out;
    }

    // ---------- grid ----------
    private void renderGrid() {
        grid.removeAllViews();
        navRow.removeAllViews();
        List<Title> show = new ArrayList<>();
        for (Title t : titles) {
            if (collection != null && !collection.equals(t.collection)) continue;
            if (!query.isEmpty()
                    && !displayName(t).toLowerCase(Locale.US).contains(query)
                    && !t.folderName.toLowerCase(Locale.US).contains(query)) continue;
            switch (filter) {
                case "favorit":
                    if (!data.isFavorite(t.path, t.folderName)) continue;
                    break;
                case "nonton":
                    if (!isWatching(t)) continue;
                    break;
                case "tamat":
                    if (!isFinished(t)) continue;
                    break;
            }
            show.add(t);
        }
        Collections.sort(show, (a, b) -> {
            if (sort.equals("tahun")) {
                return yearOf(b).compareTo(yearOf(a));
            }
            if (sort.equals("baru")) return latestMod(b).compareTo(latestMod(a));
            if (sort.equals("za")) return displayName(b).compareToIgnoreCase(displayName(a));
            return displayName(a).compareToIgnoreCase(displayName(b));
        });

        subtitle.setText(collection != null ? baseName(collection)
                : filter.equals("favorit") ? "Favorit"
                : filter.equals("nonton") ? "Sedang ditonton"
                : filter.equals("tamat") ? "Sudah tamat" : "Koleksi");

        TextView back = new TextView(this);
        back.setText("← Kembali");
        back.setTextSize(12);
        back.setTextColor(ACC);
        back.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        back.setVisibility(collection != null ? View.VISIBLE : View.INVISIBLE);
        back.setOnClickListener(v -> {
            collection = null;
            renderGrid();
        });
        navRow.addView(back, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView count = new TextView(this);
        count.setText(show.size() + " ITEM");
        count.setTextSize(12);
        count.setTextColor(MUT);
        count.setLetterSpacing(0.08f);
        navRow.addView(count);
        Button sortBtn = new Button(this);
        sortBtn.setText("⇅");
        sortBtn.setTextSize(15);
        sortBtn.setTextColor(MUT);
        sortBtn.setBackgroundColor(0x00000000);
        sortBtn.setPadding(dp(18), 0, dp(6), 0);
        sortBtn.setOnClickListener(v -> sortDialog());
        navRow.addView(sortBtn);
        TextView refresh = new TextView(this);
        refresh.setText("Refresh");
        refresh.setTextSize(12);
        refresh.setTextColor(ACC);
        refresh.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        refresh.setOnClickListener(v -> scanAndSync());
        navRow.addView(refresh);

        if (collection == null && filter.equals("koleksi") && query.isEmpty()
                && collections().size() > 1) {
            // daftar koleksi dulu (Anime/Film/…)
            for (String c : collections()) {
                grid.addView(collectionCard(c));
            }
            // judul tanpa koleksi tetap tampil di bawahnya
            for (Title t : show) {
                if (t.collection.isEmpty()) grid.addView(card(t));
            }
            return;
        }
        if (show.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Tidak ada video yang cocok.");
            empty.setTextColor(MUT);
            empty.setTextSize(16);
            empty.setPadding(dp(8), dp(24), dp(8), dp(24));
            grid.addView(empty);
            return;
        }
        for (Title t : show) grid.addView(card(t));
    }

    private int cellW() {
        return (getResources().getDisplayMetrics().widthPixels - dp(32)) / 3;
    }

    private View collectionCard(String coll) {
        int n = 0;
        Title first = null;
        for (Title t : titles) {
            if (coll.equals(t.collection)) {
                n++;
                if (first == null && t.meta != null) first = t;
            }
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(5), dp(5), dp(5), dp(14));
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = cellW();
        card.setLayoutParams(lp);
        FrameLayout poster = posterView(first, (int) ((cellW() - dp(10)) * 1.5f));
        card.addView(poster);
        TextView name = text(card, baseName(coll), 16, TXT, true);
        name.setPadding(0, dp(8), 0, 0);
        text(card, n + " judul", 13, MUT, false);
        card.setOnClickListener(v -> {
            collection = coll;
            renderGrid();
        });
        return card;
    }

    private String yearOf(Title t) {
        return t.meta == null ? "" : t.meta.optString("year");
    }

    private String genreLine(Title t) {
        if (t.meta == null) return "";
        JSONArray g = t.meta.optJSONArray("genres");
        if (g == null) {
            String s = t.meta.optString("genre");
            return s;
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < g.length() && out.size() < 3; i++) {
            String name = g.optString(i);
            if (!name.equalsIgnoreCase("Animation")) out.add(name);
        }
        return String.join(" · ", out);
    }

    private String latestMod(Title t) {
        String latest = "";
        for (Ep ep : t.eps) {
            if (ep.entry.modTime != null && ep.entry.modTime.compareTo(latest) > 0) {
                latest = ep.entry.modTime;
            }
        }
        return latest;
    }

    private FrameLayout posterView(Title t, int height) {
        FrameLayout poster = new FrameLayout(this);
        poster.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height));
        File pf = t == null ? null : posterFile(t);
        Bitmap bmp = pf != null && pf.exists() ? BitmapFactory.decodeFile(pf.getAbsolutePath()) : null;
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(round(CARD, 14));
            iv.setClipToOutline(true);
            poster.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            LinearLayout ph = new LinearLayout(this);
            ph.setOrientation(LinearLayout.VERTICAL);
            ph.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF0A84FF, 0xFFBF5AF2});
            g.setCornerRadius(dp(14));
            ph.setBackground(g);
            ph.setPadding(dp(8), dp(8), dp(8), dp(8));
            TextView ini = text(ph, t == null ? "🎬" : initials(displayName(t)), 30, TXT, true);
            ini.setGravity(Gravity.CENTER);
            if (t != null) {
                TextView nm = text(ph, displayName(t), 12, TXT, true);
                nm.setGravity(Gravity.CENTER);
                nm.setMaxLines(3);
            }
            poster.addView(ph, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return poster;
    }

    private View card(Title t) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(5), dp(5), dp(5), dp(14));
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = cellW();
        card.setLayoutParams(lp);

        FrameLayout poster = posterView(t, (int) ((cellW() - dp(10)) * 1.5f));
        boolean fav = data.isFavorite(t.path, t.folderName);
        TextView star = new TextView(this);
        star.setText(fav ? "★" : "☆");
        star.setTextSize(17);
        star.setTextColor(fav ? 0xFFF4B400 : TXT);
        star.setGravity(Gravity.CENTER);
        star.setBackground(round(0x73000000, 999));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(dp(34), dp(34),
                Gravity.TOP | Gravity.END);
        slp.setMargins(0, dp(4), dp(4), 0);
        poster.addView(star, slp);
        star.setOnClickListener(v -> {
            data.toggleFavorite(t.path, t.folderName);
            pushSoon();
            renderGrid();
        });
        int[] c = counts(t);
        TextView badge = new TextView(this);
        badge.setText(c[0] + "/" + c[2]);
        badge.setTextSize(10.5f);
        badge.setTextColor(TXT);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setBackground(round(c[0] >= c[2] && c[2] > 0 ? 0xEB2EA043 : 0x9E000000, 999));
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        blp.setMargins(dp(6), 0, 0, dp(6));
        poster.addView(badge, blp);
        card.addView(poster);

        TextView name = text(card, displayName(t), 13, TXT, true);
        name.setMaxLines(2);
        name.setPadding(dp(1), dp(6), dp(1), 0);
        if (!yearOf(t).isEmpty()) text(card, yearOf(t), 11.5f, MUT, false)
                .setPadding(dp(1), dp(2), dp(1), 0);
        String genre = genreLine(t);
        if (!genre.isEmpty()) {
            TextView gl = text(card, genre, 11.5f, MUT, false);
            gl.setPadding(dp(1), dp(2), dp(1), 0);
            gl.setMaxLines(1);
        }
        card.setOnClickListener(v -> {
            openTitle = t;
            renderDetail();
        });
        card.setOnLongClickListener(v -> {
            titleMenu(t);
            return true;
        });
        return card;
    }

    private static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String w : name.split("\\s+")) {
            if (!w.isEmpty() && sb.length() < 2) sb.append(Character.toUpperCase(w.charAt(0)));
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }

    private File posterFile(Title t) {
        File dir = new File(getCacheDir(), "posters");
        dir.mkdirs();
        String url = t.meta == null ? "" : t.meta.optString("poster");
        return new File(dir, Integer.toHexString((t.path + url).hashCode()) + ".jpg");
    }

    private void ensurePosters() {
        exec.execute(() -> {
            boolean any = false;
            for (Title t : new ArrayList<>(titles)) {
                if (t.meta == null) continue;
                String url = t.meta.optString("poster");
                if (url.isEmpty() || posterFile(t).exists()) continue;
                try {
                    downloadTo(url, posterFile(t));
                    any = true;
                } catch (Exception ignored) {
                }
            }
            if (any) runOnUiThread(this::renderGrid);
        });
    }

    private static void downloadTo(String url, File dst) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        try (InputStream in = c.getInputStream();
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    // ---------- detail judul ----------
    private void renderDetail() {
        Title t = openTitle;
        if (t == null) return;
        t.meta = data.metaFor(t.path, t.folderName);
        detailWrap.removeAllViews();
        detailWrap.setVisibility(View.VISIBLE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(36));
        scroll.addView(box);
        detailWrap.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(top);
        TextView back = new TextView(this);
        back.setText("← Kembali");
        back.setTextSize(12);
        back.setTextColor(ACC);
        back.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        back.setOnClickListener(v -> onBackPressed());
        top.addView(back, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean fav = data.isFavorite(t.path, t.folderName);
        TextView star = new TextView(this);
        star.setText(fav ? "★" : "☆");
        star.setTextSize(28);
        star.setTextColor(fav ? 0xFFFACC15 : TXT);
        star.setOnClickListener(v -> {
            data.toggleFavorite(t.path, t.folderName);
            pushSoon();
            renderDetail();
        });
        top.addView(star);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setPadding(0, dp(14), 0, 0);
        box.addView(hero);
        FrameLayout poster = posterView(t, dp(156));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(104), dp(156));
        plp.rightMargin = dp(16);
        hero.addView(poster, plp);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        hero.addView(info, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = text(info, displayName(t), 24, TXT, true);
        StringBuilder sb = new StringBuilder();
        if (!yearOf(t).isEmpty()) sb.append(yearOf(t)).append(" · ");
        int[] c = counts(t);
        sb.append(c[0]).append("/").append(c[2]).append(" episode");
        if (!genreLine(t).isEmpty()) sb.append("\n").append(genreLine(t));
        if (t.meta != null && t.meta.optDouble("rating", 0) > 0) {
            sb.append("\n★ ").append(t.meta.optDouble("rating"));
        }
        text(info, sb.toString(), 14, MUT, false).setPadding(0, dp(6), 0, 0);
        if (t.meta != null && !t.meta.optString("overview").isEmpty()) {
            TextView ov = text(info, t.meta.optString("overview"), 14, TXT, false);
            ov.setPadding(0, dp(10), 0, 0);
            ov.setMaxLines(10);
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(16), 0, 0);
        box.addView(actions);
        actionBtn(actions, "ℹ️ Info judul", v -> metaSearchDialog(t));
        actionBtn(actions, "✓ Tandai semua", v -> {
            for (Ep ep : t.eps) setStatus(t, ep, "finished");
            recordProgress(t);
            pushSoon();
            renderDetail();
        });
        actionBtn(actions, "↩️ Reset", v -> {
            for (Ep ep : t.eps) setStatus(t, ep, null);
            recordProgress(t);
            pushSoon();
            renderDetail();
        });

        text(box, "Episode", 19, TXT, true).setPadding(0, dp(20), 0, dp(2));
        int lastSeason = -1;
        for (Ep ep : t.eps) {
            if (ep.season != lastSeason && t.eps.size() > 1) {
                lastSeason = ep.season;
                text(box, "Season " + ep.season, 15, ACC, true)
                        .setPadding(0, dp(12), 0, dp(2));
            }
            box.addView(episodeRow(t, ep));
        }
    }

    private void actionBtn(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(ACC);
        b.setBackground(roundStroke(CHIP, DIV, 999));
        b.setPadding(dp(14), dp(9), dp(14), dp(9));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        parent.addView(b, lp);
    }

    private View episodeRow(Title t, Ep ep) {
        String status = epStatus(t, ep);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundStroke(CHIP, DIV, 16));
        row.setPadding(dp(14), dp(12), dp(10), dp(12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        row.setLayoutParams(rlp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String label = ep.ep != null ? "Episode " + ep.ep : stripExt(ep.entry.name);
        TextView nm = text(texts, label, 16,
                "finished".equals(status) ? MUT : TXT, true);
        nm.setMaxLines(1);
        String meta = stripExt(ep.entry.name) + " · " + CacheUtil.human(Math.max(0, ep.entry.size));
        if ("finished".equals(status)) meta = "✓ Sudah ditonton · " + meta;
        else if ("watching".equals(status)) meta = "▶ Sedang ditonton · " + meta;
        TextView mt = text(texts, meta, 12, MUT, false);
        mt.setMaxLines(1);

        Button play = new Button(this);
        play.setText("▶");
        play.setTextSize(18);
        play.setTextColor(TXT);
        play.setBackground(selGrad(999));
        play.setPadding(0, 0, 0, dp(2));
        play.setOnClickListener(v -> playMenu(t, ep));
        row.addView(play, new LinearLayout.LayoutParams(dp(48), dp(48)));
        row.setOnClickListener(v -> playMenu(t, ep));
        row.setOnLongClickListener(v -> {
            String next = "finished".equals(status) ? null : "finished";
            setStatus(t, ep, next);
            recordProgress(t);
            pushSoon();
            renderDetail();
            return true;
        });
        return row;
    }

    private void setStatus(Title t, Ep ep, String status) {
        if (ep.ep == null) data.setEpStatus(tk(t), 0, 0, status);
        else data.setEpStatus(tk(t), ep.season, ep.ep, status);
    }

    private void recordProgress(Title t) {
        int[] c = counts(t);
        data.recordProgress(t.path, t.folderName, c[2], c[0], c[1]);
    }

    private void playMenu(Title t, Ep ep) {
        String status = epStatus(t, ep);
        String[] items = {
                "▶️ Putar di app (internal)",
                "🎬 Putar di app lain (mpv/nPlayer)",
                "🔗 Salin URL stream",
                "finished".equals(status) ? "↩️ Tandai belum ditonton" : "✓ Tandai ditonton"};
        new AlertDialog.Builder(this)
                .setTitle(stripExt(ep.entry.name))
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (!"finished".equals(status)) {
                            setStatus(t, ep, "watching");
                            recordProgress(t);
                            pushSoon();
                        }
                        prefs.edit().putString("playing_path", ep.entry.path)
                                .putString("playing_title_path", t.path).apply();
                        Intent i = new Intent(this, PlayerActivity.class);
                        i.putExtra(PlayerActivity.EXTRA_URL, httpUrl(ep.entry));
                        i.putExtra(PlayerActivity.EXTRA_PATH, ep.entry.path);
                        i.putExtra(PlayerActivity.EXTRA_TITLE, stripExt(ep.entry.name));
                        startActivity(i);
                    } else if (which == 1) {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(Uri.parse(httpUrl(ep.entry)), "video/*");
                        try {
                            startActivity(Intent.createChooser(i, "Putar dengan"));
                            if (!"finished".equals(status)) {
                                setStatus(t, ep, "watching");
                                recordProgress(t);
                                pushSoon();
                            }
                        } catch (RuntimeException ex) {
                            toast("Tidak ada app pemutar; URL disalin");
                            copyUrl(ep.entry);
                        }
                    } else if (which == 2) {
                        copyUrl(ep.entry);
                    } else {
                        setStatus(t, ep, "finished".equals(status) ? null : "finished");
                        recordProgress(t);
                        pushSoon();
                        renderDetail();
                    }
                })
                .show();
    }

    /** PlayerActivity menandai selesai di prefs; terjemahkan ke blok episode. */
    private void applyPlayerMarks() {
        java.util.Set<String> watched = prefs.getStringSet("watched", null);
        if (watched == null || watched.isEmpty()) return;
        for (Title t : titles) {
            boolean changed = false;
            for (Ep ep : t.eps) {
                if (watched.contains(ep.entry.path)
                        && !"finished".equals(epStatus(t, ep))) {
                    setStatus(t, ep, "finished");
                    changed = true;
                }
            }
            if (changed) recordProgress(t);
        }
        prefs.edit().remove("watched").apply();
        pushSoon();
    }

    private void copyUrl(RcClient.Entry e) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("stream", httpUrl(e)));
        toast("URL stream disalin");
    }

    private String httpUrl(RcClient.Entry e) {
        StringBuilder sb = new StringBuilder(cfg.rcloneHttpUrl());
        for (String seg : e.path.split("/")) {
            if (seg.isEmpty()) continue;
            sb.append('/');
            try {
                sb.append(URLEncoder.encode(seg, StandardCharsets.UTF_8.name())
                        .replace("+", "%20"));
            } catch (Exception ex) {
                sb.append(seg);
            }
        }
        return sb.toString();
    }

    private void titleMenu(Title t) {
        boolean fav = data.isFavorite(t.path, t.folderName);
        String[] items = {
                fav ? "★ Lepas favorit" : "☆ Jadikan favorit",
                "ℹ️ Info judul (TMDB / isi sendiri)",
                "✓ Tandai semua ditonton",
                "↩️ Reset tontonan"};
        new AlertDialog.Builder(this)
                .setTitle(displayName(t))
                .setItems(items, (d, which) -> {
                    if (which == 0) data.toggleFavorite(t.path, t.folderName);
                    else if (which == 1) { metaSearchDialog(t); return; }
                    else if (which == 2) {
                        for (Ep ep : t.eps) setStatus(t, ep, "finished");
                        recordProgress(t);
                    } else {
                        for (Ep ep : t.eps) setStatus(t, ep, null);
                        recordProgress(t);
                    }
                    pushSoon();
                    renderGrid();
                })
                .show();
    }

    // ---------- info judul / TMDB ----------
    private void metaSearchDialog(Title t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        EditText q = new EditText(this);
        q.setHint("Cari judul…");
        q.setSingleLine(true);
        q.setText(displayName(t));
        box.addView(q);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        ScrollView rs = new ScrollView(this);
        rs.addView(results);
        box.addView(rs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(320)));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Info judul")
                .setView(box)
                .setPositiveButton("Cari", null)
                .setNeutralButton("Isi sendiri", (d, w) -> manualMetaDialog(t))
                .setNegativeButton("Tutup", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    results.removeAllViews();
                    text(results, "Mencari…", 14, MUT, false);
                    String term = q.getText().toString().trim();
                    exec.execute(() -> {
                        try {
                            List<JSONObject> hits = searchTmdb(term);
                            runOnUiThread(() -> {
                                results.removeAllViews();
                                if (hits.isEmpty()) {
                                    text(results, "Tidak ada hasil. Coba judul lain atau isi sendiri.",
                                            14, MUT, false);
                                }
                                for (JSONObject hit : hits) {
                                    TextView row = text(results,
                                            hit.optString("title") + "  (" + hit.optString("year")
                                                    + " · " + hit.optString("type") + ")",
                                            15, TXT, true);
                                    row.setPadding(0, dp(10), 0, 0);
                                    TextView ov = text(results,
                                            shorten(hit.optString("overview"), 140), 13, MUT, false);
                                    ov.setMaxLines(2);
                                    View.OnClickListener pick = vv -> {
                                        data.setMeta(t.path, t.folderName, hit);
                                        t.meta = data.metaFor(t.path, t.folderName);
                                        pushSoon();
                                        ensurePosters();
                                        dialog.dismiss();
                                        toast("Info judul disimpan");
                                        renderGrid();
                                        if (openTitle == t) renderDetail();
                                    };
                                    row.setOnClickListener(pick);
                                    ov.setOnClickListener(pick);
                                }
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> {
                                results.removeAllViews();
                                text(results, e.getMessage(), 14, MUT, false);
                            });
                        }
                    });
                }));
        dialog.show();
    }

    private void manualMetaDialog(Title t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        EditText title = field(box, "Judul", displayName(t));
        EditText year = field(box, "Tahun (opsional)", yearOf(t));
        EditText genre = field(box, "Genre, pisahkan koma (opsional)", genreLine(t).replace(" · ", ", "));
        EditText poster = field(box, "URL poster https:// (opsional)",
                t.meta == null ? "" : t.meta.optString("poster"));
        new AlertDialog.Builder(this)
                .setTitle("Isi sendiri")
                .setView(box)
                .setPositiveButton("Simpan", (d, w) -> {
                    try {
                        JSONObject m = new JSONObject();
                        m.put("title", title.getText().toString().trim());
                        m.put("year", year.getText().toString().trim());
                        JSONArray g = new JSONArray();
                        for (String s : genre.getText().toString().split(",")) {
                            if (!s.trim().isEmpty()) g.put(s.trim());
                        }
                        m.put("genres", g);
                        m.put("poster", poster.getText().toString().trim());
                        if (t.meta != null) {
                            m.put("overview", t.meta.optString("overview"));
                            m.put("rating", t.meta.optDouble("rating", 0));
                        }
                        data.setMeta(t.path, t.folderName, m);
                        t.meta = data.metaFor(t.path, t.folderName);
                        pushSoon();
                        ensurePosters();
                        toast("Info judul disimpan");
                        renderGrid();
                        if (openTitle == t) renderDetail();
                    } catch (Exception e) {
                        toast("Gagal: " + e.getMessage());
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private EditText field(LinearLayout box, String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setText(value);
        box.addView(e);
        return e;
    }

    private List<JSONObject> searchTmdb(String term) throws Exception {
        String json;
        if (data.hasWorker()) {
            // lewat Worker /meta-search seperti PWA (TMDB key di Worker)
            String url = cfg.getWorkerUrl() + "/meta-search?src=tmdb&q="
                    + URLEncoder.encode(term, "UTF-8") + "&lang=id-ID&key="
                    + URLEncoder.encode(cfg.getStreamKey(), "UTF-8")
                    + (cfg.getTmdbKey().isEmpty() ? ""
                            : "&tk=" + URLEncoder.encode(cfg.getTmdbKey(), "UTF-8"));
            json = StreamData.httpGet(url);
        } else if (!cfg.getTmdbKey().isEmpty()) {
            String url = "https://api.themoviedb.org/3/search/multi?query="
                    + URLEncoder.encode(term, "UTF-8")
                    + "&include_adult=false&language=id-ID&api_key=" + cfg.getTmdbKey();
            json = StreamData.httpGet(url);
        } else {
            throw new Exception("Isi kunci akses Worker atau API key TMDB di ⚙️ dulu.");
        }
        JSONObject res = new JSONObject(json);
        JSONArray results = res.optJSONArray("results");
        List<JSONObject> out = new ArrayList<>();
        if (results == null) return out;
        for (int i = 0; i < results.length() && out.size() < 8; i++) {
            JSONObject x = results.getJSONObject(i);
            String type = x.optString("media_type");
            if (!type.equals("tv") && !type.equals("movie")) continue;
            JSONObject m = new JSONObject();
            m.put("src", "TMDB");
            m.put("type", type.equals("tv") ? "Series" : "Film");
            m.put("tid", x.optLong("id"));
            m.put("mt", type);
            m.put("title", x.optString("title", x.optString("name")));
            m.put("orig", x.optString("original_title", x.optString("original_name")));
            String date = x.optString("release_date", x.optString("first_air_date"));
            m.put("year", date.length() >= 4 ? date.substring(0, 4) : "");
            m.put("rating", Math.round(x.optDouble("vote_average", 0) * 10) / 10.0);
            m.put("overview", shorten(x.optString("overview"), 500));
            m.put("genres", genreNames(x.optJSONArray("genre_ids")));
            String poster = x.optString("poster_path");
            m.put("poster", poster.isEmpty() ? "" : "https://image.tmdb.org/t/p/w500" + poster);
            out.add(m);
        }
        return out;
    }

    private static JSONArray genreNames(JSONArray ids) {
        Map<Integer, String> map = new LinkedHashMap<>();
        map.put(28, "Action"); map.put(12, "Adventure"); map.put(16, "Animation");
        map.put(35, "Comedy"); map.put(80, "Crime"); map.put(99, "Documentary");
        map.put(18, "Drama"); map.put(10751, "Family"); map.put(14, "Fantasy");
        map.put(36, "History"); map.put(27, "Horror"); map.put(10402, "Music");
        map.put(9648, "Mystery"); map.put(10749, "Romance"); map.put(878, "Sci-Fi");
        map.put(53, "Thriller"); map.put(10752, "War"); map.put(37, "Western");
        map.put(10759, "Action & Adventure"); map.put(10762, "Kids");
        map.put(10765, "Sci-Fi & Fantasy"); map.put(10768, "War & Politics");
        JSONArray out = new JSONArray();
        if (ids != null) {
            for (int i = 0; i < ids.length(); i++) {
                String g = map.get(ids.optInt(i));
                if (g != null) out.put(g);
            }
        }
        return out;
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    // ---------- database & pengaturan ----------
    private void databaseDialog() {
        JSONObject meta = data.meta();
        int titleCount = 0;
        java.util.Iterator<String> it = meta.keys();
        while (it.hasNext()) {
            JSONObject e = meta.optJSONObject(it.next());
            if (e != null && e.has("title")) titleCount++;
        }
        String[] items = {
                "🔄 Sinkron dari Worker sekarang",
                "⬇️ Export database (file .json)",
                "⬆️ Import database dari file…",
                "☁️ Kirim semua data lokal ke Worker"};
        new AlertDialog.Builder(this)
                .setTitle("Database judul (" + titleCount + " judul)")
                .setItems(items, (d, which) -> {
                    if (which == 0) syncManual();
                    else if (which == 1) exportDb();
                    else if (which == 2) importDb();
                    else {
                        int n = data.pushAllLocal();
                        toast(n + " baris diantrekan");
                        pushSoon();
                    }
                })
                .show();
    }

    private void syncManual() {
        toast("Sinkron…");
        exec.execute(() -> {
            try {
                String msg = data.syncNow();
                runOnUiThread(() -> {
                    for (Title t : titles) t.meta = data.metaFor(t.path, t.folderName);
                    toast(msg);
                    renderGrid();
                    ensurePosters();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Sinkron gagal: " + e.getMessage()));
            }
        });
    }

    private final java.util.concurrent.atomic.AtomicBoolean pushQueued =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private void pushSoon() {
        if (!data.hasWorker()) return;
        if (!pushQueued.compareAndSet(false, true)) return;
        exec.execute(() -> {
            try {
                Thread.sleep(600);
                data.syncNow();
            } catch (Exception ignored) {
            } finally {
                pushQueued.set(false);
            }
        });
    }

    private void exportDb() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new java.util.Date());
        i.putExtra(Intent.EXTRA_TITLE, "drive-player-db-" + date + ".json");
        try {
            startActivityForResult(i, REQ_EXPORT);
        } catch (RuntimeException e) {
            toast("Tidak ada app file untuk menyimpan");
        }
    }

    private void importDb() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (RuntimeException e) {
            toast("Tidak ada app file untuk membuka");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (resultCode != RESULT_OK || result == null || result.getData() == null) return;
        Uri uri = result.getData();
        if (requestCode == REQ_EXPORT) {
            exec.execute(() -> {
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    os.write(data.exportJson().getBytes(StandardCharsets.UTF_8));
                    runOnUiThread(() -> toast("Database diekspor"));
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Export gagal: " + e.getMessage()));
                }
            });
        } else if (requestCode == REQ_IMPORT) {
            exec.execute(() -> {
                try {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(
                            getContentResolver().openInputStream(uri), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line);
                    }
                    String msg = data.importJson(sb.toString());
                    if (data.hasWorker()) {
                        try {
                            data.syncNow();
                        } catch (Exception ignored) {
                        }
                    }
                    runOnUiThread(() -> {
                        for (Title t : titles) t.meta = data.metaFor(t.path, t.folderName);
                        toast(msg);
                        renderGrid();
                        ensurePosters();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Import gagal: " + e.getMessage()));
                }
            });
        }
    }

    private void sortDialog() {
        String[] labels = {"Judul A–Z", "Judul Z–A", "Tahun terbaru", "Baru ditambahkan"};
        String[] modes = {"az", "za", "tahun", "baru"};
        int cur = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i].equals(sort)) cur = i;
        new AlertDialog.Builder(this)
                .setTitle("Urutkan")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    sort = modes[which];
                    prefs.edit().putString("sort", sort).apply();
                    d.dismiss();
                    renderGrid();
                })
                .show();
    }

    private void settingsDialog() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        scroll.addView(box);
        TextView info = new TextView(this);
        info.setText("Data judul, tontonan, dan favorit diambil dari Worker Drive Player "
                + "(sama dengan PWA). File/episode tetap dari rclone langsung. "
                + "Kunci akses = STREAM_KEY Worker-mu.");
        info.setTextSize(13);
        box.addView(info);
        EditText worker = field(box, "Alamat Worker", cfg.getWorkerUrl());
        EditText key = field(box, "Kunci akses (STREAM_KEY)", cfg.getStreamKey());
        EditText tmdb = field(box, "API key TMDB (opsional)", cfg.getTmdbKey());
        Button syncBtn = new Button(this);
        syncBtn.setText("🔄 Sinkron sekarang");
        syncBtn.setAllCaps(false);
        box.addView(syncBtn);
        Button exportBtn = new Button(this);
        exportBtn.setText("Export database (file .json)");
        exportBtn.setAllCaps(false);
        box.addView(exportBtn);
        Button importBtn = new Button(this);
        importBtn.setText("Import database dari file…");
        importBtn.setAllCaps(false);
        box.addView(importBtn);
        TextView hint = new TextView(this);
        hint.setText("Export/import berisi judul, struktur folder database, tontonan, "
                + "progres, dan favorit. Import menggabung dengan data di device "
                + "(yang sudah ada tidak ditimpa) lalu mengirimnya ke Worker.");
        hint.setTextSize(12);
        box.addView(hint);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Pengaturan stream")
                .setView(scroll)
                .setPositiveButton("Simpan", (d, w) -> {
                    cfg.setWorkerUrl(worker.getText().toString().trim().replaceAll("/+$", ""));
                    cfg.setStreamKey(key.getText().toString().trim());
                    cfg.setTmdbKey(tmdb.getText().toString().trim());
                    toast("Pengaturan disimpan");
                    scanAndSync();
                })
                .setNegativeButton("Batal", null)
                .create();
        syncBtn.setOnClickListener(v -> {
            cfg.setWorkerUrl(worker.getText().toString().trim().replaceAll("/+$", ""));
            cfg.setStreamKey(key.getText().toString().trim());
            cfg.setTmdbKey(tmdb.getText().toString().trim());
            dialog.dismiss();
            syncManual();
        });
        exportBtn.setOnClickListener(v -> {
            dialog.dismiss();
            exportDb();
        });
        importBtn.setOnClickListener(v -> {
            dialog.dismiss();
            importDb();
        });
        dialog.show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private static String baseName(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    private static String stripExt(String name) {
        int i = name.lastIndexOf('.');
        return i > 0 ? name.substring(0, i) : name;
    }
}
