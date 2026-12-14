package id.teldrive.portable;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONObject;

/**
 * Pemutar internal Stream Mode: stream langsung dari rclone HTTP 8081
 * (tanpa worker). Posisi tonton disimpan lokal untuk "lanjut nonton".
 * Catatan: codec yang didukung mengikuti Android (mp4/webm aman; mkv
 * tergantung perangkat) — untuk yang gagal, pakai pemutar luar (mpv).
 */
public class PlayerActivity extends Activity {
    static final String EXTRA_URL = "url";
    static final String EXTRA_PATH = "path";
    static final String EXTRA_TITLE = "title";

    private VideoView video;
    private String path;
    private boolean prepared = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent().getStringExtra(EXTRA_URL);
        path = getIntent().getStringExtra(EXTRA_PATH);
        String title = getIntent().getStringExtra(EXTRA_TITLE);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        frame.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));

        TextView tv = new TextView(this);
        tv.setText("Memuat… " + (title == null ? "" : title));
        tv.setTextColor(0xFFE8EEFF);
        tv.setTextSize(15);
        tv.setPadding(48, 48, 48, 48);
        frame.addView(tv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        setContentView(frame);
        hideBars();

        MediaController mc = new MediaController(this);
        mc.setAnchorView(video);
        video.setMediaController(mc);
        video.setOnPreparedListener(mp -> {
            prepared = true;
            tv.setVisibility(View.GONE);
            long pos = savedPosition();
            if (pos > 5000 && pos < video.getDuration() - 10000) {
                video.seekTo((int) pos);
                Toast.makeText(this, "Lanjut dari " + fmt(pos), Toast.LENGTH_SHORT).show();
            }
            video.start();
        });
        video.setOnCompletionListener(mp -> {
            markWatched();
            finish();
        });
        video.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, "Pemutar internal gagal (codec?) — coba mpv/nPlayer",
                    Toast.LENGTH_LONG).show();
            finish();
            return true;
        });
        if (url != null) video.setVideoURI(Uri.parse(url));
    }

    private void hideBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("stream", MODE_PRIVATE);
    }

    private long savedPosition() {
        try {
            JSONObject all = new JSONObject(prefs().getString("progress", "{}"));
            JSONObject o = all.optJSONObject(path);
            return o == null ? 0 : o.optLong("pos", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private void saveProgress() {
        if (!prepared || path == null) return;
        try {
            int pos = video.getCurrentPosition();
            int dur = video.getDuration();
            if (dur <= 0) return;
            JSONObject all = new JSONObject(prefs().getString("progress", "{}"));
            if (pos > dur * 0.95) {
                all.remove(path);
                markWatched();
            } else if (pos > 5000) {
                JSONObject o = new JSONObject();
                o.put("pos", pos);
                o.put("dur", dur);
                o.put("at", System.currentTimeMillis());
                all.put(path, o);
            }
            prefs().edit().putString("progress", all.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void markWatched() {
        if (path == null) return;
        java.util.Set<String> watched = new java.util.HashSet<>(
                prefs().getStringSet("watched", java.util.Collections.emptySet()));
        watched.add(path);
        prefs().edit().putStringSet("watched", watched).apply();
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        return String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    @Override
    protected void onPause() {
        saveProgress();
        if (video != null && video.isPlaying()) video.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        saveProgress();
        super.onDestroy();
    }
}
