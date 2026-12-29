package com.regiscar.player;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.audiofx.Visualizer;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

/**
 * Automotive Rainbow Segmented LED Spectrum Equalizer for RegisCar Player.
 * - Attaches directly to MediaPlayer's real AudioSessionId via Android Visualizer FFT
 *   (when RECORD_AUDIO permission is granted), with an organic musical-rhythm spectrum
 *   engine fallback when FFT is unavailable, plus a calm rainbow standby glow when paused.
 */
public class LedEqualizerView extends View {
    private static final int NUM_BARS = 32;
    private static final int NUM_SEGMENTS = 16;

    private final float[] barLevels = new float[NUM_BARS];
    private final float[] targetLevels = new float[NUM_BARS];
    private final float[] peakLevels = new float[NUM_BARS];
    private final float[] fftLevels = new float[NUM_BARS];
    private final int[] barColors = new int[NUM_BARS];
    private final int[] barGlowColors = new int[NUM_BARS];

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimSegPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bgRect = new RectF();
    private final RectF segRect = new RectF();

    private Visualizer visualizer;
    private int boundSessionId = -1;
    private volatile long lastRealFftMs = 0L;
    private boolean playing = false;
    private boolean muted = false;
    private boolean animating = false;
    private float simPhase = 0f;
    private long lastFrameMs = 0L;

    private final Runnable frameTicker = new Runnable() {
        @Override
        public void run() {
            if (!animating) return;
            stepAnimation();
            invalidate();
            postDelayed(this, 33L); // ~30 FPS smooth automotive refresh
        }
    };

    public LedEqualizerView(Context context) {
        super(context);
        bgPaint.setColor(Color.parseColor("#04060A"));
        bgPaint.setStyle(Paint.Style.FILL);

        dimSegPaint.setColor(Color.argb(28, 255, 255, 255));
        dimSegPaint.setStyle(Paint.Style.FILL);

        buildRainbowPalette();
        // Seed gentle initial visual so the first frame already looks vibrant
        for (int i = 0; i < NUM_BARS; i++) {
            float x = (float) i / (NUM_BARS - 1);
            float seed = (float) (0.20 + 0.28 * Math.sin(x * Math.PI) + 0.10 * Math.sin(i * 0.8));
            barLevels[i] = Math.max(0.10f, Math.min(0.60f, seed));
            peakLevels[i] = Math.min(0.75f, barLevels[i] + 0.08f);
        }
    }

    private void buildRainbowPalette() {
        // Vibrant automotive rainbow LED progression:
        // Magenta/Purple -> Indigo -> Blue -> Cyan -> Green -> Lime -> Yellow -> Orange -> Red
        int[] stops = new int[]{
                Color.parseColor("#B517D9"),
                Color.parseColor("#6E28FF"),
                Color.parseColor("#007BFF"),
                Color.parseColor("#00E5FF"),
                Color.parseColor("#00E676"),
                Color.parseColor("#B2FF00"),
                Color.parseColor("#FFEE00"),
                Color.parseColor("#FF8C00"),
                Color.parseColor("#FF1744")
        };
        for (int i = 0; i < NUM_BARS; i++) {
            float t = (float) i / (NUM_BARS - 1);
            float scaled = t * (stops.length - 1);
            int idx = Math.min(stops.length - 2, (int) scaled);
            float frac = scaled - idx;
            int col = lerpColor(stops[idx], stops[idx + 1], frac);
            barColors[i] = col;
            barGlowColors[i] = Color.argb(140, Color.red(col), Color.green(col), Color.blue(col));
        }
    }

    private static int lerpColor(int a, int b, float t) {
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    public void setPlaybackState(boolean isPlaying, boolean isMuted, int audioSessionId) {
        this.playing = isPlaying;
        this.muted = isMuted;
        int targetSession = audioSessionId > 0 ? audioSessionId : 0;
        if (animating && isPlaying && (visualizer == null || boundSessionId != targetSession)) {
            releaseVisualizer();
            tryStartRealVisualizer(targetSession);
        }
    }

    public boolean isReceivingRealFft() {
        return (SystemClock.elapsedRealtime() - lastRealFftMs) < 1400L;
    }

    public void start(int audioSessionId) {
        if (!animating) {
            animating = true;
            lastFrameMs = SystemClock.elapsedRealtime();
            removeCallbacks(frameTicker);
            post(frameTicker);
        }
        int targetSession = audioSessionId > 0 ? audioSessionId : 0;
        if (visualizer == null || boundSessionId != targetSession) {
            releaseVisualizer();
            tryStartRealVisualizer(targetSession);
        }
    }

    public void stop() {
        animating = false;
        removeCallbacks(frameTicker);
        releaseVisualizer();
    }

    public void tryStartRealVisualizer(int audioSessionId) {
        if (visualizer != null) return;
        try {
            if (Build.VERSION.SDK_INT >= 23
                    && getContext().checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            visualizer = new Visualizer(audioSessionId);
            boundSessionId = audioSessionId;
            int[] range = Visualizer.getCaptureSizeRange();
            int capSize = (range != null && range.length >= 2)
                    ? Math.max(range[0], Math.min(256, range[1]))
                    : 128;
            visualizer.setCaptureSize(capSize);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {}

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                    if (fft == null || fft.length < 8) return;
                    int bins = fft.length / 2;
                    float maxVal = 0f;
                    for (int bar = 0; bar < NUM_BARS; bar++) {
                        float ratio0 = (float) Math.pow((double) bar / NUM_BARS, 1.45);
                        float ratio1 = (float) Math.pow((double) (bar + 1) / NUM_BARS, 1.45);
                        int startBin = Math.max(1, Math.min(bins - 1, (int) (ratio0 * (bins - 2)) + 1));
                        int endBin = Math.max(startBin + 1, Math.min(bins, (int) (ratio1 * (bins - 2)) + 2));

                        float sumMag = 0f;
                        int count = 0;
                        for (int k = startBin; k < endBin; k++) {
                            int re = fft[2 * k];
                            int im = (2 * k + 1 < fft.length) ? fft[2 * k + 1] : 0;
                            sumMag += (float) Math.hypot(re, im);
                            count++;
                        }
                        float avg = count > 0 ? (sumMag / count) : 0f;
                        float norm = (float) (Math.log1p(avg * 1.45) / Math.log1p(85.0));
                        norm *= (0.85f + 0.45f * ((float) bar / NUM_BARS));
                        norm = Math.max(0f, Math.min(1f, norm));
                        fftLevels[bar] = norm;
                        if (norm > maxVal) maxVal = norm;
                    }
                    if (maxVal > 0.045f) {
                        lastRealFftMs = SystemClock.elapsedRealtime();
                    }
                }
            }, Math.max(Visualizer.getMaxCaptureRate() / 2, 10000), false, true);
            visualizer.setEnabled(true);
        } catch (Throwable ignored) {
            releaseVisualizer();
        }
    }

    private void releaseVisualizer() {
        if (visualizer != null) {
            try { visualizer.setEnabled(false); } catch (Throwable ignored) {}
            try { visualizer.release(); } catch (Throwable ignored) {}
            visualizer = null;
        }
        boundSessionId = -1;
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    private void stepAnimation() {
        long now = SystemClock.elapsedRealtime();
        float dt = Math.min(0.08f, Math.max(0.016f, (now - lastFrameMs) / 1000f));
        lastFrameMs = now;
        simPhase += dt * (playing ? 5.2f : 1.8f);

        boolean useReal = playing && !muted && isReceivingRealFft();

        float beatPulse = (float) (0.5 + 0.5 * Math.sin(simPhase * 1.95));
        beatPulse = beatPulse * beatPulse;
        float midGroove = (float) (0.5 + 0.5 * Math.sin(simPhase * 1.25 + 1.1));
        float hiShimmer = (float) (0.5 + 0.5 * Math.sin(simPhase * 3.1 + 2.3));

        for (int i = 0; i < NUM_BARS; i++) {
            float x = (float) i / (NUM_BARS - 1);
            if (muted) {
                targetLevels[i] = 0.04f;
            } else if (useReal) {
                targetLevels[i] = Math.max(0.06f, fftLevels[i]);
            } else if (playing) {
                float bassWave = (float) Math.exp(-Math.pow((x - 0.14f) / 0.17f, 2)) * (0.36f + 0.56f * beatPulse);
                float midWave = (float) Math.exp(-Math.pow((x - 0.50f) / 0.24f, 2)) * (0.40f + 0.56f * midGroove);
                float hiWave = (float) Math.exp(-Math.pow((x - 0.84f) / 0.18f, 2)) * (0.26f + 0.48f * hiShimmer);
                float ripple = (float) (0.14 * Math.sin(simPhase * 2.4 + i * 0.68)
                        + 0.10 * Math.cos(simPhase * 3.7 - i * 1.15));
                targetLevels[i] = Math.max(0.08f, Math.min(0.96f, bassWave + midWave + hiWave + ripple));
            } else {
                // Smooth low-energy rainbow standby wave when paused/waiting for track
                float wave1 = (float) (0.22 + 0.16 * Math.sin(simPhase * 1.1 + i * 0.34));
                float wave2 = (float) (0.09 * Math.cos(simPhase * 0.7 - i * 0.22));
                targetLevels[i] = Math.max(0.09f, Math.min(0.46f, wave1 + wave2));
            }

            float cur = barLevels[i];
            float tgt = targetLevels[i];
            if (tgt > cur) {
                barLevels[i] = cur + (tgt - cur) * (playing ? 0.56f : 0.22f);
            } else {
                barLevels[i] = cur + (tgt - cur) * (playing ? 0.22f : 0.14f);
            }

            if (barLevels[i] > peakLevels[i]) {
                peakLevels[i] = barLevels[i];
            } else {
                peakLevels[i] = Math.max(barLevels[i], peakLevels[i] - dt * (playing ? 0.42f : 0.20f));
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        float corner = 12f * density;

        bgRect.set(0f, 0f, w, h);
        canvas.drawRoundRect(bgRect, corner, corner, bgPaint);

        float padX = 8f * density;
        float padBottom = 6f * density;
        float padTop = 6f * density;
        float usableW = w - padX * 2f;
        float usableH = h - padTop - padBottom;
        if (usableW <= 0 || usableH <= 0) return;

        float colStride = usableW / NUM_BARS;
        float colGap = Math.max(1.5f * density, colStride * 0.22f);
        float colW = Math.max(2f, colStride - colGap);

        float segStride = usableH / NUM_SEGMENTS;
        float segGap = Math.max(1.2f * density, segStride * 0.28f);
        float segH = Math.max(1.8f, segStride - segGap);
        float segRadius = Math.min(2f * density, segH * 0.35f);

        for (int i = 0; i < NUM_BARS; i++) {
            float left = padX + i * colStride + colGap * 0.5f;
            float right = left + colW;
            float lvl = barLevels[i];
            int litCount = Math.max(1, Math.round(lvl * NUM_SEGMENTS));
            float topLitY = (h - padBottom) - (litCount * segStride);

            if (lvl > 0.08f) {
                float beamTop = Math.max(padTop, topLitY - usableH * (0.28f + 0.35f * lvl));
                LinearGradient lg = new LinearGradient(
                        left, topLitY + segStride, left, beamTop,
                        barGlowColors[i], Color.TRANSPARENT, Shader.TileMode.CLAMP);
                glowPaint.setShader(lg);
                canvas.drawRect(left - colGap * 0.25f, beamTop, right + colGap * 0.25f, topLitY + segStride, glowPaint);
            }

            segPaint.setColor(barColors[i]);
            for (int s = 0; s < NUM_SEGMENTS; s++) {
                float segBottom = (h - padBottom) - s * segStride;
                float segTop = segBottom - segH;
                segRect.set(left, segTop, right, segBottom);
                if (s < litCount) {
                    canvas.drawRoundRect(segRect, segRadius, segRadius, segPaint);
                } else if (s == Math.min(NUM_SEGMENTS - 1, Math.round(peakLevels[i] * NUM_SEGMENTS)) && peakLevels[i] > 0.10f) {
                    canvas.drawRoundRect(segRect, segRadius, segRadius, segPaint);
                } else {
                    canvas.drawRoundRect(segRect, segRadius, segRadius, dimSegPaint);
                }
            }
        }
    }
}
