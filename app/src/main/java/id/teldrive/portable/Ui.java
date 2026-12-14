package id.teldrive.portable;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Helper tampilan modern tanpa library: kartu membulat, warna adaptif terang/gelap. */
final class Ui {
    final Context ctx;
    final boolean dark;
    final int bg;
    final int card;
    final int text;
    final int dim;
    final int accent;
    final int onAccent;
    final int ok;
    final int warn;
    final int bad;
    final int field;
    final int logBg;
    final int logText;

    Ui(Context c) {
        ctx = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            bg = 0xFF0B0F17; card = 0xFF151B26; text = 0xFFE6EAF2; dim = 0xFF8A94A7;
            accent = 0xFF818CF8; onAccent = 0xFF0B0F17; ok = 0xFF4ADE80; warn = 0xFFFBBF24; bad = 0xFFF87171;
            field = 0xFF1E2635; logBg = 0xFF070A10; logText = 0xFFB6F0C8;
        } else {
            bg = 0xFFF3F5FA; card = 0xFFFFFFFF; text = 0xFF12161C; dim = 0xFF667085;
            accent = 0xFF4F46E5; onAccent = 0xFFFFFFFF; ok = 0xFF16A34A; warn = 0xFFD97706; bad = 0xFFDC2626;
            field = 0xFFEEF1F7; logBg = 0xFF0F172A; logText = 0xFFB6F0C8;
        }
    }

    int dp(float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    static int alpha(int color, int a) {
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(card, 22));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        parent.addView(c, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
        return c;
    }

    TextView label(LinearLayout parent, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        parent.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        return t;
    }

    /** Tombol isi penuh (aksi utama). */
    Button primary(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = baseButton(label, l);
        stylePrimary(b, accent, onAccent);
        add(parent, b, 14);
        return b;
    }

    /** Tombol tonal (aksi sekunder). */
    Button tonal(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = baseButton(label, l);
        b.setTextColor(accent);
        b.setBackground(round(alpha(accent, dark ? 40 : 28), 16));
        add(parent, b, 10);
        return b;
    }

    void stylePrimary(Button b, int fill, int textColor) {
        b.setTextColor(textColor);
        b.setBackground(round(fill, 16));
    }

    private Button baseButton(String label, View.OnClickListener l) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(52));
        b.setMinimumHeight(dp(52));
        b.setOnClickListener(l);
        return b;
    }

    private void add(LinearLayout parent, Button b, int top) {
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.topMargin = dp(top);
            if (parent.getChildCount() > 0) p.leftMargin = dp(10);
            parent.addView(b, p);
        } else {
            parent.addView(b, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top));
        }
    }

    EditText field(LinearLayout parent, String hint, boolean secret) {
        EditText e = new EditText(ctx);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setHintTextColor(dim);
        e.setTextColor(text);
        e.setTextSize(14);
        e.setBackground(round(field, 14));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        parent.addView(e, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));
        return e;
    }

    /** Baris status: titik berwarna + label + nilai. */
    final class Row {
        final View dotView;
        final TextView value;

        Row(View d, TextView v) {
            dotView = d;
            value = v;
        }

        void set(int color, String s) {
            dotView.setBackground(round(color, 8));
            value.setText(s);
        }
    }

    Row statusRow(LinearLayout parent, String name) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(ctx);
        dot.setBackground(round(dim, 8));
        r.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        TextView n = new TextView(ctx);
        n.setText(name);
        n.setTextSize(14);
        n.setTextColor(dim);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT);
        np.leftMargin = dp(12);
        r.addView(n, np);
        TextView v = new TextView(ctx);
        v.setTextSize(14);
        v.setTextColor(text);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(r, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));
        return new Row(dot, v);
    }

    /** Chip kecil membulat. */
    TextView chip(String s, int color) {
        TextView t = new TextView(ctx);
        styleChip(t, s, color);
        return t;
    }

    void styleChip(TextView t, String s, int color) {
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setBackground(round(alpha(color, 36), 20));
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
    }

    /** Padding mengikuti system bars + keyboard (edge-to-edge di Android 15+). */
    void applyInsets(final View v, final int extraDp) {
        v.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                top = i.top;
                bottom = i.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(0, top + dp(extraDp), 0, bottom + dp(extraDp));
            return insets;
        });
        v.requestApplyInsets();
    }
}
