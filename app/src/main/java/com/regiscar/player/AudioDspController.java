package com.regiscar.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;

/**
 * Real Automotive 5-Band DSP Equalizer + BassBoost + 3D Surround Virtualizer
 * attached directly to PlaybackService's MediaPlayer audio session.
 */
public class AudioDspController {

    public static class DspPreset {
        public final String id;
        public final String label;
        public final int[] bandsDb; // 5 bands in dB (-12..+12)
        public final int bassPct;   // 0..100
        public final int virtPct;   // 0..100

        public DspPreset(String id, String label, int[] bandsDb, int bassPct, int virtPct) {
            this.id = id;
            this.label = label;
            this.bandsDb = bandsDb;
            this.bassPct = bassPct;
            this.virtPct = virtPct;
        }
    }

    public static final String[] DEFAULT_FREQ_LABELS = new String[]{
            "60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz"
    };

    public static final DspPreset[] PRESETS = new DspPreset[]{
            new DspPreset("flat", "Flat", new int[]{0, 0, 0, 0, 0}, 0, 0),
            new DspPreset("bass", "Graves +", new int[]{8, 5, 0, 1, 3}, 75, 25),
            new DspPreset("sertanejo", "Sertanejo", new int[]{4, 2, 3, 4, 2}, 45, 30),
            new DspPreset("rock", "Rock", new int[]{6, 2, -1, 4, 6}, 50, 35),
            new DspPreset("eletronica", "Eletrônica", new int[]{8, 4, 0, 3, 7}, 80, 50),
            new DspPreset("pop", "Pop", new int[]{3, 4, 2, 3, 4}, 35, 30),
            new DspPreset("voz", "Voz / Podcast", new int[]{-3, 1, 6, 5, 1}, 0, 10)
    };

    private static final String PREFS = "regiscar_player_dsp_prefs";
    private final SharedPreferences prefs;

    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private int attachedSessionId = 0;

    private boolean enabled;
    private String presetId;
    private final int[] bandDb = new int[5];
    private int bassPct;
    private int virtPct;

    public AudioDspController(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadPrefs();
    }

    private void loadPrefs() {
        enabled = prefs.getBoolean("dsp_enabled", true);
        presetId = prefs.getString("dsp_preset", "bass");
        for (int i = 0; i < 5; i++) {
            bandDb[i] = clamp(prefs.getInt("dsp_band_" + i, PRESETS[1].bandsDb[i]), -12, 12);
        }
        bassPct = clamp(prefs.getInt("dsp_bass_pct", PRESETS[1].bassPct), 0, 100);
        virtPct = clamp(prefs.getInt("dsp_virt_pct", PRESETS[1].virtPct), 0, 100);
    }

    private void savePrefs() {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putBoolean("dsp_enabled", enabled);
        ed.putString("dsp_preset", presetId);
        for (int i = 0; i < 5; i++) ed.putInt("dsp_band_" + i, bandDb[i]);
        ed.putInt("dsp_bass_pct", bassPct);
        ed.putInt("dsp_virt_pct", virtPct);
        ed.apply();
    }

    public synchronized void attachToSession(int sessionId) {
        if (sessionId <= 0) return;
        if (sessionId == attachedSessionId && equalizer != null) {
            applyAllEffects();
            return;
        }
        releaseEffectsOnly();
        attachedSessionId = sessionId;
        try {
            equalizer = new Equalizer(0, sessionId);
        } catch (Throwable ignored) {
            equalizer = null;
        }
        try {
            bassBoost = new BassBoost(0, sessionId);
        } catch (Throwable ignored) {
            bassBoost = null;
        }
        try {
            virtualizer = new Virtualizer(0, sessionId);
        } catch (Throwable ignored) {
            virtualizer = null;
        }
        applyAllEffects();
    }

    public synchronized void release() {
        releaseEffectsOnly();
        attachedSessionId = 0;
    }

    private void releaseEffectsOnly() {
        if (equalizer != null) {
            try { equalizer.release(); } catch (Throwable ignored) {}
            equalizer = null;
        }
        if (bassBoost != null) {
            try { bassBoost.release(); } catch (Throwable ignored) {}
            bassBoost = null;
        }
        if (virtualizer != null) {
            try { virtualizer.release(); } catch (Throwable ignored) {}
            virtualizer = null;
        }
    }

    public boolean isEnabled() { return enabled; }
    public String getPresetId() { return presetId; }
    public int getBandDb(int idx) { return (idx >= 0 && idx < 5) ? bandDb[idx] : 0; }
    public int getBassPct() { return bassPct; }
    public int getVirtualizerPct() { return virtPct; }

    public String getBandFreqLabel(int idx) {
        if (equalizer != null) {
            try {
                short num = equalizer.getNumberOfBands();
                if (idx >= 0 && idx < num) {
                    int hz = equalizer.getCenterFreq((short) idx) / 1000;
                    if (hz >= 1000) return String.format(java.util.Locale.US, "%.1f kHz", hz / 1000f);
                    return hz + " Hz";
                }
            } catch (Throwable ignored) {}
        }
        return (idx >= 0 && idx < DEFAULT_FREQ_LABELS.length) ? DEFAULT_FREQ_LABELS[idx] : ("B" + (idx + 1));
    }

    public synchronized void setEnabled(boolean on) {
        this.enabled = on;
        savePrefs();
        applyAllEffects();
    }

    public synchronized void applyPreset(DspPreset p) {
        if (p == null) return;
        this.enabled = true;
        this.presetId = p.id;
        for (int i = 0; i < 5; i++) this.bandDb[i] = clamp(p.bandsDb[i], -12, 12);
        this.bassPct = clamp(p.bassPct, 0, 100);
        this.virtPct = clamp(p.virtPct, 0, 100);
        savePrefs();
        applyAllEffects();
    }

    public synchronized void setBandDb(int idx, int db) {
        if (idx < 0 || idx >= 5) return;
        this.enabled = true;
        this.presetId = "custom";
        this.bandDb[idx] = clamp(db, -12, 12);
        savePrefs();
        applyAllEffects();
    }

    public synchronized void setBassPct(int pct) {
        this.enabled = true;
        this.presetId = "custom";
        this.bassPct = clamp(pct, 0, 100);
        savePrefs();
        applyAllEffects();
    }

    public synchronized void setVirtualizerPct(int pct) {
        this.enabled = true;
        this.presetId = "custom";
        this.virtPct = clamp(pct, 0, 100);
        savePrefs();
        applyAllEffects();
    }

    private void applyAllEffects() {
        if (equalizer != null) {
            try {
                equalizer.setEnabled(enabled);
                short numBands = equalizer.getNumberOfBands();
                short[] range = equalizer.getBandLevelRange(); // millibels, e.g. [-1500, +1500]
                short minMb = range != null && range.length >= 2 ? range[0] : -1200;
                short maxMb = range != null && range.length >= 2 ? range[1] : 1200;
                int count = Math.min(5, numBands);
                for (int i = 0; i < count; i++) {
                    int targetMb = bandDb[i] * 100;
                    short clamped = (short) Math.max(minMb, Math.min(maxMb, targetMb));
                    equalizer.setBandLevel((short) i, clamped);
                }
            } catch (Throwable ignored) {}
        }
        if (bassBoost != null) {
            try {
                bassBoost.setEnabled(enabled && bassPct > 0);
                if (bassBoost.getStrengthSupported()) {
                    short str = (short) Math.max(0, Math.min(1000, bassPct * 10));
                    bassBoost.setStrength(str);
                }
            } catch (Throwable ignored) {}
        }
        if (virtualizer != null) {
            try {
                virtualizer.setEnabled(enabled && virtPct > 0);
                if (virtualizer.getStrengthSupported()) {
                    short str = (short) Math.max(0, Math.min(1000, virtPct * 10));
                    virtualizer.setStrength(str);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
