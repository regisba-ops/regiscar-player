package com.regiscar.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private int BG = Color.parseColor("#0A0E14");
    private int CARD = Color.parseColor("#131A24");
    private int STROKE = Color.parseColor("#223044");
    private int BTN = Color.parseColor("#1B2433");
    private int ACCENT = Color.parseColor("#00D4FF");
    private int ACCENT2 = Color.parseColor("#FF9500");
    private final int TEXT1 = Color.WHITE;
    private final int TEXT2 = Color.parseColor("#8B9BB4");

    private void loadEcosystemSkinColors() {
        try {
            File f = new File(Environment.getExternalStorageDirectory(), "RegisCar/ecosystem_skin.json");
            if (!f.exists()) return;
            java.io.FileInputStream fis = new java.io.FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int r = fis.read(b);
            fis.close();
            if (r <= 0) return;
            org.json.JSONObject o = new org.json.JSONObject(new String(b, 0, r, "UTF-8"));
            if (o.has("bgHex")) BG = Color.parseColor(o.getString("bgHex"));
            if (o.has("cardHex")) CARD = Color.parseColor(o.getString("cardHex"));
            if (o.has("accentHex")) ACCENT = Color.parseColor(o.getString("accentHex"));
            if (o.has("secondaryHex")) ACCENT2 = Color.parseColor(o.getString("secondaryHex"));
            STROKE = Color.argb(120, Color.red(ACCENT), Color.green(ACCENT), Color.blue(ACCENT));
            BTN = Color.argb(220, Math.min(255, Color.red(CARD) + 12), Math.min(255, Color.green(CARD) + 16), Math.min(255, Color.blue(CARD) + 22));
        } catch (Throwable ignored) {}
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newFixedThreadPool(3);

    private AudioManager audioManager;
    private UpdateManager updateManager;

    private static class VideoItem {
        String name;
        String folder;
        String path;
        long sizeBytes;
    }

    private List<MusicScanner.Track> allTracks = new ArrayList<MusicScanner.Track>();
    private List<MusicScanner.FolderGroup> folders = new ArrayList<MusicScanner.FolderGroup>();
    private List<VideoItem> allVideos = new ArrayList<VideoItem>();
    private String selectedFolderPath = null;
    private int activeBrowserTab = 0; // 0 = Pastas/USB, 1 = Músicas, 2 = Vídeos USB
    private boolean showFoldersTab = true;
    private boolean userSeeking = false;
    private String searchQuery = "";
    private String activeTrackPath = "";
    private volatile boolean isBatchFetchingCovers = false;

    // UI refs
    private TextView tvCountBadge, tvBatchCoversBtn, tvTrackTitle, tvTrackArtist, tvTrackFolder, tvTimeCur, tvTimeTotal, tvArtPlaceholder;
    private ImageView ivAlbumArt;
    private SeekBar seekBar;
    private Button btnPlayPause, btnShuffle, btnRepeat, btnTabFolders, btnTabTracks, btnTabVideos;
    private LinearLayout listContainer;
    private LedEqualizerView ledEqualizerView;
    private TextView tvLedEqStatus;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (PlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                syncUiFromService();
            }
        }
    };

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            PlaybackService svc = PlaybackService.getInstance();
            if (svc != null && !userSeeking) {
                int pos = svc.getCurrentPosition();
                int dur = svc.getDuration();
                if (dur > 0) {
                    seekBar.setMax(dur);
                    seekBar.setProgress(pos);
                    tvTimeCur.setText(MusicScanner.formatTime(pos));
                    tvTimeTotal.setText(MusicScanner.formatTime(dur));
                }
            }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScreenOrientationHelper.applyToActivity(this);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        updateManager = new UpdateManager(this);

        ensureServiceStarted(null);
        buildUi();
        requestStoragePermissionIfNeeded();
        registerReceiver(stateReceiver, new IntentFilter(PlaybackService.ACTION_STATE_CHANGED));
        scanLibraryAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncUiFromService();
        if (ledEqualizerView != null) {
            PlaybackService svc = PlaybackService.getInstance();
            int sid = svc != null ? svc.getAudioSessionId() : 0;
            ledEqualizerView.start(sid);
            ledEqualizerView.setPlaybackState(svc != null && svc.isPlaying(), isMuted, sid);
        }
        ui.removeCallbacks(progressTicker);
        ui.post(progressTicker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (ledEqualizerView != null) ledEqualizerView.stop();
        ui.removeCallbacks(progressTicker);
    }

    private boolean isMuted = false;

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT
                || keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            ensureServiceStarted(PlaybackService.ACTION_NEXT);
            Toast.makeText(this, "Volante: Próxima Faixa ⏭", Toast.LENGTH_SHORT).show();
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS
                || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN
                || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            ensureServiceStarted(PlaybackService.ACTION_PREV);
            Toast.makeText(this, "Volante: Faixa Anterior ⏮", Toast.LENGTH_SHORT).show();
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
            ensureServiceStarted(PlaybackService.ACTION_PLAY_PAUSE);
            Toast.makeText(this, "Volante: Play / Pause", Toast.LENGTH_SHORT).show();
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_VOLUME_MUTE || keyCode == KeyEvent.KEYCODE_MUTE) {
            isMuted = !isMuted;
            updateLedEqualizerStatus();
            try {
                Intent m = new Intent("com.nwd.action.ACTION_SET_MUTE");
                m.putExtra("extra_mute", isMuted);
                sendBroadcast(m);
            } catch (Exception ignored) {}
            if (audioManager != null) {
                try {
                    if (Build.VERSION.SDK_INT >= 23) {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                                isMuted ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
                    } else {
                        audioManager.setStreamMute(AudioManager.STREAM_MUSIC, isMuted);
                    }
                } catch (Exception ignored) {}
            }
            Toast.makeText(this, isMuted ? "Volante: Áudio Silenciado 🔇" : "Volante: Áudio Ativado 🔊", Toast.LENGTH_SHORT).show();
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_HEADSETHOOK || keyCode == KeyEvent.KEYCODE_MENU) {
            // Notify Launcher SWC Mode / return smoothly
            try {
                Intent swc = new Intent("com.regiscar.action.SWC_COMMAND");
                swc.putExtra("cmd", "MODE");
                sendBroadcast(swc);
            } catch (Exception ignored) {}
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (ledEqualizerView != null) ledEqualizerView.stop();
        buildUi();
        syncUiFromService();
        renderBrowserList();
        if (ledEqualizerView != null) {
            PlaybackService svc = PlaybackService.getInstance();
            ledEqualizerView.start(svc != null ? svc.getAudioSessionId() : 0);
        }
    }

    @Override
    protected void onDestroy() {
        if (ledEqualizerView != null) ledEqualizerView.stop();
        try { unregisterReceiver(stateReceiver); } catch (Exception ignored) {}
        bg.shutdownNow();
        // Do NOT stop PlaybackService here so music continues seamlessly in background on RegisCar Launcher!
        super.onDestroy();
    }

    private void ensureServiceStarted(String action) {
        try {
            Intent i = new Intent(this, PlaybackService.class);
            if (action != null) i.setAction(action);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception ignored) {}
    }

    private void requestStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23) {
            List<String> perms = new ArrayList<String>();
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
                perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.RECORD_AUDIO);
            }
            if (!perms.isEmpty()) {
                requestPermissions(perms.toArray(new String[0]), 201);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        scanLibraryAsync();
        updateLedEqualizerStatus();
    }

    private void syncUiFromService() {
        PlaybackService svc = PlaybackService.getInstance();
        if (svc == null) return;

        MusicScanner.Track tr = svc.getCurrentTrack();
        boolean playing = svc.isPlaying();
        btnPlayPause.setText(playing ? "⏸" : "▶");

        boolean shuffle = svc.isShuffleMode();
        btnShuffle.setTextColor(shuffle ? BG : TEXT2);
        btnShuffle.setBackground(makeRounded(shuffle ? ACCENT2 : BTN, STROKE, 12, 1));

        boolean rep = svc.isRepeatOne();
        btnRepeat.setText(rep ? "Rep. 1" : "Rep.");
        btnRepeat.setTextColor(rep ? BG : TEXT2);
        btnRepeat.setBackground(makeRounded(rep ? ACCENT : BTN, STROKE, 12, 1));

        if (tr != null) {
            tvTrackTitle.setText(tr.title);
            tvTrackArtist.setText(tr.artist);
            tvTrackFolder.setText("Pasta: " + tr.folderName);
            Bitmap art = svc.getCurrentArt();
            if (art != null) {
                ivAlbumArt.setImageBitmap(art);
                ivAlbumArt.setVisibility(View.VISIBLE);
                tvArtPlaceholder.setVisibility(View.GONE);
            } else {
                ivAlbumArt.setImageDrawable(null);
                ivAlbumArt.setVisibility(View.GONE);
                tvArtPlaceholder.setVisibility(View.VISIBLE);
            }
            if (!tr.path.equals(activeTrackPath)) {
                activeTrackPath = tr.path;
                renderBrowserList();
            }
        }
        updateLedEqualizerStatus();
    }

    private void updateLedEqualizerStatus() {
        PlaybackService svc = PlaybackService.getInstance();
        boolean playing = svc != null && svc.isPlaying();
        int sid = svc != null ? svc.getAudioSessionId() : 0;
        if (ledEqualizerView != null) {
            ledEqualizerView.setPlaybackState(playing, isMuted, sid);
        }
        if (tvLedEqStatus != null) {
            if (isMuted) {
                tvLedEqStatus.setText("🔇 SILENCIADO");
                tvLedEqStatus.setTextColor(ACCENT2);
            } else if (playing) {
                boolean realFft = ledEqualizerView != null && ledEqualizerView.isReceivingRealFft();
                tvLedEqStatus.setText(realFft ? "● FFT REAL" : "● TOCANDO AO VIVO");
                tvLedEqStatus.setTextColor(Color.parseColor("#2EE59D"));
            } else {
                tvLedEqStatus.setText("○ STANDBY LED");
                tvLedEqStatus.setTextColor(ACCENT);
            }
        }
    }

    private void buildUi() {
        loadEcosystemSkinColors();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(10), dp(16), dp(12));

        // 1. TOP BAR — DRIVE-SAFE 3.0 (3 GIANT 48dp buttons + Grouped "☰ Mais" 2x2 Modal!)
        boolean isPortTop = ScreenOrientationHelper.isPortrait(this);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        TextView brand = new TextView(this);
        brand.setText("REGISCAR PLAYER");
        brand.setTextColor(ACCENT);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortTop ? 16 : 19);
        brand.setTypeface(null, Typeface.BOLD);
        top.addView(brand);

        tvCountBadge = makePill("Escaneando...", CARD, TEXT2);
        addMarginStart(tvCountBadge, 10);
        if (isPortTop) tvCountBadge.setVisibility(View.GONE);
        top.addView(tvCountBadge);

        View sp = new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(sp);

        tvBatchCoversBtn = null;

        Button btnDsp = makeBtn("🎛 DSP / EQ", CARD, ACCENT);
        btnDsp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnDsp.setPadding(dp(14), 0, dp(14), 0);
        btnDsp.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)));
        btnDsp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDspOrEqualizer(); }
        });
        top.addView(btnDsp);

        Button btnMore = makeBtn("☰ Mais", Color.parseColor("#162436"), ACCENT2);
        btnMore.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnMore.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46));
        ml.leftMargin = dp(10);
        btnMore.setLayoutParams(ml);
        btnMore.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openPlayerMoreToolsModal(); }
        });
        top.addView(btnMore);

        Button btnHome = makeBtn("Home", BTN, TEXT1);
        HomeButtonHelper.styleHomeButton(this, btnHome, "Home");
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46));
        hl.leftMargin = dp(10);
        btnHome.setLayoutParams(hl);
        btnHome.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent h = new Intent(Intent.ACTION_MAIN);
                h.addCategory(Intent.CATEGORY_HOME);
                h.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(h);
            }
        });
        top.addView(btnHome);
        root.addView(top);

        // 2. MAIN CONTENT (2 Columns in Landscape; Stacked Now Playing + Browser in Vertical Tesla!)
        boolean isPort = ScreenOrientationHelper.isPortrait(this);
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(isPort ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        cLp.topMargin = dp(10);
        cols.setLayoutParams(cLp);

        // --- LEFT/TOP PANEL: NOW PLAYING ---
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        left.setPadding(dp(16), dp(isPort ? 10 : 14), dp(16), dp(isPort ? 10 : 14));
        left.setBackground(makeRounded(CARD, STROKE, 16, 1));
        left.setLayoutParams(isPort
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.92f));

        FrameLayout artBox = new FrameLayout(this);
        int artSz = dp(isPort ? 160 : 206);
        artBox.setLayoutParams(new LinearLayout.LayoutParams(artSz, artSz));
        artBox.setBackground(makeRounded(BG, ACCENT, 18, 2));
        artBox.setPadding(dp(4), dp(4), dp(4), dp(4));
        artBox.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openOnlineCoverPickerForCurrent(); }
        });

        ivAlbumArt = new ImageView(this);
        ivAlbumArt.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ivAlbumArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artBox.addView(ivAlbumArt);

        tvArtPlaceholder = new TextView(this);
        tvArtPlaceholder.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tvArtPlaceholder.setGravity(Gravity.CENTER);
        tvArtPlaceholder.setText("♫");
        tvArtPlaceholder.setTextColor(ACCENT);
        tvArtPlaceholder.setTextSize(TypedValue.COMPLEX_UNIT_SP, 64);
        artBox.addView(tvArtPlaceholder);
        left.addView(artBox);

        tvTrackTitle = new TextView(this);
        tvTrackTitle.setText("Nenhuma música tocando");
        tvTrackTitle.setTextColor(TEXT1);
        tvTrackTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        tvTrackTitle.setTypeface(null, Typeface.BOLD);
        tvTrackTitle.setGravity(Gravity.CENTER);
        tvTrackTitle.setSingleLine(true);
        tvTrackTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTrackTitle.setPadding(0, dp(12), 0, dp(2));
        left.addView(tvTrackTitle);

        tvTrackArtist = new TextView(this);
        tvTrackArtist.setText("Coloque arquivos MP3 em /sdcard/Music ou Pendrive USB");
        tvTrackArtist.setTextColor(ACCENT);
        tvTrackArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvTrackArtist.setGravity(Gravity.CENTER);
        tvTrackArtist.setSingleLine(true);
        tvTrackArtist.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(tvTrackArtist);

        tvTrackFolder = new TextView(this);
        tvTrackFolder.setText("");
        tvTrackFolder.setTextColor(TEXT2);
        tvTrackFolder.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvTrackFolder.setGravity(Gravity.CENTER);
        tvTrackFolder.setSingleLine(true);
        tvTrackFolder.setPadding(0, dp(2), 0, dp(8));
        left.addView(tvTrackFolder);

        seekBar = new SeekBar(this);
        seekBar.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                if (fromUser) tvTimeCur.setText(MusicScanner.formatTime(prog));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                PlaybackService svc = PlaybackService.getInstance();
                if (svc != null) svc.seekTo(sb.getProgress());
            }
        });
        left.addView(seekBar);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tvTimeCur = new TextView(this);
        tvTimeCur.setText("0:00");
        tvTimeCur.setTextColor(TEXT2);
        tvTimeCur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvTimeCur.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        timeRow.addView(tvTimeCur);

        tvTimeTotal = new TextView(this);
        tvTimeTotal.setText("0:00");
        tvTimeTotal.setTextColor(TEXT2);
        tvTimeTotal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        timeRow.addView(tvTimeTotal);
        left.addView(timeRow);

        // DRIVE-SAFE 2.0 Transport Controls (72dp tall, 10dp dead-zone gaps, bold XL icons!)
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
        crLp.topMargin = dp(12);
        ctrlRow.setLayoutParams(crLp);

        btnShuffle = makeBtn("Aleat.", BTN, TEXT2);
        btnShuffle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btnShuffle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.85f));
        btnShuffle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                PlaybackService svc = PlaybackService.getInstance();
                if (svc != null) {
                    svc.setShuffleMode(!svc.isShuffleMode());
                    syncUiFromService();
                    Toast.makeText(MainActivity.this, svc.isShuffleMode() ? "Aleatório: LIGADO" : "Aleatório: DESLIGADO", Toast.LENGTH_SHORT).show();
                }
            }
        });
        ctrlRow.addView(btnShuffle);

        Button btnPrev = makeBtn("⏮", BTN, TEXT1);
        btnPrev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f);
        pLp.leftMargin = dp(10);
        btnPrev.setLayoutParams(pLp);
        btnPrev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ensureServiceStarted(PlaybackService.ACTION_PREV); }
        });
        ctrlRow.addView(btnPrev);

        btnPlayPause = makeBtn("▶", ACCENT, BG);
        btnPlayPause.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.4f);
        ppLp.leftMargin = dp(10);
        btnPlayPause.setLayoutParams(ppLp);
        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ensureServiceStarted(PlaybackService.ACTION_PLAY_PAUSE); }
        });
        ctrlRow.addView(btnPlayPause);

        Button btnNext = makeBtn("⏭", BTN, TEXT1);
        btnNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f);
        nLp.leftMargin = dp(10);
        btnNext.setLayoutParams(nLp);
        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ensureServiceStarted(PlaybackService.ACTION_NEXT); }
        });
        ctrlRow.addView(btnNext);

        btnRepeat = makeBtn("Rep.", BTN, TEXT2);
        btnRepeat.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.85f);
        rLp.leftMargin = dp(10);
        btnRepeat.setLayoutParams(rLp);
        btnRepeat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                PlaybackService svc = PlaybackService.getInstance();
                if (svc != null) {
                    svc.setRepeatOne(!svc.isRepeatOne());
                    syncUiFromService();
                }
            }
        });
        ctrlRow.addView(btnRepeat);
        left.addView(ctrlRow);

        // DRIVE-SAFE 2.0 Quick Volume Row (58dp tall, 10dp dead-zone gaps!)
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
        vrLp.topMargin = dp(12);
        volRow.setLayoutParams(vrLp);

        Button bVolDown = makeBtn("VOL −", BTN, TEXT1);
        bVolDown.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        bVolDown.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bVolDown.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustK4811Volume(-1); }
        });
        volRow.addView(bVolDown);

        Button bMute = makeBtn("MUDO", BTN, ACCENT2);
        bMute.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        mLp.leftMargin = dp(10);
        bMute.setLayoutParams(mLp);
        bMute.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (audioManager != null) audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
            }
        });
        volRow.addView(bMute);

        Button bVolUp = makeBtn("VOL +", BTN, ACCENT);
        bVolUp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        LinearLayout.LayoutParams vuLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        vuLp.leftMargin = dp(10);
        bVolUp.setLayoutParams(vuLp);
        bVolUp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustK4811Volume(1); }
        });
        volRow.addView(bVolUp);
        left.addView(volRow);

        cols.addView(left);

        // --- RIGHT/BOTTOM PANEL: SPLIT TOP (FOLDERS/TRACKS) + BOTTOM (RAINBOW LED EQUALIZER) ---
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rtLp = isPort
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.18f);
        if (isPort) rtLp.topMargin = dp(10);
        else rtLp.leftMargin = dp(12);
        rightCol.setLayoutParams(rtLp);

        // TOP HALF OF RIGHT PANEL: FOLDERS & TRACKS BROWSER
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(12), dp(10), dp(12), dp(10));
        right.setBackground(makeRounded(CARD, STROKE, 16, 1));
        right.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, isPort ? 1.15f : 1.18f));

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        btnTabFolders = makeBtn("📁 Pastas", ACCENT, BG);
        btnTabFolders.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnTabFolders.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        btnTabFolders.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { activeBrowserTab = 0; showFoldersTab = true; updateListTabs(); renderBrowserList(); }
        });
        tabRow.addView(btnTabFolders);

        btnTabTracks = makeBtn("🎵 Músicas", BTN, TEXT1);
        btnTabTracks.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        ttLp.leftMargin = dp(8);
        btnTabTracks.setLayoutParams(ttLp);
        btnTabTracks.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { activeBrowserTab = 1; showFoldersTab = false; selectedFolderPath = null; updateListTabs(); renderBrowserList(); }
        });
        tabRow.addView(btnTabTracks);

        btnTabVideos = makeBtn("🎬 Vídeos", BTN, TEXT1);
        btnTabVideos.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        tvLp.leftMargin = dp(8);
        btnTabVideos.setLayoutParams(tvLp);
        btnTabVideos.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { activeBrowserTab = 2; showFoldersTab = false; updateListTabs(); renderBrowserList(); }
        });
        tabRow.addView(btnTabVideos);
        right.addView(tabRow);

        EditText etFilter = new EditText(this);
        etFilter.setHint("Filtrar música, artista ou pasta...");
        etFilter.setHintTextColor(TEXT2);
        etFilter.setTextColor(TEXT1);
        etFilter.setSingleLine(true);
        etFilter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        etFilter.setPadding(dp(14), dp(6), dp(14), dp(6));
        etFilter.setBackground(makeRounded(BG, STROKE, 10, 1));
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        fLp.topMargin = dp(8);
        fLp.bottomMargin = dp(6);
        etFilter.setLayoutParams(fLp);
        etFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString().trim().toLowerCase(Locale.US);
                renderBrowserList();
            }
        });
        right.addView(etFilter);

        final ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listContainer);
        right.addView(sv);

        // DRIVE-SAFE 3.0: Giant ▲ Subir / ▼ Descer Page Buttons (52dp!)
        LinearLayout scrollNavRow = new LinearLayout(this);
        scrollNavRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams snLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        snLp.topMargin = dp(8);
        scrollNavRow.setLayoutParams(snLp);

        Button bPageUp = makeBtn("▲ Subir", BTN, TEXT1);
        bPageUp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        bPageUp.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bPageUp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sv.smoothScrollBy(0, -dp(240)); }
        });
        scrollNavRow.addView(bPageUp);

        Button bPageDown = makeBtn("▼ Descer", BTN, ACCENT);
        bPageDown.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams pdLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        pdLp.leftMargin = dp(10);
        bPageDown.setLayoutParams(pdLp);
        bPageDown.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sv.smoothScrollBy(0, dp(240)); }
        });
        scrollNavRow.addView(bPageDown);
        right.addView(scrollNavRow);
        rightCol.addView(right);

        // BOTTOM HALF OF RIGHT PANEL: AUTOMOTIVE RAINBOW LED SPECTRUM EQUALIZER
        LinearLayout ledCard = new LinearLayout(this);
        ledCard.setOrientation(LinearLayout.VERTICAL);
        ledCard.setPadding(dp(10), dp(8), dp(10), dp(10));
        ledCard.setBackground(makeRounded(Color.parseColor("#0B1018"), ACCENT, 16, 1));
        LinearLayout.LayoutParams lcLp = isPort
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170))
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.78f);
        lcLp.topMargin = dp(10);
        ledCard.setLayoutParams(lcLp);

        LinearLayout ledHeader = new LinearLayout(this);
        ledHeader.setOrientation(LinearLayout.HORIZONTAL);
        ledHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lhLp.bottomMargin = dp(6);
        ledHeader.setLayoutParams(lhLp);

        TextView tvLedTitle = new TextView(this);
        tvLedTitle.setText("🌈 EQUALIZADOR LED");
        tvLedTitle.setTextColor(TEXT1);
        tvLedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvLedTitle.setTypeface(null, Typeface.BOLD);
        ledHeader.addView(tvLedTitle);

        tvLedEqStatus = new TextView(this);
        tvLedEqStatus.setText("○ STANDBY LED");
        tvLedEqStatus.setTextColor(ACCENT);
        tvLedEqStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvLedEqStatus.setTypeface(null, Typeface.BOLD);
        tvLedEqStatus.setPadding(dp(10), 0, 0, 0);
        tvLedEqStatus.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ledHeader.addView(tvLedEqStatus);

        TextView btnOpenEq = makePill("🎛 DSP / EQ", BTN, ACCENT);
        btnOpenEq.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btnOpenEq.setPadding(dp(10), dp(3), dp(10), dp(3));
        btnOpenEq.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDspOrEqualizer(); }
        });
        ledHeader.addView(btnOpenEq);
        ledCard.addView(ledHeader);

        ledEqualizerView = new LedEqualizerView(this);
        ledEqualizerView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        ledEqualizerView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDspOrEqualizer(); }
        });
        ledCard.addView(ledEqualizerView);
        rightCol.addView(ledCard);

        cols.addView(rightCol);
        root.addView(cols);
        setContentView(root);
        updateLedEqualizerStatus();
    }

    private void updateListTabs() {
        btnTabFolders.setBackground(makeRounded(activeBrowserTab == 0 ? ACCENT : BTN, STROKE, 10, 1));
        btnTabFolders.setTextColor(activeBrowserTab == 0 ? BG : TEXT1);
        btnTabTracks.setBackground(makeRounded(activeBrowserTab == 1 ? ACCENT : BTN, STROKE, 10, 1));
        btnTabTracks.setTextColor(activeBrowserTab == 1 ? BG : TEXT1);
        if (btnTabVideos != null) {
            btnTabVideos.setBackground(makeRounded(activeBrowserTab == 2 ? ACCENT2 : BTN, STROKE, 10, 1));
            btnTabVideos.setTextColor(activeBrowserTab == 2 ? BG : TEXT1);
        }
    }

    private List<VideoItem> scanAllVideosSync() {
        List<VideoItem> out = new ArrayList<VideoItem>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        java.util.ArrayDeque<File> q = new java.util.ArrayDeque<File>();
        String[] roots = new String[]{
                "/mnt/media_rw", "/storage", "/mnt/usb_storage",
                Environment.getExternalStorageDirectory().getAbsolutePath() + "/Movies",
                Environment.getExternalStorageDirectory().getAbsolutePath() + "/Download",
                Environment.getExternalStorageDirectory().getAbsolutePath() + "/DCIM",
                Environment.getExternalStorageDirectory().getAbsolutePath() + "/RegisCar"
        };
        for (String r : roots) {
            File f = new File(r);
            if (f.exists() && f.isDirectory()) q.add(f);
        }
        int visitedDirs = 0;
        while (!q.isEmpty() && visitedDirs < 600 && out.size() < 400) {
            File dir = q.poll();
            if (dir == null) continue;
            visitedDirs++;
            String dn = dir.getName();
            if (dn.startsWith(".") || "Android".equals(dn) || "emulated".equals(dn) || "self".equals(dn)) {
                if (!"/storage".equals(dir.getAbsolutePath())) continue;
            }
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (f.isDirectory()) {
                    if (!f.getName().startsWith(".") && !"Android".equals(f.getName())) q.add(f);
                } else if (f.isFile() && f.length() > 50_000L) {
                    String low = f.getName().toLowerCase(Locale.US);
                    if (low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".avi")
                            || low.endsWith(".mov") || low.endsWith(".webm") || low.endsWith(".3gp")) {
                        String p = f.getAbsolutePath();
                        if (seen.add(p)) {
                            VideoItem vi = new VideoItem();
                            vi.name = f.getName();
                            vi.folder = dir.getName();
                            vi.path = p;
                            vi.sizeBytes = f.length();
                            out.add(vi);
                        }
                    }
                }
            }
        }
        return out;
    }

    private void openFullscreenVideoPlayer(final List<VideoItem> list, final int startIdx) {
        if (list == null || list.isEmpty()) return;
        // Pause MP3 playback while watching video
        try {
            PlaybackService svc = PlaybackService.getInstance();
            if (svc != null && svc.isPlaying()) svc.togglePlayPause();
        } catch (Throwable ignored) {}

        final int[] idxRef = new int[]{Math.max(0, Math.min(startIdx, list.size() - 1))};
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
            dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        final android.widget.VideoView vv = new android.widget.VideoView(this);
        vv.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        root.addView(vv);

        final LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(16), dp(12));
        bar.setBackground(makeRounded(Color.parseColor("#CC081222"), ACCENT, 16, 1));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        blp.setMargins(dp(16), 0, dp(16), dp(14));
        bar.setLayoutParams(blp);

        final TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setSingleLine(true);
        bar.addView(tvTitle);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams btlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        btlp.topMargin = dp(8);
        btns.setLayoutParams(btlp);

        final Button bPrev = makeBtn("⏮ Anterior", BTN, TEXT1);
        final Button bPlay = makeBtn("⏸ Pausar", ACCENT, BG);
        final Button bNext = makeBtn("⏭ Próximo", BTN, TEXT1);
        final Button bClose = makeBtn("✕ Fechar", Color.parseColor("#991B1B"), Color.WHITE);
        Button[] allB = new Button[]{bPrev, bPlay, bNext, bClose};
        for (int i = 0; i < allB.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            allB[i].setLayoutParams(lp);
            btns.addView(allB[i]);
        }
        bar.addView(btns);
        root.addView(bar);

        final Runnable loadCurrent = new Runnable() {
            @Override public void run() {
                VideoItem vi = list.get(idxRef[0]);
                tvTitle.setText("🎬 " + vi.name + "  (" + (idxRef[0] + 1) + "/" + list.size() + ")");
                vv.setVideoURI(android.net.Uri.fromFile(new File(vi.path)));
                vv.start();
                bPlay.setText("⏸ Pausar");
            }
        };
        bPrev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                idxRef[0] = (idxRef[0] - 1 + list.size()) % list.size();
                loadCurrent.run();
            }
        });
        bNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                idxRef[0] = (idxRef[0] + 1) % list.size();
                loadCurrent.run();
            }
        });
        bPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (vv.isPlaying()) { vv.pause(); bPlay.setText("▶ Continuar"); }
                else { vv.start(); bPlay.setText("⏸ Pausar"); }
            }
        });
        bClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { vv.stopPlayback(); } catch (Throwable ignored) {}
                dlg.dismiss();
            }
        });
        root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });
        vv.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(android.media.MediaPlayer mp) {
                idxRef[0] = (idxRef[0] + 1) % list.size();
                loadCurrent.run();
            }
        });
        dlg.setContentView(root);
        dlg.show();
        loadCurrent.run();
    }

    private void scanLibraryAsync() {
        tvCountBadge.setText("Escaneando músicas e vídeos USB...");
        bg.execute(new Runnable() {
            @Override public void run() {
                final List<MusicScanner.Track> scanned = MusicScanner.scanAllTracks(MainActivity.this);
                final List<MusicScanner.FolderGroup> grouped = MusicScanner.groupByFolder(scanned);
                final List<VideoItem> vids = scanAllVideosSync();
                ui.post(new Runnable() {
                    @Override public void run() {
                        allTracks = scanned;
                        folders = grouped;
                        allVideos = vids;
                        tvCountBadge.setText(allTracks.size() + " músicas • " + allVideos.size() + " vídeo(s) • " + folders.size() + " pasta(s)");
                        if (folders.size() <= 1 && !allTracks.isEmpty() && activeBrowserTab == 0) {
                            activeBrowserTab = 1;
                            showFoldersTab = false;
                            updateListTabs();
                        }
                        renderBrowserList();
                        syncUiFromService();
                    }
                });
            }
        });
    }

    private void renderBrowserList() {
        if (listContainer == null) return;
        listContainer.removeAllViews();

        if (activeBrowserTab == 2) {
            if (allVideos.isEmpty()) {
                TextView emptyV = new TextView(this);
                emptyV.setText("Nenhum vídeo encontrado no pendrive USB ou na memória interna.\n\nColoque arquivos MP4, MKV, AVI ou MOV no pendrive USB ou em /sdcard/Movies ou /sdcard/Download.");
                emptyV.setTextColor(TEXT2);
                emptyV.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                emptyV.setGravity(Gravity.CENTER);
                emptyV.setPadding(dp(16), dp(36), dp(16), dp(16));
                listContainer.addView(emptyV);
                return;
            }
            final List<VideoItem> filtered = new ArrayList<VideoItem>();
            for (VideoItem vi : allVideos) {
                if (!searchQuery.isEmpty()
                        && !vi.name.toLowerCase(Locale.US).contains(searchQuery)
                        && !vi.folder.toLowerCase(Locale.US).contains(searchQuery)) continue;
                filtered.add(vi);
            }
            for (int i = 0; i < filtered.size(); i++) {
                final int vIdx = i;
                final VideoItem vi = filtered.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(14), dp(14), dp(14));
                row.setBackground(makeRounded(BG, STROKE, 14, 1));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                row.setLayoutParams(rlp);

                TextView ic = new TextView(this);
                ic.setText("🎬");
                ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                ic.setPadding(0, 0, dp(10), 0);
                row.addView(ic);

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView t1 = new TextView(this);
                t1.setText(vi.name);
                t1.setTextColor(TEXT1);
                t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                t1.setTypeface(null, Typeface.BOLD);
                t1.setSingleLine(true);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(t1);
                TextView t2 = new TextView(this);
                t2.setText(String.format(Locale.US, "📁 %s  •  %.1f MB", vi.folder, vi.sizeBytes / 1048576.0));
                t2.setTextColor(TEXT2);
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                info.addView(t2);
                row.addView(info);

                TextView playLbl = new TextView(this);
                playLbl.setText("▶ Assistir");
                playLbl.setTextColor(ACCENT2);
                playLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                playLbl.setTypeface(null, Typeface.BOLD);
                row.addView(playLbl);

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { openFullscreenVideoPlayer(filtered, vIdx); }
                });
                listContainer.addView(row);
            }
            return;
        }

        if (allTracks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Nenhuma música encontrada ainda.\n\nColoque arquivos MP3, M4A, FLAC ou WAV em:\n• /sdcard/Music/\n• /sdcard/Download/\n• /sdcard/RegisCar/music/\n• ou conecte um Pendrive USB na central e toque em 'Atualizar Pastas/USB'.");
            empty.setTextColor(TEXT2);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(36), dp(16), dp(16));
            listContainer.addView(empty);
            return;
        }

        if (showFoldersTab && selectedFolderPath == null) {
            for (final MusicScanner.FolderGroup fg : folders) {
                if (!searchQuery.isEmpty() && !fg.name.toLowerCase(Locale.US).contains(searchQuery)) continue;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(16), dp(14), dp(16));
                row.setBackground(makeRounded(BG, STROKE, 14, 1));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(10);
                row.setLayoutParams(rlp);

                TextView ic = new TextView(this);
                ic.setText("📁");
                ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                ic.setPadding(0, 0, dp(10), 0);
                row.addView(ic);

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView t1 = new TextView(this);
                t1.setText(fg.name);
                t1.setTextColor(TEXT1);
                t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                t1.setTypeface(null, Typeface.BOLD);
                info.addView(t1);
                TextView t2 = new TextView(this);
                t2.setText(fg.tracks.size() + " faixa(s)  •  " + fg.path);
                t2.setTextColor(TEXT2);
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                t2.setSingleLine(true);
                t2.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                info.addView(t2);
                row.addView(info);

                TextView arrow = new TextView(this);
                arrow.setText("Abrir →");
                arrow.setTextColor(ACCENT);
                arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                arrow.setTypeface(null, Typeface.BOLD);
                row.addView(arrow);

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        selectedFolderPath = fg.path;
                        renderBrowserList();
                    }
                });
                listContainer.addView(row);
            }
            return;
        }

        final List<MusicScanner.Track> source = new ArrayList<MusicScanner.Track>();
        if (selectedFolderPath != null) {
            Button bBack = makeBtn("← Voltar às Pastas", BTN, ACCENT);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            blp.bottomMargin = dp(8);
            bBack.setLayoutParams(blp);
            bBack.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectedFolderPath = null; renderBrowserList(); }
            });
            listContainer.addView(bBack);

            for (MusicScanner.FolderGroup fg : folders) {
                if (fg.path.equals(selectedFolderPath)) {
                    source.addAll(fg.tracks);
                    break;
                }
            }
        } else {
            source.addAll(allTracks);
        }

        PlaybackService svc = PlaybackService.getInstance();
        String curPath = (svc != null && svc.getCurrentTrack() != null) ? svc.getCurrentTrack().path : "";
        for (int i = 0; i < source.size(); i++) {
            final MusicScanner.Track tr = source.get(i);
            if (!searchQuery.isEmpty()
                    && !tr.title.toLowerCase(Locale.US).contains(searchQuery)
                    && !tr.artist.toLowerCase(Locale.US).contains(searchQuery)) continue;

            final boolean isPlayingThis = tr.path.equals(curPath);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(12), dp(8));
            row.setBackground(makeRounded(BG, isPlayingThis ? ACCENT : STROKE, 10, isPlayingThis ? 2 : 1));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);

            // Cached album art thumbnail (if already downloaded/embedded)
            Bitmap thumb = CoverArtManager.loadCachedCover(tr, 80);
            if (thumb != null) {
                ImageView ivT = new ImageView(this);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(40), dp(40));
                tlp.rightMargin = dp(10);
                ivT.setLayoutParams(tlp);
                ivT.setScaleType(ImageView.ScaleType.CENTER_CROP);
                ivT.setImageBitmap(thumb);
                row.addView(ivT);
            } else {
                TextView ph = new TextView(this);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(40), dp(40));
                tlp.rightMargin = dp(10);
                ph.setLayoutParams(tlp);
                ph.setGravity(Gravity.CENTER);
                ph.setText("♫");
                ph.setTextColor(isPlayingThis ? ACCENT : TEXT2);
                ph.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                ph.setBackground(makeRounded(CARD, STROKE, 8, 1));
                row.addView(ph);
            }

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView t1 = new TextView(this);
            t1.setText((isPlayingThis ? "▶  " : "") + tr.title);
            t1.setTextColor(isPlayingThis ? ACCENT : TEXT1);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t1.setTypeface(null, Typeface.BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText(tr.artist + "  •  " + tr.folderName);
            t2.setTextColor(TEXT2);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t2.setSingleLine(true);
            t2.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(t2);
            row.addView(info);

            TextView td = new TextView(this);
            td.setText(tr.durationMs > 0 ? MusicScanner.formatTime(tr.durationMs) : "");
            td.setTextColor(TEXT2);
            td.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            td.setPadding(dp(8), 0, 0, 0);
            row.addView(td);

            final int idxInSource = i;
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ensureServiceStarted(null);
                    ui.postDelayed(new Runnable() {
                        @Override public void run() {
                            PlaybackService s = PlaybackService.getInstance();
                            if (s != null) s.playQueueAt(source, idxInSource);
                        }
                    }, 80);
                }
            });
            listContainer.addView(row);
        }
    }

    private void openPlayerMoreToolsModal() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(BG);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView ttl = new TextView(this);
        ttl.setText("☰ MAIS FUNÇÕES — REGISCAR PLAYER");
        ttl.setTextColor(ACCENT);
        ttl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        ttl.setTypeface(null, Typeface.BOLD);
        ttl.setPadding(0, 0, 0, dp(12));
        box.addView(ttl);

        final AlertDialog[] dlgRef = new AlertDialog[1];
        final Object[][] actions = new Object[][]{
                {"🔄 Atualizar Pastas / USB", ACCENT, new Runnable() { @Override public void run() { scanLibraryAsync(); } }},
                {isBatchFetchingCovers ? "⏹ Parar Busca de Capas" : "🖼 Baixar Capas Online", ACCENT2, new Runnable() { @Override public void run() { toggleBatchCoverDownload(); } }},
                {"🎨 Trocar Capa da Música Atual", Color.parseColor("#2EE59D"), new Runnable() { @Override public void run() { openOnlineCoverPickerForCurrent(); } }},
                {"⬆ Atualizações (GitHub)", TEXT1, new Runnable() { @Override public void run() { openUpdatesDialog(); } }}
        };

        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74));
            if (r > 0) rlp.topMargin = dp(10);
            row.setLayoutParams(rlp);
            for (int c = 0; c < 2; c++) {
                int idx = r * 2 + c;
                final String lbl = (String) actions[idx][0];
                final int fg = (Integer) actions[idx][1];
                final Runnable act = (Runnable) actions[idx][2];
                Button b = makeBtn(lbl, CARD, fg);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (c > 0) blp.leftMargin = dp(10);
                b.setLayoutParams(blp);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        act.run();
                    }
                });
                row.addView(b);
            }
            box.addView(row);
        }

        dlgRef[0] = new AlertDialog.Builder(this)
                .setView(box)
                .setNegativeButton("Fechar", null)
                .show();
    }

    private void toggleBatchCoverDownload() {
        if (isBatchFetchingCovers) {
            isBatchFetchingCovers = false;
            if (tvBatchCoversBtn != null) tvBatchCoversBtn.setText("Baixar Capas");
            Toast.makeText(this, "Busca prévia de capas interrompida.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (allTracks == null || allTracks.isEmpty()) {
            Toast.makeText(this, "Nenhuma música na lista para buscar capas.", Toast.LENGTH_SHORT).show();
            return;
        }
        isBatchFetchingCovers = true;
        final List<MusicScanner.Track> snapshot = new ArrayList<MusicScanner.Track>(allTracks);
        final int total = snapshot.size();
        if (tvBatchCoversBtn != null) tvBatchCoversBtn.setText("Capas 0/" + total + "...");
        Toast.makeText(this, "Buscando capas de " + total + " música(s) na internet...", Toast.LENGTH_SHORT).show();

        bg.execute(new Runnable() {
            @Override public void run() {
                int fetched = 0;
                int skipped = 0;
                for (int i = 0; i < total && isBatchFetchingCovers; i++) {
                    final int curIdx = i + 1;
                    final MusicScanner.Track tr = snapshot.get(i);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (tvBatchCoversBtn != null) tvBatchCoversBtn.setText("Capas " + curIdx + "/" + total + " (Parar)");
                        }
                    });
                    if (CoverArtManager.hasCachedOrEmbedded(tr)) {
                        skipped++;
                        continue;
                    }
                    MusicScanner.enrichMetadata(tr);
                    Bitmap bmp = CoverArtManager.resolveOrFetchCover(tr, true);
                    if (bmp != null) {
                        fetched++;
                        PlaybackService svc = PlaybackService.getInstance();
                        if (svc != null && svc.getCurrentTrack() != null && svc.getCurrentTrack().path.equals(tr.path)) {
                            svc.updateCurrentTrackArt(tr, bmp);
                        }
                    }
                }
                final int fCount = fetched;
                final int sCount = skipped;
                isBatchFetchingCovers = false;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (tvBatchCoversBtn != null) tvBatchCoversBtn.setText("Baixar Capas");
                        renderBrowserList();
                        syncUiFromService();
                        Toast.makeText(MainActivity.this,
                                "Capas concluídas! Baixadas: " + fCount + " • Já existentes: " + sCount,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void openOnlineCoverPickerForCurrent() {
        PlaybackService svc = PlaybackService.getInstance();
        final MusicScanner.Track tr = (svc != null) ? svc.getCurrentTrack() : null;
        if (tr == null) {
            Toast.makeText(this, "Toque uma música primeiro (ou use 'Baixar Capas' no topo)", Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> qs = CoverArtManager.buildQueriesForTrack(tr);
        String defaultQuery = !qs.isEmpty() ? qs.get(0) : tr.title;
        runOnlineCoverPicker(tr, defaultQuery);
    }

    private void runOnlineCoverPicker(final MusicScanner.Track tr, final String query) {
        Toast.makeText(this, "Buscando capas online para \"" + query + "\"...", Toast.LENGTH_SHORT).show();
        bg.execute(new Runnable() {
            @Override public void run() {
                final List<CoverArtManager.CoverCandidate> cands = CoverArtManager.searchOnlineCandidates(query, 6);
                for (CoverArtManager.CoverCandidate c : cands) {
                    c.preview = CoverArtManager.downloadBitmap(c.imageUrl, 220);
                }
                ui.post(new Runnable() {
                    @Override public void run() { showCoverCandidatesDialog(tr, query, cands); }
                });
            }
        });
    }

    private void showCoverCandidatesDialog(final MusicScanner.Track tr, final String query, List<CoverArtManager.CoverCandidate> cands) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        box.setBackgroundColor(BG);
        sv.addView(box);

        final AlertDialog[] dlgRef = new AlertDialog[1];
        int shown = 0;
        for (final CoverArtManager.CoverCandidate c : cands) {
            if (c.preview == null) continue;
            shown++;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackground(makeRounded(CARD, STROKE, 10, 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            row.setLayoutParams(lp);

            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(72)));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(c.preview);
            row.addView(iv);

            TextView tv = new TextView(this);
            tv.setText(c.label);
            tv.setTextColor(TEXT1);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tv.setPadding(dp(12), 0, 0, 0);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(tv);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    bg.execute(new Runnable() {
                        @Override public void run() {
                            final Bitmap full = CoverArtManager.downloadBitmap(c.imageUrl, 480);
                            final Bitmap chosen = (full != null) ? full : c.preview;
                            PlaybackService svc = PlaybackService.getInstance();
                            if (svc != null) svc.updateCurrentTrackArt(tr, chosen);
                            else CoverArtManager.saveBitmapToCache(tr, chosen);
                            ui.post(new Runnable() {
                                @Override public void run() {
                                    syncUiFromService();
                                    renderBrowserList();
                                    Toast.makeText(MainActivity.this, "Capa aplicada e salva!", Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                    });
                }
            });
            box.addView(row);
        }

        if (shown == 0) {
            TextView emp = new TextView(this);
            emp.setText("Nenhuma capa encontrada para \"" + query + "\". Toque em 'Buscar Outro Nome' abaixo.");
            emp.setTextColor(TEXT2);
            emp.setPadding(dp(8), dp(12), dp(8), dp(12));
            box.addView(emp);
        }

        dlgRef[0] = new AlertDialog.Builder(this)
                .setTitle("Escolher Capa: " + tr.title)
                .setView(sv)
                .setPositiveButton("Buscar Outro Nome", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final EditText et = new EditText(MainActivity.this);
                        et.setHint("Ex: Jorge e Mateus, Queen, Gusttavo Lima...");
                        et.setText(query);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Pesquisar Capa por Artista / Música")
                                .setView(et)
                                .setPositiveButton("Buscar", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d2, int w2) {
                                        String q = et.getText().toString().trim();
                                        if (!q.isEmpty()) runOnlineCoverPicker(tr, q);
                                    }
                                })
                                .setNegativeButton("Cancelar", null)
                                .show();
                    }
                })
                .setNegativeButton("Fechar", null)
                .create();
        dlgRef[0].show();
    }

    private void adjustK4811Volume(int dir) {
        try {
            Intent key = new Intent("com.nwd.action.ACTION_KEY_VALUE");
            key.putExtra("extra_key_type", (byte) 0);
            key.putExtra("extra_key_value", dir > 0 ? (byte) 14 : (byte) 15);
            sendBroadcast(key);
        } catch (Exception ignored) {}
        if (audioManager != null) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        }
    }

    private void openDspOrEqualizer() {
        PlaybackService svc = PlaybackService.getInstance();
        final AudioDspController dsp = (svc != null && svc.getDspController() != null)
                ? svc.getDspController() : new AudioDspController(this);
        if (svc != null && svc.getAudioSessionId() > 0) {
            dsp.attachToSession(svc.getAudioSessionId());
        }

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.setBackgroundColor(BG);
        sv.addView(root);

        // Master header row: Toggle DSP ON/OFF + OEM DSP shortcut
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        final Button bToggle = makeBtn(dsp.isEnabled() ? "● DSP ATIVO" : "○ DSP DESLIGADO",
                dsp.isEnabled() ? Color.parseColor("#2EE59D") : BTN,
                dsp.isEnabled() ? BG : TEXT2);
        bToggle.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1.1f));
        hdr.addView(bToggle);

        Button bOemDsp = makeBtn("DSP Original Central", CARD, ACCENT);
        LinearLayout.LayoutParams oemLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        oemLp.leftMargin = dp(8);
        bOemDsp.setLayoutParams(oemLp);
        bOemDsp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openExternalSystemDsp(); }
        });
        hdr.addView(bOemDsp);
        root.addView(hdr);

        // Automotive Presets Horizontal Row
        TextView lblPre = new TextView(this);
        lblPre.setText("PRESETS AUTOMOTIVOS (1 TOQUE)");
        lblPre.setTextColor(ACCENT);
        lblPre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lblPre.setTypeface(null, Typeface.BOLD);
        lblPre.setPadding(0, dp(12), 0, dp(6));
        root.addView(lblPre);

        android.widget.HorizontalScrollView preScroll = new android.widget.HorizontalScrollView(this);
        preScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout preRow = new LinearLayout(this);
        preRow.setOrientation(LinearLayout.HORIZONTAL);
        preScroll.addView(preRow);
        root.addView(preScroll);

        // 5-Band Equalizer Sliders Container
        TextView lblBands = new TextView(this);
        lblBands.setText("EQUALIZADOR 5 BANDAS (-12 dB a +12 dB)");
        lblBands.setTextColor(ACCENT);
        lblBands.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lblBands.setTypeface(null, Typeface.BOLD);
        lblBands.setPadding(0, dp(12), 0, dp(6));
        root.addView(lblBands);

        final SeekBar[] bandBars = new SeekBar[5];
        final TextView[] bandVals = new TextView[5];
        for (int i = 0; i < 5; i++) {
            final int bIdx = i;
            LinearLayout bRow = new LinearLayout(this);
            bRow.setOrientation(LinearLayout.HORIZONTAL);
            bRow.setGravity(Gravity.CENTER_VERTICAL);
            bRow.setPadding(dp(8), dp(4), dp(8), dp(4));
            bRow.setBackground(makeRounded(CARD, STROKE, 10, 1));
            LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            brlp.bottomMargin = dp(6);
            bRow.setLayoutParams(brlp);

            TextView tvFreq = new TextView(this);
            tvFreq.setText(dsp.getBandFreqLabel(i));
            tvFreq.setTextColor(TEXT1);
            tvFreq.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            tvFreq.setTypeface(null, Typeface.BOLD);
            tvFreq.setLayoutParams(new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
            bRow.addView(tvFreq);

            SeekBar sb = new SeekBar(this);
            sb.setMax(24); // 0..24 -> -12..+12 dB
            sb.setProgress(dsp.getBandDb(i) + 12);
            sb.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            bRow.addView(sb);
            bandBars[i] = sb;

            final TextView tvDb = new TextView(this);
            int curDb = dsp.getBandDb(i);
            tvDb.setText((curDb > 0 ? "+" : "") + curDb + " dB");
            tvDb.setTextColor(curDb >= 0 ? ACCENT : ACCENT2);
            tvDb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            tvDb.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvDb.setGravity(Gravity.END);
            tvDb.setLayoutParams(new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
            bRow.addView(tvDb);
            bandVals[i] = tvDb;

            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int db = progress - 12;
                    tvDb.setText((db > 0 ? "+" : "") + db + " dB");
                    tvDb.setTextColor(db >= 0 ? ACCENT : ACCENT2);
                    if (fromUser) {
                        dsp.setBandDb(bIdx, db);
                        bToggle.setText("● DSP ATIVO");
                        bToggle.setTextColor(BG);
                        bToggle.setBackground(makeRounded(Color.parseColor("#2EE59D"), STROKE, 12, 1));
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            root.addView(bRow);
        }

        // BassBoost + Surround 3D Virtualizer
        TextView lblFx = new TextView(this);
        lblFx.setText("REFORÇO DE GRAVES (BASS BOOST) & SURROUND 3D");
        lblFx.setTextColor(Color.parseColor("#2EE59D"));
        lblFx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lblFx.setTypeface(null, Typeface.BOLD);
        lblFx.setPadding(0, dp(10), 0, dp(6));
        root.addView(lblFx);

        final TextView tvBassVal = new TextView(this);
        final SeekBar sbBass = new SeekBar(this);
        root.addView(buildEffectSliderRow("Graves+", dsp.getBassPct(), sbBass, tvBassVal, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                tvBassVal.setText(p + "%");
                if (fromUser) dsp.setBassPct(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        }));

        final TextView tvVirtVal = new TextView(this);
        final SeekBar sbVirt = new SeekBar(this);
        root.addView(buildEffectSliderRow("3D Surround", dsp.getVirtualizerPct(), sbVirt, tvVirtVal, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                tvVirtVal.setText(p + "%");
                if (fromUser) dsp.setVirtualizerPct(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        }));

        final Runnable refreshPresetChips = new Runnable() {
            @Override public void run() {
                preRow.removeAllViews();
                String curId = dsp.getPresetId();
                for (int i = 0; i < AudioDspController.PRESETS.length; i++) {
                    final AudioDspController.DspPreset pr = AudioDspController.PRESETS[i];
                    boolean sel = pr.id.equals(curId);
                    Button b = makeBtn(pr.label, sel ? ACCENT : CARD, sel ? BG : TEXT1);
                    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    b.setPadding(dp(12), dp(4), dp(12), dp(4));
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
                    if (i > 0) plp.leftMargin = dp(6);
                    b.setLayoutParams(plp);
                    b.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            dsp.applyPreset(pr);
                            for (int k = 0; k < 5; k++) {
                                bandBars[k].setProgress(dsp.getBandDb(k) + 12);
                            }
                            sbBass.setProgress(dsp.getBassPct());
                            sbVirt.setProgress(dsp.getVirtualizerPct());
                            bToggle.setText("● DSP ATIVO");
                            bToggle.setTextColor(BG);
                            bToggle.setBackground(makeRounded(Color.parseColor("#2EE59D"), STROKE, 12, 1));
                            Toast.makeText(MainActivity.this, "Preset aplicado: " + pr.label, Toast.LENGTH_SHORT).show();
                            preRow.post(new Runnable() {
                                @Override public void run() {
                                    // Re-highlight active preset
                                    for (int j = 0; j < preRow.getChildCount(); j++) {
                                        View ch = preRow.getChildAt(j);
                                        if (ch instanceof Button) {
                                            boolean isMe = AudioDspController.PRESETS[j].id.equals(dsp.getPresetId());
                                            ((Button) ch).setTextColor(isMe ? BG : TEXT1);
                                            ch.setBackground(makeRounded(isMe ? ACCENT : CARD, STROKE, 12, 1));
                                        }
                                    }
                                }
                            });
                        }
                    });
                    preRow.addView(b);
                }
            }
        };
        refreshPresetChips.run();

        bToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !dsp.isEnabled();
                dsp.setEnabled(next);
                bToggle.setText(next ? "● DSP ATIVO" : "○ DSP DESLIGADO");
                bToggle.setTextColor(next ? BG : TEXT2);
                bToggle.setBackground(makeRounded(next ? Color.parseColor("#2EE59D") : BTN, STROKE, 12, 1));
            }
        });

        new AlertDialog.Builder(this)
                .setTitle("🎛 Equalizador DSP Automotivo — RegisCar Player")
                .setView(sv)
                .setPositiveButton("Concluir", null)
                .show();
    }

    private LinearLayout buildEffectSliderRow(String label, int initPct, SeekBar sb, TextView tvVal, SeekBar.OnSeekBarChangeListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(4), dp(8), dp(4));
        row.setBackground(makeRounded(CARD, STROKE, 10, 1));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        rlp.bottomMargin = dp(6);
        row.setLayoutParams(rlp);

        TextView tvL = new TextView(this);
        tvL.setText(label);
        tvL.setTextColor(TEXT1);
        tvL.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvL.setTypeface(null, Typeface.BOLD);
        tvL.setLayoutParams(new LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(tvL);

        sb.setMax(100);
        sb.setProgress(initPct);
        sb.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sb.setOnSeekBarChangeListener(l);
        row.addView(sb);

        tvVal.setText(initPct + "%");
        tvVal.setTextColor(Color.parseColor("#2EE59D"));
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvVal.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvVal.setGravity(Gravity.END);
        tvVal.setLayoutParams(new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(tvVal);
        return row;
    }

    private void openExternalSystemDsp() {
        String[] dspPkgs = new String[]{"com.nwd.android.dsp", "com.nwd.dsp", "com.nwd.eq"};
        for (String pkg : dspPkgs) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); return; }
            } catch (Exception ignored) {}
        }
        try {
            Intent eq = new Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
            PlaybackService svc = PlaybackService.getInstance();
            if (svc != null && svc.getAudioSessionId() != 0) eq.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, svc.getAudioSessionId());
            eq.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
            eq.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC);
            startActivityForResult(eq, 301);
        } catch (Exception e) {
            Toast.makeText(this, "DSP nativo externo não instalado — use o Equalizador integrado acima!", Toast.LENGTH_LONG).show();
        }
    }

    private void openUpdatesDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.setBackgroundColor(BG);
        sv.addView(root);

        final TextView tvStatus = new TextView(this);
        tvStatus.setText("Versão instalada: v" + updateManager.getInstalledVersionName()
                + "  •  Consultando github.com/" + UpdateManager.REPO + "...");
        tvStatus.setTextColor(ACCENT);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvStatus.setPadding(0, 0, 0, dp(8));
        root.addView(tvStatus);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(View.GONE);
        root.addView(pb);

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        root.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("Atualizações do RegisCar Player (GitHub)")
                .setView(sv)
                .setNegativeButton("Fechar", null)
                .show();

        bg.execute(new Runnable() {
            @Override public void run() {
                final List<UpdateManager.ReleaseInfo> rels = updateManager.fetchReleases();
                final String err = updateManager.getLastError();
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (!err.isEmpty()) { tvStatus.setText(err); tvStatus.setTextColor(Color.parseColor("#FF7043")); return; }
                        if (rels.isEmpty()) { tvStatus.setText("Nenhuma versão encontrada."); return; }
                        tvStatus.setText("Versão instalada: v" + updateManager.getInstalledVersionName() + " • " + rels.size() + " versão(ões):");
                        box.removeAllViews();
                        for (final UpdateManager.ReleaseInfo rel : rels) {
                            boolean newer = rel.compareToInstalled > 0;
                            boolean cur = rel.compareToInstalled == 0;
                            LinearLayout card = new LinearLayout(MainActivity.this);
                            card.setOrientation(LinearLayout.VERTICAL);
                            card.setPadding(dp(12), dp(10), dp(12), dp(10));
                            card.setBackground(makeRounded(CARD, newer ? Color.parseColor("#2EE59D") : (cur ? ACCENT : STROKE), 12, 1));
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            lp.bottomMargin = dp(8);
                            card.setLayoutParams(lp);

                            TextView t = new TextView(MainActivity.this);
                            t.setText(rel.tagName + " — " + rel.title + (newer ? " [NOVA]" : (cur ? " [INSTALADA]" : " [ANTERIOR]")));
                            t.setTextColor(newer ? Color.parseColor("#2EE59D") : TEXT1);
                            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                            t.setTypeface(null, Typeface.BOLD);
                            card.addView(t);

                            Button b = makeBtn(newer ? "Baixar e Atualizar" : (cur ? "Reinstalar" : "Voltar p/ " + rel.tagName),
                                    newer ? Color.parseColor("#2EE59D") : BTN, newer ? BG : TEXT1);
                            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
                            blp.topMargin = dp(6);
                            b.setLayoutParams(blp);
                            b.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    pb.setVisibility(View.VISIBLE);
                                    bg.execute(new Runnable() {
                                        @Override public void run() {
                                            final File apk = updateManager.downloadApk(rel, new UpdateManager.DownloadProgressListener() {
                                                @Override public void onProgress(final int pct, long dl, long tot) {
                                                    ui.post(new Runnable() { @Override public void run() { if (pct >= 0) pb.setProgress(pct); } });
                                                }
                                            });
                                            ui.post(new Runnable() {
                                                @Override public void run() {
                                                    pb.setVisibility(View.GONE);
                                                    if (apk == null) { Toast.makeText(MainActivity.this, "Erro: " + updateManager.getLastError(), Toast.LENGTH_LONG).show(); return; }
                                                    if (!updateManager.canInstallPackages(MainActivity.this)) updateManager.openUnknownSourcesSettings(MainActivity.this);
                                                    else updateManager.launchApkInstaller(MainActivity.this, apk);
                                                }
                                            });
                                        }
                                    });
                                }
                            });
                            card.addView(b);
                            box.addView(card);
                        }
                    }
                });
            }
        });
    }

    private TextView makePill(String txt, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        tv.setBackground(makeRounded(bg, STROKE, 14, 1));
        return tv;
    }

    private Button makeBtn(String txt, int bg, int fg) {
        Button b = new Button(this);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(makeRounded(bg, STROKE, 12, 1));
        return b;
    }

    private GradientDrawable makeRounded(int fill, int stroke, int rDp, int sDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(rDp));
        gd.setStroke(dp(sDp), stroke);
        return gd;
    }

    private void addMarginStart(View v, int dpVal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(dpVal);
        v.setLayoutParams(lp);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_MODERATE) {
            CoverArtManager.clearMemoryCache();
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        CoverArtManager.clearMemoryCache();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
