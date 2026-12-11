package id.teldrive.portable;

import android.Manifest;
import android.app.Activity;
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
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private ConfigStore cfg;
    private EditText dbUrl;
    private EditText signingKey;
    private EditText dataKey;
    private EditText listenAddress;
    private TextView tvTd;
    private TextView tvHttp;
    private TextView tvTg;
    private TextView tvErr;
    private TextView tvLog;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long shownLogVersion = -1;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LogBuffer.init(this);
        cfg = new ConfigStore(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        text(root, "Teldrive Portable", 22, true);
        text(root, "Teldrive lokal di HP, PostgreSQL di VPS", 12, false);

        tvTd = text(root, "", 15, false);
        tvHttp = text(root, "", 15, false);
        tvTg = text(root, "", 15, false);
        tvErr = text(root, "", 13, false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row);
        button(row, "Start", v -> startBackend());
        button(row, "Stop", v -> stopBackend());

        button(root, "Buka Web UI Teldrive", v -> startActivity(new Intent(this, WebActivity.class)));
        button(root, "Diagnostik binary", v -> {
            Toast.makeText(this, "Menjalankan diagnostik...", Toast.LENGTH_SHORT).show();
            new Thread(() -> Diagnostics.run(getApplicationContext()), "diag").start();
        });
        button(root, "Salin log", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("teldrive-log", LogBuffer.tail(500)));
            Toast.makeText(this, "Log disalin", Toast.LENGTH_SHORT).show();
        });

        text(root, "Konfigurasi", 18, true);
        // Perbaikan bug: parent dikirim langsung, tidak lagi mencari view lewat android.R.id.content
        dbUrl = field(root, "PostgreSQL URL (VPS), mis. postgres://user:pass@host:5432/db?sslmode=require", true);
        signingKey = field(root, "security.signing-key", true);
        dataKey = field(root, "security.data-key", true);
        listenAddress = field(root, "HTTP listen address", false);
        dbUrl.setText(cfg.getDbUrl());
        signingKey.setText(cfg.getSigningKey());
        dataKey.setText(cfg.getDataKey());
        listenAddress.setText(cfg.getListen());

        button(root, "Simpan konfigurasi", v -> {
            if (saveConfig()) Toast.makeText(this, "Tersimpan (terenkripsi)", Toast.LENGTH_SHORT).show();
        });
        button(root, "Generate key (hanya instalasi baru)", v -> {
            if (signingKey.getText().length() == 0) signingKey.setText(ConfigStore.randomHex(32));
            if (dataKey.getText().length() == 0) {
                dataKey.setText(ConfigStore.randomHex(32));
            } else {
                Toast.makeText(this, "data-key sudah ada, tidak diubah (mengubahnya merusak data terenkripsi)",
                        Toast.LENGTH_LONG).show();
            }
        });

        text(root, "Log", 18, true);
        tvLog = text(root, "", 11, false);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextIsSelectable(true);

        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }

    // ---- aksi ----
    private void startBackend() {
        if (!saveConfig()) return;
        Intent i = new Intent(this, TeldriveService.class).setAction(TeldriveService.ACTION_START);
        startForegroundService(i);
    }

    private void stopBackend() {
        startService(new Intent(this, TeldriveService.class).setAction(TeldriveService.ACTION_STOP));
    }

    private boolean saveConfig() {
        if (dbUrl.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Isi PostgreSQL URL (VPS) dulu", Toast.LENGTH_LONG).show();
            return false;
        }
        String listen = listenAddress.getText().toString().trim();
        if (!listen.matches("^[A-Za-z0-9.\\-]+:\\d{2,5}$")) {
            Toast.makeText(this, "Listen address harus host:port, mis. 127.0.0.1:8080", Toast.LENGTH_LONG).show();
            return false;
        }
        try {
            cfg.setListen(listen);
            String db = dbUrl.getText().toString().trim();
            if (!db.isEmpty()) cfg.setDbUrl(db);
            cfg.setSigningKey(signingKey.getText().toString().trim());
            cfg.setDataKey(dataKey.getText().toString().trim());
        } catch (IllegalStateException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    private void refresh() {
                tvTd.setText("Teldrive: " + TeldriveService.tdState);
        int code = TeldriveService.httpCode;
        tvHttp.setText("HTTP server: " + (code > 0 ? "merespons (HTTP " + code + ")" : "tidak merespons"));
        tvTg.setText("Telegram: belum diperiksa (butuh login lewat Web UI; Tahap 3)");
        String err = TeldriveService.lastError;
        tvErr.setText(err.isEmpty() ? "" : "Error terakhir: " + err);
        long v = LogBuffer.version();
        if (v != shownLogVersion) {
            tvLog.setText(LogBuffer.tail(200));
            shownLogVersion = v;
        }
    }

    // ---- helper UI ----
    private EditText field(LinearLayout parent, String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        parent.addView(e);
        return e;
    }

    private TextView text(LinearLayout parent, String s, float sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        parent.addView(t);
        return t;
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(l);
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            parent.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            parent.addView(b);
        }
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
