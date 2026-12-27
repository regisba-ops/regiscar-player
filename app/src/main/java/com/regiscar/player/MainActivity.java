package com.regiscar.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.audiofx.AudioEffect;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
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
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int BG = Color.parseColor("#0A0E14");
    private static final int CARD = Color.parseColor("#131A24");
    private static final int STROKE = Color.parseColor("#223044");
    private static final int BTN = Color.parseColor("#1B2433");
    private static final int ACCENT = Color.parseColor("#00D4FF");
    private static final int ACCENT2 = Color.parseColor("#FF9500");
    private static final int TEXT1 = Color.WHITE;
    private static final int TEXT2 = Color.parseColor("#8B9BB4");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newFixedThreadPool(3);
    private final Random random = new Random();

    private AudioManager audioManager;
    private UpdateManager updateManager;
    private MediaPlayer mediaPlayer;
    private MediaSession mediaSession;

    private List<MusicScanner.Track> allTracks = new ArrayList<MusicScanner.Track>();
    private List<MusicScanner.FolderGroup> folders = new ArrayList<MusicScanner.FolderGroup>();
    private List<MusicScanner.Track> currentQueue = new ArrayList<MusicScanner.Track>();
    private int currentIndex = -1;
    private String selectedFolderPath = null; // null = All Tracks
    private boolean showFoldersTab = true;
    private boolean shuffleMode = false;
    private boolean repeatOne = false;
    private boolean userSeeking = false;
    private String searchQuery = "";

    // UI refs
    private TextView tvCountBadge, tvTrackTitle, tvTrackArtist, tvTrackFolder, tvTimeCur, tvTimeTotal, tvArtPlaceholder;
    private ImageView ivAlbumArt;
    private SeekBar seekBar;
    private Button btnPlayPause, btnShuffle, btnRepeat, btnTabFolders, btnTabTracks;
    private LinearLayout listContainer;

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer != null && !userSeeking) {
                try {
                    if (mediaPlayer.isPlaying()) {
                        int pos = mediaPlayer.getCurrentPosition();
                        int dur = mediaPlayer.getDuration();
                        if (dur > 0) {
                            seekBar.setMax(dur);
                            seekBar.setProgress(pos);
                            tvTimeCur.setText(MusicScanner.formatTime(pos));
                            tvTimeTotal.setText(MusicScanner.formatTime(dur));
                        }
                    }
                } catch (Exception ignored) {}
            }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        updateManager = new UpdateManager(this);

        setupMediaSession();
        buildUi();
        requestStoragePermissionIfNeeded();
        scanLibraryAsync();
        ui.post(progressTicker);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(progressTicker);
        releasePlayer();
        if (mediaSession != null) {
            try { mediaSession.setActive(false); mediaSession.release(); } catch (Exception ignored) {}
        }
        bg.shutdownNow();
        super.onDestroy();
    }

    private void requestStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                }, 201);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        scanLibraryAsync();
    }

    private void setupMediaSession() {
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                mediaSession = new MediaSession(this, "RegisCarPlayer");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override public void onPlay() { togglePlayPause(); }
                    @Override public void onPause() { togglePlayPause(); }
                    @Override public void onSkipToNext() { playNext(); }
                    @Override public void onSkipToPrevious() { playPrev(); }
                });
                mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
                mediaSession.setActive(true);
            } catch (Exception ignored) {}
        }
    }

    private void switchK4811ToArmAudio() {
        try {
            Intent src = new Intent("com.nwd.action.ACTION_REQUEST_CHANGE_SOURCE");
            src.putExtra("extra_source_id", (byte) 0); // ARM / Android Media
            sendBroadcast(src);
            Intent unmute = new Intent("com.nwd.action.ACTION_SET_MUTE");
            unmute.putExtra("extra_mute", false);
            sendBroadcast(unmute);
            if (audioManager != null) {
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {}
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(10), dp(16), dp(12));

        // 1. TOP BAR
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView brand = new TextView(this);
        brand.setText("REGISCAR PLAYER");
        brand.setTextColor(ACCENT);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        brand.setTypeface(null, Typeface.BOLD);
        top.addView(brand);

        tvCountBadge = makePill("Escaneando músicas...", CARD, TEXT2);
        addMarginStart(tvCountBadge, 10);
        top.addView(tvCountBadge);

        View sp = new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(sp);

        TextView btnRescan = makePill("Atualizar Pastas/USB", CARD, ACCENT);
        btnRescan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scanLibraryAsync(); }
        });
        top.addView(btnRescan);

        TextView btnDsp = makePill("DSP / Equalizador", CARD, ACCENT2);
        addMarginStart(btnDsp, 8);
        btnDsp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDspOrEqualizer(); }
        });
        top.addView(btnDsp);

        TextView btnOta = makePill("Atualizações", Color.parseColor("#162436"), ACCENT);
        addMarginStart(btnOta, 8);
        btnOta.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openUpdatesDialog(); }
        });
        top.addView(btnOta);

        TextView btnHome = makePill("← Launcher", BTN, TEXT1);
        addMarginStart(btnHome, 8);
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

        // 2. MAIN 2-COLUMN CONTENT
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        cLp.topMargin = dp(10);
        cols.setLayoutParams(cLp);

        // --- LEFT COLUMN: NOW PLAYING ---
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        left.setPadding(dp(16), dp(14), dp(16), dp(14));
        left.setBackground(makeRounded(CARD, STROKE, 16, 1));
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.92f));

        FrameLayout artBox = new FrameLayout(this);
        artBox.setLayoutParams(new LinearLayout.LayoutParams(dp(206), dp(206)));
        artBox.setBackground(makeRounded(BG, ACCENT, 18, 2));
        artBox.setPadding(dp(4), dp(4), dp(4), dp(4));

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

        // Seekbar + times
        seekBar = new SeekBar(this);
        seekBar.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                if (fromUser) tvTimeCur.setText(MusicScanner.formatTime(prog));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (mediaPlayer != null) {
                    try { mediaPlayer.seekTo(sb.getProgress()); } catch (Exception ignored) {}
                }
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

        // Large Car Transport Controls
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
        crLp.topMargin = dp(10);
        ctrlRow.setLayoutParams(crLp);

        btnShuffle = makeBtn("Aleat.", BTN, TEXT2);
        btnShuffle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btnShuffle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.8f));
        btnShuffle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                shuffleMode = !shuffleMode;
                btnShuffle.setTextColor(shuffleMode ? BG : TEXT2);
                btnShuffle.setBackground(makeRounded(shuffleMode ? ACCENT2 : BTN, STROKE, 12, 1));
                Toast.makeText(MainActivity.this, shuffleMode ? "Aleatório: LIGADO" : "Aleatório: DESLIGADO", Toast.LENGTH_SHORT).show();
            }
        });
        ctrlRow.addView(btnShuffle);

        Button btnPrev = makeBtn("<<", BTN, TEXT1);
        btnPrev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        pLp.leftMargin = dp(6);
        btnPrev.setLayoutParams(pLp);
        btnPrev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playPrev(); }
        });
        ctrlRow.addView(btnPrev);

        btnPlayPause = makeBtn("▶", ACCENT, BG);
        btnPlayPause.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.3f);
        ppLp.leftMargin = dp(6);
        btnPlayPause.setLayoutParams(ppLp);
        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlayPause(); }
        });
        ctrlRow.addView(btnPlayPause);

        Button btnNext = makeBtn(">>", BTN, TEXT1);
        btnNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        nLp.leftMargin = dp(6);
        btnNext.setLayoutParams(nLp);
        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playNext(); }
        });
        ctrlRow.addView(btnNext);

        btnRepeat = makeBtn("Rep.", BTN, TEXT2);
        btnRepeat.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.8f);
        rLp.leftMargin = dp(6);
        btnRepeat.setLayoutParams(rLp);
        btnRepeat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                repeatOne = !repeatOne;
                btnRepeat.setText(repeatOne ? "Rep. 1" : "Rep.");
                btnRepeat.setTextColor(repeatOne ? BG : TEXT2);
                btnRepeat.setBackground(makeRounded(repeatOne ? ACCENT : BTN, STROKE, 12, 1));
            }
        });
        ctrlRow.addView(btnRepeat);
        left.addView(ctrlRow);

        // Quick Volume Row (K4811 hardware + Android Audio)
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        vrLp.topMargin = dp(10);
        volRow.setLayoutParams(vrLp);

        Button bVolDown = makeBtn("Vol -", BTN, TEXT1);
        bVolDown.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bVolDown.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustK4811Volume(-1); }
        });
        volRow.addView(bVolDown);

        Button bMute = makeBtn("Mudo", BTN, ACCENT2);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        mLp.leftMargin = dp(8);
        bMute.setLayoutParams(mLp);
        bMute.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (audioManager != null) audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
            }
        });
        volRow.addView(bMute);

        Button bVolUp = makeBtn("Vol +", BTN, ACCENT);
        LinearLayout.LayoutParams vuLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        vuLp.leftMargin = dp(8);
        bVolUp.setLayoutParams(vuLp);
        bVolUp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustK4811Volume(1); }
        });
        volRow.addView(bVolUp);
        left.addView(volRow);

        cols.addView(left);

        // --- RIGHT COLUMN: FOLDERS & TRACKS BROWSER ---
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(14), dp(12), dp(14), dp(12));
        right.setBackground(makeRounded(CARD, STROKE, 16, 1));
        LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.18f);
        rtLp.leftMargin = dp(12);
        right.setLayoutParams(rtLp);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        btnTabFolders = makeBtn("Pastas (Pendrive / Memória)", ACCENT, BG);
        btnTabFolders.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        btnTabFolders.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFoldersTab = true; updateListTabs(); renderBrowserList(); }
        });
        tabRow.addView(btnTabFolders);

        btnTabTracks = makeBtn("Todas as Músicas", BTN, TEXT1);
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        ttLp.leftMargin = dp(8);
        btnTabTracks.setLayoutParams(ttLp);
        btnTabTracks.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFoldersTab = false; selectedFolderPath = null; updateListTabs(); renderBrowserList(); }
        });
        tabRow.addView(btnTabTracks);
        right.addView(tabRow);

        EditText etFilter = new EditText(this);
        etFilter.setHint("Filtrar música, artista ou pasta...");
        etFilter.setHintTextColor(TEXT2);
        etFilter.setTextColor(TEXT1);
        etFilter.setSingleLine(true);
        etFilter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        etFilter.setPadding(dp(12), dp(6), dp(12), dp(6));
        etFilter.setBackground(makeRounded(BG, STROKE, 10, 1));
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        fLp.topMargin = dp(8);
        fLp.bottomMargin = dp(8);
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

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listContainer);
        right.addView(sv);

        cols.addView(right);
        root.addView(cols);
        setContentView(root);
    }

    private void updateListTabs() {
        btnTabFolders.setBackground(makeRounded(showFoldersTab ? ACCENT : BTN, STROKE, 10, 1));
        btnTabFolders.setTextColor(showFoldersTab ? BG : TEXT1);
        btnTabTracks.setBackground(makeRounded(!showFoldersTab ? ACCENT : BTN, STROKE, 10, 1));
        btnTabTracks.setTextColor(!showFoldersTab ? BG : TEXT1);
    }

    private void scanLibraryAsync() {
        tvCountBadge.setText("Escaneando músicas e USB...");
        bg.execute(new Runnable() {
            @Override
            public void run() {
                final List<MusicScanner.Track> scanned = MusicScanner.scanAllTracks(MainActivity.this);
                final List<MusicScanner.FolderGroup> grouped = MusicScanner.groupByFolder(scanned);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        allTracks = scanned;
                        folders = grouped;
                        if (currentQueue.isEmpty()) currentQueue = new ArrayList<MusicScanner.Track>(allTracks);
                        tvCountBadge.setText(allTracks.size() + " músicas  •  " + folders.size() + " pasta(s)");
                        if (folders.size() <= 1 && !allTracks.isEmpty()) {
                            showFoldersTab = false;
                            updateListTabs();
                        }
                        renderBrowserList();
                    }
                });
            }
        });
    }

    private void renderBrowserList() {
        if (listContainer == null) return;
        listContainer.removeAllViews();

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
                row.setPadding(dp(12), dp(12), dp(12), dp(12));
                row.setBackground(makeRounded(BG, STROKE, 12, 1));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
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

        // Track list (either selected folder or all tracks)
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

        String curPath = (currentIndex >= 0 && currentIndex < currentQueue.size()) ? currentQueue.get(currentIndex).path : "";
        for (int i = 0; i < source.size(); i++) {
            final MusicScanner.Track tr = source.get(i);
            if (!searchQuery.isEmpty()
                    && !tr.title.toLowerCase(Locale.US).contains(searchQuery)
                    && !tr.artist.toLowerCase(Locale.US).contains(searchQuery)) continue;

            final boolean isPlayingThis = tr.path.equals(curPath);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackground(makeRounded(BG, isPlayingThis ? ACCENT : STROKE, 10, isPlayingThis ? 2 : 1));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);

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
                    currentQueue = new ArrayList<MusicScanner.Track>(source);
                    playTrackAt(idxInSource);
                }
            });
            listContainer.addView(row);
        }
    }

    private void playTrackAt(int idx) {
        if (currentQueue.isEmpty()) {
            Toast.makeText(this, "Nenhuma música disponível para tocar", Toast.LENGTH_SHORT).show();
            return;
        }
        if (idx < 0) idx = currentQueue.size() - 1;
        if (idx >= currentQueue.size()) idx = 0;
        currentIndex = idx;
        final MusicScanner.Track tr = currentQueue.get(currentIndex);

        switchK4811ToArmAudio();
        releasePlayer();
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mediaPlayer.setDataSource(tr.path);
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer mp) {
                    if (repeatOne) playTrackAt(currentIndex);
                    else playNext();
                }
            });
            mediaPlayer.prepare();
            mediaPlayer.start();
            btnPlayPause.setText("⏸");
            int dur = mediaPlayer.getDuration();
            if (dur > 0) {
                tr.durationMs = dur;
                seekBar.setMax(dur);
                tvTimeTotal.setText(MusicScanner.formatTime(dur));
            }
            seekBar.setProgress(0);
            tvTimeCur.setText("0:00");
        } catch (Exception e) {
            Toast.makeText(this, "Erro ao tocar faixa: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }

        tvTrackTitle.setText(tr.title);
        tvTrackArtist.setText(tr.artist);
        tvTrackFolder.setText("Pasta: " + tr.folderName);
        renderBrowserList();

        bg.execute(new Runnable() {
            @Override public void run() {
                MusicScanner.enrichMetadata(tr);
                final Bitmap art = MusicScanner.extractAlbumArt(tr.path, 320);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (currentIndex >= 0 && currentIndex < currentQueue.size()
                                && currentQueue.get(currentIndex).path.equals(tr.path)) {
                            tvTrackTitle.setText(tr.title);
                            tvTrackArtist.setText(tr.artist);
                            if (art != null) {
                                ivAlbumArt.setImageBitmap(art);
                                ivAlbumArt.setVisibility(View.VISIBLE);
                                tvArtPlaceholder.setVisibility(View.GONE);
                            } else {
                                ivAlbumArt.setImageDrawable(null);
                                ivAlbumArt.setVisibility(View.GONE);
                                tvArtPlaceholder.setVisibility(View.VISIBLE);
                            }
                            publishSessionMetadata(tr, art, true);
                        }
                    }
                });
            }
        });
    }

    private void publishSessionMetadata(MusicScanner.Track tr, Bitmap art, boolean playing) {
        if (Build.VERSION.SDK_INT >= 21 && mediaSession != null && tr != null) {
            try {
                MediaMetadata.Builder mb = new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, tr.title)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, tr.artist)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, tr.durationMs);
                if (art != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
                mediaSession.setMetadata(mb.build());

                PlaybackState ps = new PlaybackState.Builder()
                        .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                        .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                                mediaPlayer != null ? mediaPlayer.getCurrentPosition() : 0, 1.0f)
                        .build();
                mediaSession.setPlaybackState(ps);
            } catch (Exception ignored) {}
        }
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) {
            if (!currentQueue.isEmpty()) playTrackAt(Math.max(0, currentIndex));
            else if (!allTracks.isEmpty()) {
                currentQueue = new ArrayList<MusicScanner.Track>(allTracks);
                playTrackAt(0);
            } else {
                Toast.makeText(this, "Adicione músicas MP3 em /sdcard/Music ou Pendrive USB", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        try {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
                btnPlayPause.setText("▶");
                if (currentIndex >= 0 && currentIndex < currentQueue.size()) {
                    publishSessionMetadata(currentQueue.get(currentIndex), null, false);
                }
            } else {
                switchK4811ToArmAudio();
                mediaPlayer.start();
                btnPlayPause.setText("⏸");
                if (currentIndex >= 0 && currentIndex < currentQueue.size()) {
                    publishSessionMetadata(currentQueue.get(currentIndex), null, true);
                }
            }
        } catch (Exception ignored) {}
    }

    private void playNext() {
        if (currentQueue.isEmpty()) return;
        if (shuffleMode && currentQueue.size() > 1) {
            int next = random.nextInt(currentQueue.size());
            if (next == currentIndex) next = (next + 1) % currentQueue.size();
            playTrackAt(next);
        } else {
            playTrackAt(currentIndex + 1);
        }
    }

    private void playPrev() {
        if (currentQueue.isEmpty()) return;
        playTrackAt(currentIndex - 1);
    }

    private void releasePlayer() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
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
        String[] dspPkgs = new String[]{"com.nwd.android.dsp", "com.nwd.dsp", "com.nwd.eq"};
        for (String pkg : dspPkgs) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); return; }
            } catch (Exception ignored) {}
        }
        try {
            Intent eq = new Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
            if (mediaPlayer != null) eq.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, mediaPlayer.getAudioSessionId());
            eq.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
            eq.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC);
            startActivityForResult(eq, 301);
        } catch (Exception e) {
            Toast.makeText(this, "Equalizador DSP não encontrado neste dispositivo", Toast.LENGTH_SHORT).show();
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

    // UI Helpers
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

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
