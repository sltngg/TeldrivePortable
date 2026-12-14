package id.teldrive.portable;

import android.app.Activity;
import android.view.View;
import android.view.WindowInsets;

/**
 * Target SDK 35 memaksa edge-to-edge: konten digambar di belakang status
 * bar & navigation bar. Terapkan padding sebesar inset sistem ke root view
 * supaya menu/teks tidak nabrak notif bar.
 */
final class InsetsUtil {
    private InsetsUtil() {
    }

    static void apply(Activity activity, View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                top = bars.top;
                bottom = bars.bottom;
                left = bars.left;
                right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(left, top, right, bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    /** Ikon status bar terang/gelap mengikuti tema. */
    static void statusBarIcons(Activity activity, boolean lightBackground) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c =
                    activity.getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(
                        lightBackground
                                ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                : 0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        }
    }
}
