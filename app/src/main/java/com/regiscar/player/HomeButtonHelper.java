package com.regiscar.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

/** Standardized REGISCAR ecosystem Home button with crisp vector house icon. */
public final class HomeButtonHelper {
    private HomeButtonHelper() {}

    public static Drawable createHomeIcon(final int sizePx, final int color) {
        Drawable d = new Drawable() {
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float w = b.width();
                float h = b.height();
                if (w <= 0 || h <= 0) return;

                fill.setStyle(Paint.Style.FILL);
                fill.setColor(color);

                // Roof triangle
                Path roof = new Path();
                roof.moveTo(w * 0.50f, h * 0.08f);
                roof.lineTo(w * 0.06f, h * 0.48f);
                roof.lineTo(w * 0.20f, h * 0.48f);
                roof.lineTo(w * 0.20f, h * 0.90f);
                roof.lineTo(w * 0.41f, h * 0.90f);
                roof.lineTo(w * 0.41f, h * 0.62f);
                roof.lineTo(w * 0.59f, h * 0.62f);
                roof.lineTo(w * 0.59f, h * 0.90f);
                roof.lineTo(w * 0.80f, h * 0.90f);
                roof.lineTo(w * 0.80f, h * 0.48f);
                roof.lineTo(w * 0.94f, h * 0.48f);
                roof.close();
                canvas.drawPath(roof, fill);
            }
            @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
            @Override public int getIntrinsicWidth() { return sizePx; }
            @Override public int getIntrinsicHeight() { return sizePx; }
        };
        d.setBounds(0, 0, sizePx, sizePx);
        return d;
    }

    public static void styleHomeButton(Context ctx, TextView tv, String label) {
        float den = ctx.getResources().getDisplayMetrics().density;
        int iconSz = Math.round(19 * den);
        int padH = Math.round(14 * den);
        int iconPad = Math.round(7 * den);
        int strokeW = Math.max(1, Math.round(1.5f * den));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#12263A"));
        bg.setCornerRadius(12 * den);
        bg.setStroke(strokeW, Color.parseColor("#00D4FF"));

        tv.setText(label);
        tv.setAllCaps(false);
        tv.setTextColor(Color.parseColor("#F2F7FF"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setBackground(bg);
        tv.setPadding(padH, 0, padH, 0);
        tv.setCompoundDrawables(createHomeIcon(iconSz, Color.parseColor("#00D4FF")), null, null, null);
        tv.setCompoundDrawablePadding(iconPad);
    }
}
