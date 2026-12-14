package id.teldrive.portable;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private ConfigStore cfg;
    private Ui ui;
    private EditText dbUrl;
    private EditText signingKey;
    private EditText dataKey;
    private EditText rcloneApiKey;
    private android.widget.Button btnCache;
    private EditText listenAddress;
    private EditText tdArgs;
    private Ui.Row rowTd;
    private Ui.Row rowHttp;
    private Ui.Row rowMode;
    private Ui.Row rowRc;
    private Ui.Row rowTg;
    private TextView chip;
    private TextView tvErr;
    private TextView tvLog;
    private TextView tvModeDesc;
    private TextView tvRcDesc;
    private Button btnMain;
    private Switch swReadOnly;
    private Switch swRclone;
    private String lastBtnKey = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long shownLogVersion = -1;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 3000); // refresh dashboard 3 detik, hemat baterai
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LogBuffer.init(this);
        cfg = new ConfigStore(this);
        ui = new Ui(this);
        final int match = ViewGroup.LayoutParams.MATCH_PARENT;
        final int wrap = ViewGroup.LayoutParams.WRAP_CONTENT;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.bg);
        scroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(28));
        scroll.addView(root);

        // ---- header ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        ui.label(titles, "Teldrive", 30, ui.text, true);
        ui.label(titles, "Portable · cadangan di saku", 13, ui.dim, false);
        header.addView(titles, new LinearLayout.LayoutParams(0, wrap, 1f));
        chip = ui.chip("MATI", ui.dim);
        header.addView(chip);
        root.addView(header, ui.lp(match, wrap, 12));

        // ---- kartu utama: start/stop + read-only ----
        LinearLayout hero = ui.card(root);
        btnMain = ui.primary(hero, "Mulai", v -> onMainClick());
        LinearLayout roRow = new LinearLayout(this);
        roRow.setOrientation(LinearLayout.HORIZONTAL);
        roRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout roText = new LinearLayout(this);
        roText.setOrientation(LinearLayout.VERTICAL);
        ui.label(roText, "Mode read-only", 15, ui.text, true);
        tvModeDesc = ui.label(roText, "", 12, ui.dim, false);
        roRow.addView(roText, new LinearLayout.LayoutParams(0, wrap, 1f));
        swReadOnly = new Switch(this);
        swReadOnly.setChecked(cfg.isReadOnly());
        swReadOnly.setOnCheckedChangeListener((b, checked) -> onReadOnlyToggled(checked));
        roRow.addView(swReadOnly);
        hero.addView(roRow, ui.lp(match, wrap, 16));

        LinearLayout rcRow = new LinearLayout(this);
        rcRow.setOrientation(LinearLayout.HORIZONTAL);
        rcRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout rcText = new LinearLayout(this);
        rcText.setOrientation(LinearLayout.VERTICAL);
        ui.label(rcText, "Service rclone", 15, ui.text, true);
        tvRcDesc = ui.label(rcText, "", 12, ui.dim, false);
        rcRow.addView(rcText, new LinearLayout.LayoutParams(0, wrap, 1f));
        swRclone = new Switch(this);
        swRclone.setChecked(cfg.isRcloneEnabled());
        swRclone.setOnCheckedChangeListener((b, checked) -> onRcloneToggled(checked));
        rcRow.addView(swRclone);
        hero.addView(rcRow, ui.lp(match, wrap, 16));

        // ---- status ----
        LinearLayout st = ui.card(root);
        ui.label(st, "Status", 16, ui.text, true);
        rowTd = ui.statusRow(st, "Teldrive");
        rowHttp = ui.statusRow(st, "HTTP");
        rowMode = ui.statusRow(st, "Mode");
        rowRc = ui.statusRow(st, "Rclone");
        rowTg = ui.statusRow(st, "Telegram");
        tvErr = ui.label(st, "", 13, ui.bad, false);
        tvErr.setPadding(0, ui.dp(10), 0, 0);

        // ---- aksi ----
        ui.primary(root, "Buka Web UI", v -> startActivity(new Intent(this, WebActivity.class)));
        ui.primary(root, "🎬 Stream Mode", v -> {
            if (TeldriveService.rcState == TeldriveService.State.RUNNING) {
                startActivity(new Intent(this, StreamActivity.class));
            } else {
                Toast.makeText(this, "Aktifkan rclone lalu Mulai service dulu", Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout rcActions = new LinearLayout(this);
        rcActions.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(rcActions, ui.lp(match, wrap, 0));
        ui.tonal(rcActions, "Buka Explorer", v -> {
            if (TeldriveService.rcState == TeldriveService.State.RUNNING) {
                startActivity(new Intent(this, ExplorerActivity.class));
            } else {
                Toast.makeText(this, "Aktifkan rclone lalu Mulai service dulu", Toast.LENGTH_LONG).show();
            }
        });
        ui.tonal(rcActions, "Salin URL HTTP", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("rclone-http", cfg.rcloneHttpUrl() + "/"));
            Toast.makeText(this, "Alamat HTTP rclone disalin: " + cfg.rcloneHttpUrl() + "/",
                    Toast.LENGTH_LONG).show();
        });
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(actions, ui.lp(match, wrap, 0));
        ui.tonal(actions, "Diagnostik", v -> {
            Toast.makeText(this, "Menjalankan diagnostik...", Toast.LENGTH_SHORT).show();
            new Thread(() -> Diagnostics.run(getApplicationContext()), "diag").start();
        });
        ui.tonal(actions, "Salin log", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("teldrive-log", LogBuffer.tail(500)));
            Toast.makeText(this, "Log disalin", Toast.LENGTH_SHORT).show();
        });

        btnCache = ui.tonal(root, "Hapus semua cache", v -> confirmClearCache());
        refreshCacheLabel();

        // ---- konfigurasi (bisa dilipat) ----
        LinearLayout cs = ui.card(root);
        TextView csHead = ui.label(cs, "", 16, ui.text, true);
        LinearLayout csBody = new LinearLayout(this);
        csBody.setOrientation(LinearLayout.VERTICAL);
        cs.addView(csBody, new LinearLayout.LayoutParams(match, wrap));
        dbUrl = ui.field(csBody, "PostgreSQL URL (VPS)", true);
        signingKey = ui.field(csBody, "security.signing-key", true);
        dataKey = ui.field(csBody, "security.data-key", true);
        rcloneApiKey = ui.field(csBody, "API key rclone (Teldrive: Settings -> API keys)", true);
        listenAddress = ui.field(csBody, "HTTP listen address", false);
        tdArgs = ui.field(csBody, "Argumen Teldrive (lanjutan)", false);
        dbUrl.setText(cfg.getDbUrl());
        signingKey.setText(cfg.getSigningKey());
        dataKey.setText(cfg.getDataKey());
        rcloneApiKey.setText(cfg.getRcloneApiKey());
        listenAddress.setText(cfg.getListen());
        tdArgs.setText(cfg.getTdArgs());
        ui.primary(csBody, "Simpan konfigurasi", v -> {
            if (saveConfig()) Toast.makeText(this, "Tersimpan (terenkripsi)", Toast.LENGTH_SHORT).show();
        });
        ui.tonal(csBody, "Generate key (hanya instalasi baru)", v -> {
            if (signingKey.getText().length() == 0) signingKey.setText(ConfigStore.randomHex(32));
            if (dataKey.getText().length() == 0) {
                dataKey.setText(ConfigStore.randomHex(32));
            } else {
                Toast.makeText(this, "data-key sudah ada, tidak diubah (mengubahnya merusak data terenkripsi)",
                        Toast.LENGTH_LONG).show();
            }
        });
        boolean needSetup = cfg.getDbUrl().isEmpty() || cfg.getDataKey().isEmpty();
        collapsible(csHead, csBody, "Konfigurasi", needSetup);

        // ---- log (bisa dilipat) ----
        LinearLayout ls = ui.card(root);
        TextView lsHead = ui.label(ls, "", 16, ui.text, true);
        LinearLayout lsBody = new LinearLayout(this);
        lsBody.setOrientation(LinearLayout.VERTICAL);
        ls.addView(lsBody, new LinearLayout.LayoutParams(match, wrap));
        tvLog = new TextView(this);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextSize(10.5f);
        tvLog.setTextColor(ui.logText);
        tvLog.setBackground(ui.round(ui.logBg, 14));
        tvLog.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        tvLog.setTextIsSelectable(true);
        lsBody.addView(tvLog, ui.lp(match, wrap, 10));
        collapsible(lsHead, lsBody, "Log", false);

        setContentView(scroll);
        InsetsUtil.apply(this, scroll);
        ui.applyInsets(scroll, 8);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    // ---- aksi ----
    private void onMainClick() {
        if (TeldriveService.tdState == TeldriveService.State.RUNNING) {
            stopBackend();
        } else {
            startBackend();
        }
    }

    private void startBackend() {
        if (!saveConfig()) return;
        Intent i = new Intent(this, TeldriveService.class).setAction(TeldriveService.ACTION_START);
        startForegroundService(i);
    }

    private void stopBackend() {
        startService(new Intent(this, TeldriveService.class).setAction(TeldriveService.ACTION_STOP));
    }

    private void onReadOnlyToggled(boolean checked) {
        if (checked) {
            applyReadOnly(true);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Matikan read-only?")
                .setMessage("Upload, rename, dan hapus jadi aktif, dan job latar Teldrive ikut jalan. "
                        + "Jangan dipakai bersamaan dengan Teldrive di VPS pada database yang sama.")
                .setPositiveButton("Matikan", (d, w) -> applyReadOnly(false))
                .setNegativeButton("Batal", (d, w) -> swReadOnly.setChecked(true))
                .setOnCancelListener(d -> swReadOnly.setChecked(true))
                .show();
    }

    private void applyReadOnly(boolean ro) {
        cfg.setReadOnly(ro);
        if (TeldriveService.tdState == TeldriveService.State.RUNNING) {
            Toast.makeText(this, "Berlaku setelah Hentikan lalu Mulai lagi", Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private void onRcloneToggled(boolean checked) {
        cfg.setRcloneEnabled(checked);
        if (checked && rcloneApiKey.getText().toString().trim().isEmpty()
                && cfg.getRcloneApiKey().isEmpty()) {
            Toast.makeText(this, "Isi API key rclone di Konfigurasi "
                    + "(buat di Teldrive: Settings -> API keys)", Toast.LENGTH_LONG).show();
        }
        if (TeldriveService.tdState == TeldriveService.State.RUNNING) {
            Toast.makeText(this, "Berlaku setelah Hentikan lalu Mulai lagi", Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private boolean saveConfig() {
        String listen = listenAddress.getText().toString().trim();
        if (dbUrl.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Isi PostgreSQL URL (VPS) dulu", Toast.LENGTH_LONG).show();
            return false;
        }
        if (!listen.matches("^[A-Za-z0-9.\\-]+:\\d{2,5}$")) {
            Toast.makeText(this, "Listen address harus host:port, mis. 127.0.0.1:8080", Toast.LENGTH_LONG).show();
            return false;
        }
        if (cfg.isRcloneEnabled() && rcloneApiKey.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Rclone aktif tapi API key kosong "
                    + "(buat di Teldrive: Settings -> API keys)", Toast.LENGTH_LONG).show();
            return false;
        }
        try {
            cfg.setListen(listen);
            cfg.setDbUrl(dbUrl.getText().toString().trim());
            cfg.setSigningKey(signingKey.getText().toString().trim());
            cfg.setDataKey(dataKey.getText().toString().trim());
            cfg.setRcloneApiKey(rcloneApiKey.getText().toString().trim());
            String args = tdArgs.getText().toString().trim();
            cfg.setTdArgs(args.isEmpty() ? ConfigStore.DEFAULT_TD_ARGS : args);
        } catch (IllegalStateException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    // ---- tampilan ----
    private void collapsible(final TextView head, final View body, final String title, boolean open) {
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        head.setText(title + (open ? "  ▴" : "  ▾"));
        head.setOnClickListener(v -> {
            boolean show = body.getVisibility() != View.VISIBLE;
            body.setVisibility(show ? View.VISIBLE : View.GONE);
            head.setText(title + (show ? "  ▴" : "  ▾"));
        });
    }

    private void refreshCacheLabel() {
        new Thread(() -> {
            long size = CacheUtil.sizeBytes(getApplicationContext());
            runOnUiThread(() -> {
                if (btnCache != null) {
                    btnCache.setText("Hapus semua cache (" + CacheUtil.human(size) + ")");
                }
            });
        }, "cache-size").start();
    }

    private void confirmClearCache() {
        new Thread(() -> {
            long size = CacheUtil.sizeBytes(getApplicationContext());
            runOnUiThread(() -> new android.app.AlertDialog.Builder(this)
                    .setTitle("Hapus semua cache?")
                    .setMessage("Cache aplikasi saat ini " + CacheUtil.human(size)
                            + " (termasuk cache rclone & Web UI). Konfigurasi dan "
                            + "API key tidak ikut terhapus. Kalau service sedang jalan, "
                            + "sebagian file yang sedang dipakai mungkin baru bersih "
                            + "setelah service berhenti.")
                    .setPositiveButton("Hapus", (d, w) -> new Thread(() -> {
                        long freed = CacheUtil.clearAll(getApplicationContext());
                        runOnUiThread(() -> {
                            Toast.makeText(this, "Cache dibersihkan: "
                                    + CacheUtil.human(freed), Toast.LENGTH_LONG).show();
                            refreshCacheLabel();
                        });
                    }, "cache-clear").start())
                    .setNegativeButton("Batal", null)
                    .show());
        }, "cache-size").start();
    }

    private void refresh() {
        TeldriveService.State td = TeldriveService.tdState;
        boolean running = td == TeldriveService.State.RUNNING;
        boolean busy = td == TeldriveService.State.STARTING || td == TeldriveService.State.STOPPING;
        boolean ro = cfg.isReadOnly();

        String key = td + (running ? "R" : "");
        if (!key.equals(lastBtnKey)) {
            lastBtnKey = key;
            btnMain.setEnabled(!busy);
            btnMain.setText(td == TeldriveService.State.STARTING ? "Memulai…"
                    : td == TeldriveService.State.STOPPING ? "Menghentikan…"
                    : running ? "Hentikan" : "Mulai");
            if (running) {
                ui.stylePrimary(btnMain, Ui.alpha(ui.bad, ui.dark ? 60 : 40), ui.bad);
            } else {
                ui.stylePrimary(btnMain, ui.accent, ui.onAccent);
            }
        }

        switch (td) {
            case RUNNING:
                ui.styleChip(chip, "AKTIF", ui.ok);
                rowTd.set(ui.ok, "Berjalan");
                break;
            case STARTING:
                ui.styleChip(chip, "MEMULAI", ui.warn);
                rowTd.set(ui.warn, "Memulai…");
                break;
            case STOPPING:
                ui.styleChip(chip, "BERHENTI", ui.warn);
                rowTd.set(ui.warn, "Menghentikan…");
                break;
            case ERROR:
                ui.styleChip(chip, "ERROR", ui.bad);
                rowTd.set(ui.bad, "Error");
                break;
            default:
                ui.styleChip(chip, "MATI", ui.dim);
                rowTd.set(ui.dim, "Mati");
                break;
        }

        int code = TeldriveService.httpCode;
        if (code > 0) {
            rowHttp.set(ui.ok, "Merespons (HTTP " + code + ") di " + cfg.getListen());
        } else {
            rowHttp.set(ui.dim, "Tidak merespons");
        }
        if (ro) {
            rowMode.set(ui.ok, TeldriveService.proxyActive ? "Read-only aktif" : "Read-only (aktif saat Mulai)");
            tvModeDesc.setText("Hanya lihat dan unduh. Upload, ubah, dan hapus diblokir; job latar mati "
                    + "agar tidak bentrok dengan Teldrive/database di VPS.");
        } else {
            rowMode.set(ui.warn, "Penuh (bisa ubah/hapus)");
            tvModeDesc.setText("Semua operasi aktif. Hati-hati kalau Teldrive di VPS memakai database yang sama.");
        }
        tvRcDesc.setText("Explorer + server HTTP buat mpv/nPlayer di "
                + cfg.rcloneHttpUrl());
        if (!cfg.isRcloneEnabled()) {
            rowRc.set(ui.dim, "Mati (opsional)");
        } else {
            switch (TeldriveService.rcState) {
                case RUNNING:
                    rowRc.set(ui.ok, "Berjalan (HTTP " + ConfigStore.RCLONE_HTTP_PORT + ")");
                    break;
                case STARTING:
                    rowRc.set(ui.warn, "Memulai…");
                    break;
                case ERROR:
                    rowRc.set(ui.bad, "Error");
                    break;
                default:
                    rowRc.set(ui.dim, "Aktif saat Mulai");
                    break;
            }
        }
        rowTg.set(ui.dim, "Login lewat Web UI");

        String err = TeldriveService.lastError;
        String rcErr = TeldriveService.rcError;
        StringBuilder errText = new StringBuilder();
        if (!err.isEmpty()) errText.append("Error terakhir: ").append(err);
        if (!rcErr.isEmpty()) {
            if (errText.length() > 0) errText.append('\n');
            errText.append("Error rclone: ").append(rcErr);
        }
        tvErr.setText(errText.toString());
        tvErr.setVisibility(errText.length() == 0 ? View.GONE : View.VISIBLE);

        long v = LogBuffer.version();
        if (v != shownLogVersion) {
            tvLog.setText(LogBuffer.tail(200));
            shownLogVersion = v;
        }
    }
}
