package id.teldrive.portable;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Explorer gaya Drive Explorer/Root Explorer di atas RC API rclone:
 * multi-tab (+kunci tab), split panel, cari di seluruh remote, urutkan,
 * multi-select, pindah/salin (clipboard & antar panel), rename + rename
 * batch (samping episode / cari-ganti / awalan-akhiran, preview, urungkan),
 * hapus, folder baru, upload, unduh, bagikan URL, info, tema
 * Neon/Sunset/Matrix/Terang. Putar video lewat HTTP 8081.
 * Operasi ubah file diblokir saat mode read-only app aktif.
 */
public class ExplorerActivity extends Activity {
    // ---------- tema ----------
    private static final class Theme {
        final String name;
        final int bg, bar, solid, txt, mut, acc, acc2, accT, line, card, sel, danger;
        final boolean mono;

        Theme(String name, int bg, int bar, int solid, int txt, int mut, int acc, int acc2,
              int accT, int line, int card, int sel, int danger, boolean mono) {
            this.name = name; this.bg = bg; this.bar = bar; this.solid = solid;
            this.txt = txt; this.mut = mut; this.acc = acc; this.acc2 = acc2; this.accT = accT;
            this.line = line; this.card = card; this.sel = sel; this.danger = danger; this.mono = mono;
        }
    }

    private static final Theme[] THEMES = {
            new Theme("Neon", 0xFF080B12, 0xFF0E121E, 0xFF0F1422, 0xFFE8EEFF, 0xFF7F8BAB,
                    0xFF22D3EE, 0xFF8B5CF6, 0xFF031219, 0xFF1C2333, 0xFF141A29, 0xFF12303D, 0xFFFF5D7A, false),
            new Theme("Sunset", 0xFF110A10, 0xFF1A0E18, 0xFF1D1220, 0xFFFFF0F0, 0xFFB08A9A,
                    0xFFFF8A4C, 0xFFFF3D81, 0xFF1A0905, 0xFF2C1C28, 0xFF241623, 0xFF3A2130, 0xFFFF5D7A, false),
            new Theme("Matrix", 0xFF030805, 0xFF06100A, 0xFF07120B, 0xFFD4FFE4, 0xFF5F9A76,
                    0xFF39FF88, 0xFF00C2A8, 0xFF02130A, 0xFF12301E, 0xFF0B1D12, 0xFF0E2E1B, 0xFFFF6B6B, true),
            new Theme("Terang", 0xFFF2F4FB, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF141827, 0xFF667090,
                    0xFF4F46E5, 0xFF06B6D4, 0xFFFFFFFF, 0xFFE2E6F2, 0xFFECEFF7, 0xFFDFE3FA, 0xFFD92D20, false),
    };

    private static final class Tab {
        String path = "";
        String lock; // null = tidak terkunci
        List<RcClient.Entry> entries = new ArrayList<>();
        String status = "";
        boolean searching = false;
        int scrollY = 0;

        Tab(String path) {
            this.path = path;
        }
    }

    private static final class PaneView {
        LinearLayout root;
        LinearLayout crumbs;
        LinearLayout list;
        ScrollView scroll;
        TextView status;
    }

    private ConfigStore cfg;
    private RcClient rc;
    private SharedPreferences prefs;
    private Theme th;
    private final List<Tab> tabs = new ArrayList<>();
    private final int[] paneTab = {0, 0};
    private boolean split = false;
    private int activePane = 0;
    private final Set<String> selected = new LinkedHashSet<>();
    private List<RcClient.Entry> clipboard = new ArrayList<>();
    private boolean clipboardCut = false;
    private String sortMode = "name"; // name|nameDesc|size|date
    private boolean namesOne = false;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private volatile int loadSeq = 0;

    private FrameLayout frame;
    private LinearLayout headerBox;
    private LinearLayout tabsBox;
    private LinearLayout panesBox;
    private LinearLayout dockBox;
    private FrameLayout drawerWrap;
    private Button fab;
    private final PaneView[] paneViews = new PaneView[2];
    private boolean searchOpen = false;
    private EditText searchInput;

    private static final int REQ_UPLOAD = 41;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cfg = new ConfigStore(this);
        rc = new RcClient(cfg);
        prefs = getSharedPreferences("explorer", MODE_PRIVATE);
        th = THEMES[Math.min(prefs.getInt("theme", 0), THEMES.length - 1)];
        sortMode = prefs.getString("sort", "name");
        namesOne = prefs.getBoolean("namesOne", false);

        Set<String> locks = prefs.getStringSet("locks", null);
        if (locks != null && !locks.isEmpty()) {
            List<String> sorted = new ArrayList<>(locks);
            Collections.sort(sorted);
            for (String p : sorted) {
                Tab t = new Tab(p);
                t.lock = p;
                tabs.add(t);
            }
        } else {
            tabs.add(new Tab(""));
        }
        buildSkeleton();
        for (Tab t : tabs) loadTab(t);
        renderAll();
    }

    @Override
    protected void onDestroy() {
        exec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (drawerWrap.getVisibility() == View.VISIBLE) {
            drawerWrap.setVisibility(View.GONE);
        } else if (!selected.isEmpty()) {
            selected.clear();
            renderAll();
        } else if (searchOpen) {
            searchOpen = false;
            renderHeader();
        } else {
            Tab t = activeTab();
            if (t.searching) {
                t.searching = false;
                loadTab(t);
            } else if (!t.path.isEmpty()) {
                goUp(activePane);
            } else {
                super.onBackPressed();
            }
        }
    }

    // ---------- helper UI ----------
    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable grad(float radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{th.acc, th.acc2});
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(LinearLayout parent, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(th.mono ? Typeface.MONOSPACE : Typeface.DEFAULT, Typeface.BOLD);
        else if (th.mono) t.setTypeface(Typeface.MONOSPACE);
        parent.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private Button iconBtn(LinearLayout parent, String glyph, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(glyph);
        b.setTextSize(19);
        b.setTextColor(th.txt);
        b.setBackgroundColor(0x00000000);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(l);
        parent.addView(b, new LinearLayout.LayoutParams(dp(44), dp(44)));
        return b;
    }

    private Tab activeTab() {
        return tabs.get(paneTab[activePane]);
    }

    private Tab tabOf(int pane) {
        return tabs.get(paneTab[pane]);
    }

    // ---------- skeleton ----------
    private void buildSkeleton() {
        frame = new FrameLayout(this);
        frame.setBackgroundColor(th.bg);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        frame.addView(main, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        headerBox.setBackgroundColor(th.bar);
        main.addView(headerBox);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setBackgroundColor(th.bar);
        tabsBox = new LinearLayout(this);
        tabsBox.setOrientation(LinearLayout.HORIZONTAL);
        tabsBox.setPadding(dp(10), dp(2), dp(10), dp(9));
        tabScroll.addView(tabsBox);
        main.addView(tabScroll);

        panesBox = new LinearLayout(this);
        panesBox.setOrientation(LinearLayout.VERTICAL);
        main.addView(panesBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        for (int i = 0; i < 2; i++) {
            paneViews[i] = buildPane(i);
            panesBox.addView(paneViews[i].root, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        dockBox = new LinearLayout(this);
        dockBox.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        dockLp.setMargins(dp(8), 0, dp(8), dp(8));
        frame.addView(dockBox, dockLp);

        fab = new Button(this);
        fab.setText("＋");
        fab.setTextSize(28);
        fab.setTextColor(th.accT);
        fab.setBackground(grad(20));
        fab.setPadding(0, 0, 0, dp(4));
        fab.setOnClickListener(v -> fabMenu());
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(60), dp(60),
                Gravity.BOTTOM | Gravity.END);
        fabLp.setMargins(0, 0, dp(18), dp(22));
        frame.addView(fab, fabLp);

        drawerWrap = buildDrawer();
        drawerWrap.setVisibility(View.GONE);
        frame.addView(drawerWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(frame);
        InsetsUtil.apply(this, frame);
        InsetsUtil.statusBarIcons(this, th.name.equals("Terang"));
    }

    private PaneView buildPane(final int pane) {
        PaneView pv = new PaneView();
        pv.root = new LinearLayout(this);
        pv.root.setOrientation(LinearLayout.VERTICAL);
        pv.root.setOnClickListener(v -> {
            if (activePane != pane) {
                activePane = pane;
                selected.clear();
                renderAll();
            }
        });

        HorizontalScrollView crumbScroll = new HorizontalScrollView(this);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        pv.crumbs = new LinearLayout(this);
        pv.crumbs.setOrientation(LinearLayout.HORIZONTAL);
        pv.crumbs.setPadding(dp(10), dp(8), dp(10), dp(4));
        crumbScroll.addView(pv.crumbs);
        pv.root.addView(crumbScroll);

        pv.scroll = new ScrollView(this);
        pv.list = new LinearLayout(this);
        pv.list.setOrientation(LinearLayout.VERTICAL);
        pv.list.setPadding(dp(6), 0, dp(6), dp(120));
        pv.scroll.addView(pv.list);
        pv.root.addView(pv.scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        pv.status = new TextView(this);
        pv.status.setTextSize(12);
        pv.status.setTextColor(th.mut);
        pv.status.setGravity(Gravity.CENTER);
        pv.status.setPadding(dp(12), dp(4), dp(12), dp(6));
        pv.root.addView(pv.status);
        return pv;
    }

    private FrameLayout buildDrawer() {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackgroundColor(0x8C000000);
        wrap.setOnClickListener(v -> wrap.setVisibility(View.GONE));

        ScrollView drawerScroll = new ScrollView(this);
        drawerScroll.setBackgroundColor(th.solid);
        drawerScroll.setOnClickListener(v -> { });
        LinearLayout drawer = new LinearLayout(this);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setPadding(dp(8), dp(18), dp(8), dp(14));
        drawerScroll.addView(drawer);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(300),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
        wrap.addView(drawerScroll, dlp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(10), 0, dp(10), dp(16));
        TextView logo = text(head, "📁", 32, th.txt, false);
        logo.setPadding(0, 0, dp(12), 0);
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        head.addView(ht);
        text(ht, "Explorer", 19, th.txt, true);
        text(ht, "Teldrive Portable", 12, th.mut, false);
        drawer.addView(head);

        drawerItem(drawer, "🏠  Root", () -> {
            Tab t = activeTab();
            t.searching = false;
            t.path = "";
            loadTab(t);
        });
        drawerItem(drawer, "➕  Tab baru", () -> addTab(activeTab().path));
        drawerItem(drawer, "◫  Split panel", this::toggleSplit);
        drawerItem(drawer, "🎨  Tema: " + th.name, this::themeDialog);
        drawerItem(drawer, "🔤  Nama file: " + (namesOne ? "satu baris" : "lengkap"), () -> {
            namesOne = !namesOne;
            prefs.edit().putBoolean("namesOne", namesOne).apply();
            rebuild();
        });
        drawerItem(drawer, "🎬  Stream Mode", () ->
                startActivity(new Intent(this, StreamActivity.class)));
        drawerItem(drawer, "🧹  Hapus semua cache", this::confirmClearCache);
        View sep = new View(this);
        sep.setBackgroundColor(th.line);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        slp.setMargins(dp(10), dp(10), dp(10), dp(10));
        drawer.addView(sep, slp);
        drawerItem(drawer, "🚪  Tutup Explorer", this::finish);
        return wrap;
    }

    private void drawerItem(LinearLayout parent, String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(th.txt);
        b.setBackgroundColor(0x00000000);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setOnClickListener(v -> {
            drawerWrap.setVisibility(View.GONE);
            action.run();
        });
        parent.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void rebuild() {
        // Bangun ulang UI (tema/nama berubah) tanpa memuat ulang data.
        List<Tab> keep = new ArrayList<>(tabs);
        buildSkeleton();
        tabs.clear();
        tabs.addAll(keep);
        renderAll();
    }

    // ---------- render ----------
    private void renderAll() {
        renderHeader();
        renderTabs();
        paneViews[1].root.setVisibility(split ? View.VISIBLE : View.GONE);
        renderPane(0);
        if (split) renderPane(1);
        renderDock();
    }

    private void renderHeader() {
        headerBox.removeAllViews();
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(6), dp(4), 0);
        headerBox.addView(bar);

        if (!selected.isEmpty()) {
            iconBtn(bar, "✕", v -> {
                selected.clear();
                renderAll();
            });
            TextView title = text(bar, selected.size() + " dipilih", 18, th.txt, true);
            title.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button all = new Button(this);
            all.setText("Semua");
            all.setAllCaps(false);
            all.setTextColor(th.acc);
            all.setBackgroundColor(0x00000000);
            all.setOnClickListener(v -> {
                for (RcClient.Entry e : activeTab().entries) selected.add(e.path);
                renderAll();
            });
            bar.addView(all);
            iconBtn(bar, "⋮", v -> selectionMenu());
        } else {
            iconBtn(bar, "☰", v -> {
                drawerWrap = buildDrawer();
                drawerWrap.setVisibility(View.VISIBLE);
                frame.removeViewAt(frame.getChildCount() - 1);
                frame.addView(drawerWrap, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            });
            Tab t = activeTab();
            String title = t.searching ? "Hasil cari"
                    : t.path.isEmpty() ? "Root" : baseName(t.path);
            TextView tv = text(bar, title, 19, th.txt, true);
            tv.setSingleLine(true);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            iconBtn(bar, "🔍", v -> {
                searchOpen = !searchOpen;
                renderHeader();
                if (searchOpen && searchInput != null) searchInput.requestFocus();
            });
            Button splitBtn = iconBtn(bar, "◫", v -> toggleSplit());
            if (split) {
                splitBtn.setBackground(grad(14));
                splitBtn.setTextColor(th.accT);
            }
            iconBtn(bar, "⇅", v -> sortDialog());
        }

        if (searchOpen) {
            LinearLayout sb = new LinearLayout(this);
            sb.setOrientation(LinearLayout.HORIZONTAL);
            sb.setGravity(Gravity.CENTER_VERTICAL);
            sb.setPadding(dp(10), dp(4), dp(10), dp(8));
            searchInput = new EditText(this);
            searchInput.setHint("Cari di seluruh remote…");
            searchInput.setSingleLine(true);
            searchInput.setTextColor(th.txt);
            searchInput.setHintTextColor(th.mut);
            searchInput.setBackground(round(th.card, 14));
            searchInput.setPadding(dp(14), dp(8), dp(14), dp(8));
            searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            searchInput.setOnEditorActionListener((v, actionId, ev) -> {
                doSearch(searchInput.getText().toString().trim());
                return true;
            });
            sb.addView(searchInput, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button go = new Button(this);
            go.setText("Cari");
            go.setAllCaps(false);
            go.setTextColor(th.accT);
            go.setBackground(grad(14));
            go.setOnClickListener(v -> doSearch(searchInput.getText().toString().trim()));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.leftMargin = dp(8);
            sb.addView(go, glp);
            headerBox.addView(sb);
        }
    }

    private void renderTabs() {
        tabsBox.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int idx = i;
            Tab t = tabs.get(i);
            boolean on = paneTab[activePane] == i;
            boolean paired = split && (paneTab[0] == i || paneTab[1] == i);
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.HORIZONTAL);
            tab.setGravity(Gravity.CENTER_VERTICAL);
            tab.setBackground(on ? grad(12) : round(th.card, 12));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.rightMargin = dp(6);
            tab.setLayoutParams(tlp);

            String label = (t.lock != null ? "🔒 " : "") + (paired && !on ? "◫ " : "")
                    + (t.path.isEmpty() ? "Root" : baseName(t.path));
            TextView tl = text(tab, label, 14, on ? th.accT : th.mut, on);
            tl.setSingleLine(true);
            tl.setMaxWidth(dp(150));
            tl.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tl.setPadding(dp(10), dp(8), dp(4), dp(8));
            tl.setOnClickListener(v -> {
                paneTab[activePane] = idx;
                selected.clear();
                renderAll();
            });
            tl.setOnLongClickListener(v -> {
                tabMenu(idx);
                return true;
            });
            if (t.lock == null && tabs.size() > 1) {
                TextView tx = text(tab, "✕", 12, on ? th.accT : th.mut, false);
                tx.setPadding(dp(4), dp(8), dp(9), dp(8));
                tx.setOnClickListener(v -> closeTab(idx));
            } else {
                tl.setPadding(dp(10), dp(8), dp(10), dp(8));
            }
            tabsBox.addView(tab);
        }
        Button add = new Button(this);
        add.setText("＋");
        add.setTextSize(18);
        add.setTextColor(th.acc);
        add.setBackground(round(th.card, 12));
        add.setPadding(0, 0, 0, dp(2));
        add.setOnClickListener(v -> addTab(activeTab().path));
        tabsBox.addView(add, new LinearLayout.LayoutParams(dp(36), dp(36)));
    }

    private void renderPane(final int pane) {
        PaneView pv = paneViews[pane];
        Tab t = tabOf(pane);
        pv.root.setBackgroundColor(split && activePane == pane ? th.sel : th.bg);
        if (!split) pv.root.setBackgroundColor(th.bg);

        // crumbs
        pv.crumbs.removeAllViews();
        if (t.searching) {
            crumb(pv, "🔍 Hasil cari — ketuk untuk kembali", true, () -> {
                t.searching = false;
                loadTab(t);
            });
        } else {
            crumb(pv, "Root", t.path.isEmpty(), () -> navigate(pane, ""));
            StringBuilder acc = new StringBuilder();
            String[] parts = t.path.isEmpty() ? new String[0] : t.path.split("/");
            for (int i = 0; i < parts.length; i++) {
                if (acc.length() > 0) acc.append('/');
                acc.append(parts[i]);
                final String target = acc.toString();
                text(pv.crumbs, " › ", 13, th.mut, false);
                crumb(pv, parts[i], i == parts.length - 1, () -> navigate(pane, target));
            }
        }

        // list
        int keepScroll = pv.scroll.getScrollY();
        pv.list.removeAllViews();
        List<RcClient.Entry> sorted = sortedEntries(t.entries);
        for (RcClient.Entry e : sorted) {
            pv.list.addView(row(pane, e));
        }
        pv.scroll.post(() -> pv.scroll.scrollTo(0, keepScroll));

        String ro = cfg.isReadOnly() ? " · read-only" : "";
        pv.status.setText(t.status.isEmpty()
                ? sorted.size() + " item" + ro
                : t.status + ro);
    }

    private void crumb(PaneView pv, String label, boolean last, Runnable action) {
        TextView c = text(pv.crumbs, label, 13, last ? th.txt : th.mut, last);
        c.setBackground(round(th.card, 999));
        c.setPadding(dp(10), dp(5), dp(10), dp(5));
        c.setOnClickListener(v -> action.run());
    }

    private View row(final int pane, final RcClient.Entry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean sel = pane == activePane && selected.contains(e.path);
        row.setBackground(sel ? round(th.sel, 16) : round(0x00000000, 16));
        row.setPadding(dp(12), dp(8), dp(4), dp(8));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(2);
        row.setLayoutParams(rlp);

        // tile ikon berwarna per jenis
        FrameLayout tile = new FrameLayout(this);
        int[] colors = tileColors(e);
        tile.setBackground(round(colors[1], 14));
        TextView ico = new TextView(this);
        ico.setText(sel ? "✓" : iconOf(e));
        ico.setTextSize(sel ? 22 : 23);
        ico.setTextColor(sel ? th.acc : colors[0]);
        ico.setGravity(Gravity.CENTER);
        if (sel) ico.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tile.addView(ico, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        tileLp.rightMargin = dp(12);
        row.addView(tile, tileLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        row.addView(info, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView nm = text(info, e.name, namesOne ? 16 : 15, th.txt, false);
        if (namesOne) {
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        } else {
            nm.setMaxLines(3);
        }
        String meta;
        Tab t = tabOf(pane);
        if (t.searching) {
            meta = "/" + parentOf(e.path) + (e.dir ? " · Folder" : " · " + humanSize(e.size));
        } else {
            meta = e.dir ? "Folder" : humanSize(e.size);
            if (e.modTime != null && e.modTime.length() >= 10) {
                meta += " · " + e.modTime.substring(0, 10);
            }
        }
        TextView mt = text(info, meta, 12, th.mut, false);
        mt.setSingleLine(true);
        mt.setEllipsize(android.text.TextUtils.TruncateAt.END);

        Button more = new Button(this);
        more.setText("⋮");
        more.setTextSize(22);
        more.setTextColor(th.mut);
        more.setBackgroundColor(0x00000000);
        more.setPadding(0, 0, 0, 0);
        more.setOnClickListener(v -> {
            activePane = pane;
            itemMenu(e);
        });
        row.addView(more, new LinearLayout.LayoutParams(dp(44), dp(44)));

        row.setOnClickListener(v -> {
            if (activePane != pane) {
                activePane = pane;
                selected.clear();
                renderAll();
                return;
            }
            if (!selected.isEmpty()) {
                toggleSelect(e);
            } else if (e.dir) {
                navigate(pane, e.path);
            } else {
                itemMenu(e);
            }
        });
        row.setOnLongClickListener(v -> {
            activePane = pane;
            toggleSelect(e);
            return true;
        });
        return row;
    }

    private void renderDock() {
        dockBox.removeAllViews();
        fab.setVisibility(selected.isEmpty() && clipboard.isEmpty() ? View.VISIBLE : View.GONE);
        if (!clipboard.isEmpty()) {
            LinearLayout dock = dockRow();
            TextView label = text(dock, (clipboardCut ? "Pindah " : "Salin ")
                    + clipboard.size() + " item", 14, th.txt, true);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button cancel = new Button(this);
            cancel.setText("Batal");
            cancel.setAllCaps(false);
            cancel.setTextColor(th.mut);
            cancel.setBackgroundColor(0x00000000);
            cancel.setOnClickListener(v -> {
                clipboard.clear();
                renderAll();
            });
            dock.addView(cancel);
            Button paste = new Button(this);
            paste.setText("Tempel di sini");
            paste.setAllCaps(false);
            paste.setTextColor(th.accT);
            paste.setBackground(grad(14));
            paste.setPadding(dp(16), dp(10), dp(16), dp(10));
            paste.setOnClickListener(v -> paste());
            dock.addView(paste);
            dockBox.addView(dock);
        } else if (!selected.isEmpty()) {
            LinearLayout dock = dockRow();
            dock.setGravity(Gravity.CENTER_VERTICAL);
            List<RcClient.Entry> items = selectedEntries();
            if (split) {
                dockBtn(dock, "➡️", "Panel →", () -> toOtherPane(true, items));
                dockBtn(dock, "📑", "Salin →", () -> toOtherPane(false, items));
            } else {
                dockBtn(dock, "📂", "Pindah", () -> setClipboard(items, true));
                dockBtn(dock, "📄", "Salin", () -> setClipboard(items, false));
            }
            dockBtn(dock, "✏️", items.size() == 1 ? "Rename" : "Rename ×" + items.size(),
                    () -> {
                        if (items.size() == 1) rename(items.get(0));
                        else batchRename(items);
                    });
            dockBtn(dock, "🔗", "Bagikan", () -> {
                if (items.size() == 1 && !items.get(0).dir) shareUrl(items.get(0));
                else toast("Pilih satu file untuk dibagikan");
            });
            LinearLayout del = dockBtn(dock, "🗑️", "Hapus", () -> confirmDelete(items));
            ((TextView) del.getChildAt(1)).setTextColor(th.danger);
            dockBox.addView(dock);
        }
    }

    private LinearLayout dockRow() {
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackground(round(th.bar, 20));
        dock.setPadding(dp(12), dp(8), dp(10), dp(8));
        dock.setElevation(dp(8));
        return dock;
    }

    private LinearLayout dockBtn(LinearLayout parent, String glyph, String label,
                                 Runnable l) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        b.setOnClickListener(v -> l.run());
        TextView g = text(b, glyph, 21, th.txt, false);
        g.setGravity(Gravity.CENTER);
        TextView t = text(b, label, 11, th.mut, false);
        t.setGravity(Gravity.CENTER);
        parent.addView(b, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    // ---------- navigasi, tab, split ----------
    private void navigate(int pane, String path) {
        activePane = pane;
        Tab t = tabOf(pane);
        t.searching = false;
        t.path = path;
        selected.clear();
        loadTab(t);
        renderAll();
    }

    private void goUp(int pane) {
        Tab t = tabOf(pane);
        if (t.path.isEmpty()) return;
        navigate(pane, parentOf(t.path));
    }

    private void loadTab(final Tab t) {
        final int seq = ++loadSeq;
        t.status = "Memuat…";
        exec.execute(() -> {
            try {
                List<RcClient.Entry> es = rc.list(t.path);
                runOnUiThread(() -> {
                    if (seq != loadSeq && t != activeTab()) return;
                    t.entries = es;
                    t.status = "";
                    renderAll();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    t.status = "Gagal: " + e.getMessage() + " (service rclone sudah jalan?)";
                    renderAll();
                });
            }
        });
    }

    private void addTab(String path) {
        Tab t = new Tab(path);
        tabs.add(t);
        paneTab[activePane] = tabs.size() - 1;
        selected.clear();
        loadTab(t);
        renderAll();
    }

    private void closeTab(int idx) {
        if (tabs.size() <= 1) return;
        tabs.remove(idx);
        for (int i = 0; i < 2; i++) {
            if (paneTab[i] > idx) paneTab[i]--;
            else if (paneTab[i] == idx) paneTab[i] = Math.max(0, idx - 1);
        }
        if (split && paneTab[0] == paneTab[1]) split = false;
        selected.clear();
        renderAll();
    }

    private void tabMenu(final int idx) {
        Tab t = tabs.get(idx);
        List<String> items = new ArrayList<>();
        if (t.lock == null) {
            items.add("🔒 Kunci tab di folder ini");
        } else {
            items.add("↩️ Kembali ke folder terkunci");
            items.add("📌 Kunci ulang di folder ini");
            items.add("🔓 Buka kunci tab");
        }
        items.add("⧉ Duplikat tab");
        if (tabs.size() > 1) items.add("✕ Tutup tab");
        new AlertDialog.Builder(this)
                .setTitle(t.path.isEmpty() ? "Root" : "/" + t.path)
                .setItems(items.toArray(new CharSequence[0]), (d, which) -> {
                    String it = items.get(which);
                    if (it.startsWith("🔒")) {
                        t.lock = t.path;
                        saveLocks();
                        toast("Tab dikunci di folder ini");
                    } else if (it.startsWith("↩️")) {
                        t.path = t.lock;
                        t.searching = false;
                        loadTab(t);
                    } else if (it.startsWith("📌")) {
                        t.lock = t.path;
                        saveLocks();
                        toast("Kunci dipindah ke folder ini");
                    } else if (it.startsWith("🔓")) {
                        t.lock = null;
                        saveLocks();
                        toast("Kunci dibuka");
                    } else if (it.startsWith("⧉")) {
                        addTab(t.path);
                        return;
                    } else if (it.startsWith("✕")) {
                        closeTab(idx);
                        return;
                    }
                    renderAll();
                })
                .show();
    }

    private void saveLocks() {
        Set<String> locks = new HashSet<>();
        for (Tab t : tabs) {
            if (t.lock != null) locks.add(t.lock);
        }
        prefs.edit().putStringSet("locks", locks).apply();
    }

    private void toggleSplit() {
        split = !split;
        if (split) {
            int other = 1 - activePane;
            if (paneTab[other] == paneTab[activePane]) {
                Tab t = new Tab(activeTab().path);
                tabs.add(t);
                paneTab[other] = tabs.size() - 1;
                loadTab(t);
            }
        }
        selected.clear();
        renderAll();
    }

    private void doSearch(String query) {
        if (query.isEmpty()) return;
        Tab t = activeTab();
        t.status = "Mencari “" + query + "”…";
        renderAll();
        exec.execute(() -> {
            try {
                List<RcClient.Entry> es = rc.search(query, 300);
                runOnUiThread(() -> {
                    t.entries = es;
                    t.searching = true;
                    t.status = es.size() + " hasil untuk “" + query + "”";
                    selected.clear();
                    renderAll();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    t.status = "Cari gagal: " + e.getMessage();
                    renderAll();
                });
            }
        });
    }

    private void sortDialog() {
        String[] labels = {"Nama A→Z", "Nama Z→A", "Ukuran terbesar", "Terbaru"};
        String[] modes = {"name", "nameDesc", "size", "date"};
        int cur = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i].equals(sortMode)) cur = i;
        new AlertDialog.Builder(this)
                .setTitle("Urutkan")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    sortMode = modes[which];
                    prefs.edit().putString("sort", sortMode).apply();
                    d.dismiss();
                    renderAll();
                })
                .show();
    }

    private List<RcClient.Entry> sortedEntries(List<RcClient.Entry> in) {
        List<RcClient.Entry> out = new ArrayList<>(in);
        Collections.sort(out, (a, b) -> {
            if (a.dir != b.dir) return a.dir ? -1 : 1;
            switch (sortMode) {
                case "nameDesc":
                    return b.name.compareToIgnoreCase(a.name);
                case "size":
                    return Long.compare(b.size, a.size);
                case "date":
                    return String.valueOf(b.modTime).compareTo(String.valueOf(a.modTime));
                default:
                    return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    private void themeDialog() {
        String[] labels = new String[THEMES.length];
        int cur = 0;
        for (int i = 0; i < THEMES.length; i++) {
            labels[i] = THEMES[i].name;
            if (THEMES[i] == th) cur = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Tema")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    th = THEMES[which];
                    prefs.edit().putInt("theme", which).apply();
                    d.dismiss();
                    rebuild();
                })
                .show();
    }

    private void confirmClearCache() {
        exec.execute(() -> {
            long size = CacheUtil.sizeBytes(getApplicationContext());
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Hapus semua cache?")
                    .setMessage("Cache aplikasi saat ini " + CacheUtil.human(size)
                            + " (termasuk cache rclone & Web UI). Konfigurasi dan API key "
                            + "tidak ikut terhapus.")
                    .setPositiveButton("Hapus", (d, w) -> exec.execute(() -> {
                        long freed = CacheUtil.clearAll(getApplicationContext());
                        runOnUiThread(() -> toast("Cache dibersihkan: " + CacheUtil.human(freed)));
                    }))
                    .setNegativeButton("Batal", null)
                    .show());
        });
    }

    // ---------- menu item & seleksi ----------
    private void toggleSelect(RcClient.Entry e) {
        if (!selected.remove(e.path)) selected.add(e.path);
        renderAll();
    }

    private List<RcClient.Entry> selectedEntries() {
        List<RcClient.Entry> out = new ArrayList<>();
        for (RcClient.Entry e : activeTab().entries) {
            if (selected.contains(e.path)) out.add(e);
        }
        return out;
    }

    private void itemMenu(RcClient.Entry e) {
        List<String> items = new ArrayList<>();
        if (e.dir) items.add("↗️ Buka");
        else {
            items.add("▶️ Putar di app lain");
            items.add("⬇️ Unduh ke HP");
            items.add("🔗 Bagikan URL");
        }
        if (split) {
            items.add("➡️ Pindah ke panel sebelah");
            items.add("📑 Salin ke panel sebelah");
        }
        items.add("📂 Pindah (clipboard)");
        items.add("📄 Salin (clipboard)");
        items.add("✏️ Ganti nama");
        items.add("ℹ️ Info");
        items.add("🗑️ Hapus permanen");
        new AlertDialog.Builder(this)
                .setTitle(e.name)
                .setItems(items.toArray(new CharSequence[0]), (d, which) -> {
                    String it = items.get(which);
                    if (it.startsWith("↗️")) navigate(activePane, e.path);
                    else if (it.startsWith("▶️")) play(e);
                    else if (it.startsWith("⬇️")) download(e);
                    else if (it.startsWith("🔗")) shareUrl(e);
                    else if (it.startsWith("➡️")) toOtherPane(true, Collections.singletonList(e));
                    else if (it.startsWith("📑")) toOtherPane(false, Collections.singletonList(e));
                    else if (it.startsWith("📂")) setClipboard(Collections.singletonList(e), true);
                    else if (it.startsWith("📄")) setClipboard(Collections.singletonList(e), false);
                    else if (it.startsWith("✏️")) rename(e);
                    else if (it.startsWith("ℹ️")) properties(e);
                    else if (it.startsWith("🗑️")) confirmDelete(Collections.singletonList(e));
                })
                .show();
    }

    private void selectionMenu() {
        List<RcClient.Entry> items = selectedEntries();
        List<String> labels = new ArrayList<>();
        labels.add("📂 Pindah (clipboard)");
        labels.add("📄 Salin (clipboard)");
        if (items.size() > 1) labels.add("✏️ Ganti nama batch");
        if (items.size() == 1) labels.add("ℹ️ Info");
        labels.add("🗑️ Hapus permanen");
        new AlertDialog.Builder(this)
                .setTitle(items.size() + " dipilih")
                .setItems(labels.toArray(new CharSequence[0]), (d, which) -> {
                    String it = labels.get(which);
                    if (it.startsWith("📂")) setClipboard(items, true);
                    else if (it.startsWith("📄")) setClipboard(items, false);
                    else if (it.startsWith("✏️")) batchRename(items);
                    else if (it.startsWith("ℹ️")) properties(items.get(0));
                    else if (it.startsWith("🗑️")) confirmDelete(items);
                })
                .show();
    }

    private void properties(RcClient.Entry e) {
        StringBuilder sb = new StringBuilder();
        sb.append("Nama: ").append(e.name).append('\n');
        sb.append("Path: /").append(e.path).append('\n');
        sb.append("Jenis: ").append(e.dir ? "Folder" : "File").append('\n');
        if (!e.dir) sb.append("Ukuran: ").append(humanSize(e.size))
                .append(" (").append(e.size).append(" byte)\n");
        if (e.modTime != null && !e.modTime.isEmpty()) {
            sb.append("Diubah: ").append(e.modTime).append('\n');
        }
        if (!e.dir) sb.append("URL: ").append(httpUrl(e));
        new AlertDialog.Builder(this)
                .setTitle("Info")
                .setMessage(sb.toString())
                .setPositiveButton("Tutup", null)
                .show();
    }

    private void fabMenu() {
        String[] items = {"📁 Folder baru", "⬆️ Upload file", "⟳ Muat ulang"};
        new AlertDialog.Builder(this)
                .setTitle("Tambah")
                .setItems(items, (d, which) -> {
                    if (which == 0) newFolder();
                    else if (which == 1) pickUpload();
                    else loadTab(activeTab());
                })
                .show();
    }

    // ---------- operasi file ----------
    private boolean guardWritable() {
        if (cfg.isReadOnly()) {
            toast("Mode read-only aktif: matikan dulu di dashboard untuk mengubah file");
            return false;
        }
        return true;
    }

    private void newFolder() {
        if (!guardWritable()) return;
        inputDialog("Folder baru", "", "Buat", name -> {
            if (!validName(name)) return;
            runOp("Membuat folder…", () -> rc.mkdir(join(activeTab().path, name)));
        });
    }

    private void rename(RcClient.Entry e) {
        if (!guardWritable()) return;
        inputDialog("Ganti nama", e.name, "Simpan", name -> {
            if (!validName(name) || name.equals(e.name)) return;
            runOp("Rename…", () -> rc.move(e, join(parentOf(e.path), name)));
        });
    }

    private void setClipboard(List<RcClient.Entry> items, boolean cut) {
        if (!guardWritable()) return;
        clipboard = new ArrayList<>(items);
        clipboardCut = cut;
        selected.clear();
        renderAll();
    }

    private void paste() {
        pasteInto(activeTab().path, clipboard, clipboardCut, true);
    }

    private void toOtherPane(boolean move, List<RcClient.Entry> items) {
        if (!guardWritable()) return;
        Tab other = tabOf(1 - activePane);
        pasteInto(other.path, items, move, false);
    }

    private void pasteInto(String dstDir, List<RcClient.Entry> items, boolean cut,
                           boolean fromClipboard) {
        if (!guardWritable() || items.isEmpty()) return;
        for (RcClient.Entry e : items) {
            if (e.dir && (dstDir.equals(e.path) || dstDir.startsWith(e.path + "/"))) {
                toast("Tidak bisa memindah folder ke dalam dirinya sendiri");
                return;
            }
        }
        List<RcClient.Entry> copy = new ArrayList<>(items);
        runOp((cut ? "Memindah " : "Menyalin ") + copy.size() + " item…", () -> {
            for (RcClient.Entry e : copy) {
                String dst = join(dstDir, e.name);
                if (dst.equals(e.path)) continue;
                if (cut) rc.move(e, dst);
                else rc.copy(e, dst);
            }
        }, () -> {
            if (fromClipboard) clipboard.clear();
            selected.clear();
            reloadPanes();
        });
    }

    private void confirmDelete(List<RcClient.Entry> items) {
        if (!guardWritable() || items.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (RcClient.Entry e : items) sb.append("• ").append(e.name).append('\n');
        new AlertDialog.Builder(this)
                .setTitle("Hapus permanen " + items.size() + " item?")
                .setMessage(sb.toString())
                .setPositiveButton("Hapus", (d, w) -> runOp("Menghapus…", () -> {
                    for (RcClient.Entry e : items) rc.delete(e);
                }, () -> {
                    selected.clear();
                    reloadPanes();
                }))
                .setNegativeButton("Batal", null)
                .show();
    }

    private void reloadPanes() {
        loadTab(tabOf(0));
        if (split && paneTab[1] != paneTab[0]) loadTab(tabOf(1));
    }

    private interface Op {
        void run() throws Exception;
    }

    private void runOp(String label, Op op) {
        runOp(label, op, null);
    }

    private void runOp(String label, Op op, Runnable onDone) {
        Tab t = activeTab();
        t.status = label;
        renderAll();
        exec.execute(() -> {
            try {
                op.run();
                runOnUiThread(() -> {
                    if (onDone != null) onDone.run();
                    toast("Selesai");
                    if (onDone == null) reloadPanes();
                    renderAll();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    t.status = "Gagal: " + e.getMessage();
                    toast("Gagal: " + e.getMessage());
                    reloadPanes();
                    renderAll();
                });
            }
        });
    }

    // ---------- rename batch ----------
    private static final Pattern[] EP_RES = {
            Pattern.compile("\\s-\\s\\d{1,4}(?:v\\d+)?(?=[\\s.\\[(_]|$)"),
            Pattern.compile("\\[\\d{1,4}(?:v\\d+)?\\]"),
            Pattern.compile("\\bE(?:P|pisode)?\\s?\\d{1,4}(?:v\\d+)?\\b", Pattern.CASE_INSENSITIVE),
    };

    private static int[] findEp(String base) {
        for (Pattern re : EP_RES) {
            Matcher m = re.matcher(base);
            int[] last = null;
            while (m.find()) last = new int[]{m.start(), m.end() - m.start()};
            if (last != null) return last;
        }
        return null;
    }

    private static String[] splitExt(String n) {
        Matcher m = Pattern.compile("^(.*?)(\\.[A-Za-z0-9]{1,5})$").matcher(n);
        return m.matches() && !m.group(1).isEmpty()
                ? new String[]{m.group(1), m.group(2)} : new String[]{n, ""};
    }

    /** Hasil rename batch: {namaBaru} atau {null, catatan}. */
    private static String[] brCompute(String name, String mode, String text, boolean after,
                                      String find, String repl, boolean regex, boolean ci,
                                      String pre, String suf) {
        String[] parts = splitExt(name);
        String base = parts[0], ext = parts[1];
        String out;
        if (mode.equals("ep")) {
            String tx = text.trim();
            if (tx.isEmpty()) return new String[]{null, "isi teks dulu"};
            int[] ep = findEp(base);
            if (ep == null) return new String[]{null, "episode tidak terdeteksi"};
            String q = Pattern.quote(tx);
            if (after) {
                int end = ep[0] + ep[1];
                String left = base.substring(0, end), right = base.substring(end);
                if (Pattern.compile("^\\s*" + q + "(?=[\\s.\\[(_-]|$)",
                        Pattern.CASE_INSENSITIVE).matcher(right).find()) {
                    return new String[]{null, "sudah ada"};
                }
                out = left + " " + tx + right + ext;
            } else {
                String left = base.substring(0, ep[0]).replaceAll("\\s+$", "");
                String right = base.substring(ep[0]);
                if (Pattern.compile("(^|[\\s\\]\\)_-])" + q + "$",
                        Pattern.CASE_INSENSITIVE).matcher(left).find()) {
                    return new String[]{null, "sudah ada"};
                }
                out = left + " " + tx + (right.startsWith(" ") ? "" : " ") + right + ext;
            }
        } else if (mode.equals("rep")) {
            if (find.isEmpty()) return new String[]{null, "isi kolom cari"};
            try {
                Pattern re = Pattern.compile(regex ? find : Pattern.quote(find),
                        ci ? Pattern.CASE_INSENSITIVE : 0);
                out = re.matcher(name).replaceAll(regex ? repl : Matcher.quoteReplacement(repl));
            } catch (Exception e) {
                return new String[]{null, "regex tidak valid"};
            }
        } else {
            if (pre.isEmpty() && suf.isEmpty()) return new String[]{null, "isi awalan/akhiran"};
            out = pre + base + suf + ext;
        }
        out = out.trim();
        if (out.isEmpty() || out.length() > 255 || out.contains("/")) {
            return new String[]{null, "nama tidak valid"};
        }
        if (out.equals(name)) return new String[]{null, "tanpa perubahan"};
        return new String[]{out, null};
    }

    private void batchRename(List<RcClient.Entry> items) {
        if (!guardWritable() || items.size() < 2) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.HORIZONTAL);
        String[] modeKeys = {"ep", "rep", "affix"};
        String[] modeLabels = {"Samping episode", "Cari & ganti", "Awalan/akhiran"};
        for (int i = 0; i < 3; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(modeLabels[i]);
            rb.setId(i + 1);
            rb.setTextSize(13);
            modes.addView(rb);
        }
        String savedMode = prefs.getString("br_mode", "ep");
        modes.check(savedMode.equals("rep") ? 2 : savedMode.equals("affix") ? 3 : 1);
        box.addView(modes);

        EditText fText = field(box, "Teks sisipan (mis. S1)");
        fText.setText(prefs.getString("br_text", "S1"));
        RadioGroup pos = new RadioGroup(this);
        pos.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton posBefore = new RadioButton(this);
        posBefore.setText("Sebelum episode");
        posBefore.setId(11);
        posBefore.setTextSize(13);
        RadioButton posAfter = new RadioButton(this);
        posAfter.setText("Sesudah episode");
        posAfter.setId(12);
        posAfter.setTextSize(13);
        pos.addView(posBefore);
        pos.addView(posAfter);
        pos.check(prefs.getBoolean("br_after", false) ? 12 : 11);
        box.addView(pos);

        EditText fFind = field(box, "Cari");
        EditText fRepl = field(box, "Ganti dengan");
        LinearLayout repOpts = new LinearLayout(this);
        repOpts.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.CheckBox cbRegex = new android.widget.CheckBox(this);
        cbRegex.setText("Regex");
        android.widget.CheckBox cbCi = new android.widget.CheckBox(this);
        cbCi.setText("Abaikan kapital");
        repOpts.addView(cbRegex);
        repOpts.addView(cbCi);
        box.addView(repOpts);

        EditText fPre = field(box, "Awalan");
        EditText fSuf = field(box, "Akhiran (sebelum ekstensi)");

        TextView preview = new TextView(this);
        preview.setTextSize(13);
        preview.setPadding(0, dp(10), 0, dp(4));
        ScrollView prevScroll = new ScrollView(this);
        prevScroll.addView(preview);
        box.addView(prevScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190)));

        final List<String[]> plan = new ArrayList<>();
        Runnable refresh = () -> {
            String mode = modeKeys[modes.getCheckedRadioButtonId() - 1];
            boolean ep = mode.equals("ep"), rep = mode.equals("rep");
            fText.setVisibility(ep ? View.VISIBLE : View.GONE);
            pos.setVisibility(ep ? View.VISIBLE : View.GONE);
            fFind.setVisibility(rep ? View.VISIBLE : View.GONE);
            fRepl.setVisibility(rep ? View.VISIBLE : View.GONE);
            repOpts.setVisibility(rep ? View.VISIBLE : View.GONE);
            fPre.setVisibility(!ep && !rep ? View.VISIBLE : View.GONE);
            fSuf.setVisibility(!ep && !rep ? View.VISIBLE : View.GONE);
            plan.clear();
            StringBuilder sb = new StringBuilder();
            int ok = 0;
            for (RcClient.Entry e : items) {
                String[] r = brCompute(e.name, mode, fText.getText().toString(),
                        pos.getCheckedRadioButtonId() == 12,
                        fFind.getText().toString(), fRepl.getText().toString(),
                        cbRegex.isChecked(), cbCi.isChecked(),
                        fPre.getText().toString(), fSuf.getText().toString());
                if (r[0] != null) {
                    ok++;
                    plan.add(new String[]{e.path, join(parentOf(e.path), r[0])});
                    sb.append(e.name).append("\n→ ").append(r[0]).append("\n\n");
                } else {
                    sb.append(e.name).append("\n— ").append(r[1]).append("\n\n");
                }
            }
            preview.setText(ok + " dari " + items.size() + " akan diganti:\n\n" + sb);
        };
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { refresh.run(); }
            public void afterTextChanged(android.text.Editable s) {}
        };
        for (EditText f : new EditText[]{fText, fFind, fRepl, fPre, fSuf}) {
            f.addTextChangedListener(watcher);
        }
        modes.setOnCheckedChangeListener((g, id) -> refresh.run());
        pos.setOnCheckedChangeListener((g, id) -> refresh.run());
        cbRegex.setOnCheckedChangeListener((b, c) -> refresh.run());
        cbCi.setOnCheckedChangeListener((b, c) -> refresh.run());
        refresh.run();

        new AlertDialog.Builder(this)
                .setTitle("Ganti nama batch (" + items.size() + ")")
                .setView(box)
                .setPositiveButton("Terapkan", (d, w) -> {
                    if (plan.isEmpty()) {
                        toast("Tidak ada yang berubah");
                        return;
                    }
                    String mode = modeKeys[modes.getCheckedRadioButtonId() - 1];
                    prefs.edit().putString("br_mode", mode)
                            .putString("br_text", fText.getText().toString())
                            .putBoolean("br_after", pos.getCheckedRadioButtonId() == 12)
                            .apply();
                    List<String[]> done = new ArrayList<>(plan);
                    runOp("Rename batch…", () -> {
                        for (String[] p : done) {
                            RcClient.Entry e = findEntry(items, p[0]);
                            if (e != null) rc.move(e, p[1]);
                        }
                    }, () -> {
                        selected.clear();
                        reloadPanes();
                        new AlertDialog.Builder(this)
                                .setTitle("Rename batch selesai")
                                .setMessage(done.size() + " nama diganti.")
                                .setPositiveButton("OK", null)
                                .setNegativeButton("Urungkan", (d2, w2) -> runOp("Mengurungkan…",
                                        () -> {
                                            for (String[] p : done) {
                                                RcClient.Entry e = findEntry(items, p[0]);
                                                if (e != null) {
                                                    RcClient.Entry cur = new RcClient.Entry(
                                                            baseName(p[1]), p[1], e.dir, e.size, e.modTime);
                                                    rc.move(cur, p[0]);
                                                }
                                            }
                                        }, this::reloadPanes))
                                .show();
                    });
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private RcClient.Entry findEntry(List<RcClient.Entry> items, String path) {
        for (RcClient.Entry e : items) if (e.path.equals(path)) return e;
        return null;
    }

    private EditText field(LinearLayout parent, String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        parent.addView(e);
        return e;
    }

    // ---------- upload / unduh / bagikan / putar ----------
    private void pickUpload() {
        if (!guardWritable()) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_UPLOAD);
        } catch (RuntimeException ex) {
            toast("Tidak ada app pemilih file");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_UPLOAD || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        String dir = activeTab().path;
        runOp("Upload " + uris.size() + " file…", () -> {
            for (Uri uri : uris) {
                String name = displayName(uri);
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("tidak bisa membaca " + name);
                    rc.upload(dir, name, in);
                }
            }
        });
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && c.getString(i) != null) return c.getString(i);
            }
        } catch (RuntimeException ignored) {
        }
        String seg = uri.getLastPathSegment();
        return seg == null ? "upload.bin" : seg;
    }

    private void download(RcClient.Entry e) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(httpUrl(e)));
            req.setTitle(e.name);
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "TeldrivePortable/" + e.name);
            dm.enqueue(req);
            toast("Mengunduh ke Download/TeldrivePortable/");
        } catch (RuntimeException ex) {
            toast("Unduh gagal: " + ex.getMessage());
        }
    }

    private void shareUrl(RcClient.Entry e) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, httpUrl(e));
        try {
            startActivity(Intent.createChooser(i, "Bagikan URL"));
        } catch (RuntimeException ex) {
            copyText("URL HTTP", httpUrl(e));
        }
    }

    private String httpUrl(RcClient.Entry e) {
        return cfg.rcloneHttpUrl() + encodePath(e.path);
    }

    private void play(RcClient.Entry e) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.parse(httpUrl(e)), mimeOf(e.name));
        try {
            startActivity(Intent.createChooser(i, "Putar dengan"));
        } catch (RuntimeException ex) {
            toast("Tidak ada app pemutar; URL disalin");
            copyText("URL HTTP", httpUrl(e));
        }
    }

    private void copyText(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        toast(label + " disalin: " + text);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private interface NameCallback {
        void onName(String name);
    }

    private void inputDialog(String title, String initial, String ok, NameCallback cb) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(initial);
        input.setSelection(initial.length());
        input.setPadding(dp(20), dp(12), dp(20), dp(4));
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(input)
                .setPositiveButton(ok, (d, w) -> cb.onName(input.getText().toString().trim()))
                .setNegativeButton("Batal", null)
                .show();
    }

    private boolean validName(String name) {
        if (name.isEmpty() || name.contains("/") || name.equals(".") || name.equals("..")) {
            toast("Nama tidak valid");
            return false;
        }
        return true;
    }

    // ---------- helper ----------
    private static String join(String dir, String name) {
        return dir.isEmpty() ? name : dir + "/" + name;
    }

    private static String parentOf(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    private static String baseName(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    private static String encodePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/")) {
            if (seg.isEmpty()) continue;
            sb.append('/');
            try {
                sb.append(URLEncoder.encode(seg, StandardCharsets.UTF_8.name())
                        .replace("+", "%20"));
            } catch (Exception e) {
                sb.append(seg);
            }
        }
        return sb.toString();
    }

    private static String extOf(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.US);
    }

    private static String iconOf(RcClient.Entry e) {
        if (e.dir) return "📁";
        switch (extOf(e.name)) {
            case "mkv": case "mp4": case "m4v": case "avi": case "mov": case "webm":
            case "ts": case "m2ts": case "wmv": case "flv": case "mpg": case "mpeg":
                return "🎬";
            case "mp3": case "flac": case "ogg": case "opus": case "m4a": case "wav": case "aac":
                return "🎵";
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic":
                return "🖼️";
            case "zip": case "rar": case "7z": case "tar": case "gz": case "xz": case "bz2":
                return "📦";
            case "pdf":
                return "📕";
            case "apk":
                return "🤖";
            case "iso": case "img":
                return "💿";
            default:
                return "📄";
        }
    }

    /** {warna ikon, warna latar tile} mengikuti palet referensi. */
    private static int[] tileColors(RcClient.Entry e) {
        if (e.dir) return new int[]{0xFFFBBF24, 0x26FBBF24};
        switch (extOf(e.name)) {
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic":
                return new int[]{0xFFF472B6, 0x26F472B6};
            case "mkv": case "mp4": case "m4v": case "avi": case "mov": case "webm":
            case "ts": case "m2ts": case "wmv": case "flv": case "mpg": case "mpeg":
                return new int[]{0xFFA78BFA, 0x29A78BFA};
            case "mp3": case "flac": case "ogg": case "opus": case "m4a": case "wav": case "aac":
                return new int[]{0xFF34D399, 0x2634D399};
            case "pdf":
                return new int[]{0xFFF87171, 0x26F87171};
            case "doc": case "docx": case "odt":
                return new int[]{0xFF60A5FA, 0x2960A5FA};
            case "xls": case "xlsx": case "csv":
                return new int[]{0xFF4ADE80, 0x264ADE80};
            case "ppt": case "pptx":
                return new int[]{0xFFFB923C, 0x29FB923C};
            case "zip": case "rar": case "7z": case "tar": case "gz": case "xz": case "bz2":
                return new int[]{0xFFFACC15, 0x26FACC15};
            case "apk":
                return new int[]{0xFF86EFAC, 0x2486EFAC};
            default:
                return new int[]{0xFFCBD5E1, 0x1FCBD5E1};
        }
    }

    private static String mimeOf(String name) {
        switch (extOf(name)) {
            case "mkv": case "mp4": case "m4v": case "avi": case "mov": case "webm":
            case "ts": case "m2ts": case "wmv": case "flv": case "mpg": case "mpeg":
                return "video/*";
            case "mp3": case "flac": case "ogg": case "opus": case "m4a": case "wav": case "aac":
                return "audio/*";
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp":
                return "image/*";
            default:
                return "*/*";
        }
    }

    private static String humanSize(long size) {
        return CacheUtil.human(Math.max(0, size));
    }
}
