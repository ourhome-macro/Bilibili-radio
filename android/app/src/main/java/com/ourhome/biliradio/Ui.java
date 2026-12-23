package com.ourhome.biliradio;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

final class Ui {
    static final int INK = 0xff18181b;
    static final int MUTED = 0xff656572;
    static final int CORAL = 0xfffb7299;
    static final int RED = 0xffb62d5c;
    static final int BLUSH = 0xffffe9f1;
    static final int WHITE = 0xffffffff;
    static final int PAPER = 0xfff5f6f8;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final Activity activity;

    Ui(Activity activity) {
        this.activity = activity;
    }

    int dp(int size) {
        return Math.round(size * activity.getResources().getDisplayMetrics().density);
    }

    LinearLayout root() {
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        LinearLayout root = column();
        root.setBackgroundColor(PAPER);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return insets;
        });
        activity.setContentView(root);
        WindowCompat.getInsetsController(activity.getWindow(), root).setAppearanceLightNavigationBars(true);
        return root;
    }

    LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    HorizontalScrollView rail(LinearLayout content) {
        HorizontalScrollView rail = new HorizontalScrollView(activity);
        rail.setHorizontalScrollBarEnabled(false);
        rail.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rail.addView(content);
        return rail;
    }

    ImageView artwork(int radius) {
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(background(CORAL, radius));
        image.setClipToOutline(true);
        return image;
    }

    static LinearLayout.LayoutParams stretch() {
        return new LinearLayout.LayoutParams(0, WRAP, 1f);
    }

    static LinearLayout.LayoutParams remaining() {
        return new LinearLayout.LayoutParams(FILL, 0, 1f);
    }

    GradientDrawable background(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }

    GradientDrawable gradient(int start, int end, int radius) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{start, end});
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x27777d91), background(color, radius), background(WHITE, radius));
    }

    void pad(View view, int horizontal, int vertical) {
        view.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical));
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView label = new TextView(activity);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setMaxLines(1);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }

    Button button(String value, int foreground, int background, Runnable action) {
        Button button = new Button(activity);
        button.setText(value);
        button.setTextColor(foreground);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(42));
        button.setMinimumHeight(dp(42));
        button.setStateListAnimator(null);
        button.setBackground(ripple(background, 16));
        pad(button, 12, 6);
        button.setOnClickListener(view -> action.run());
        return button;
    }
}
