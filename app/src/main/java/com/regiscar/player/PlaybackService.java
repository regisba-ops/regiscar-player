package com.regiscar.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.view.KeyEvent;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlaybackService extends Service {
    public static final String ACTION_PLAY_PAUSE = "com.regiscar.player.ACTION_PLAY_PAUSE";
    public static final String ACTION_PLAY = "com.regiscar.player.ACTION_PLAY";
    public static final String ACTION_PAUSE = "com.regiscar.player.ACTION_PAUSE";
    public static final String ACTION_NEXT = "com.regiscar.player.ACTION_NEXT";
    public static final String ACTION_PREV = "com.regiscar.player.ACTION_PREV";
    public static final String ACTION_REQUEST_STATE = "com.regiscar.player.ACTION_REQUEST_STATE";
    public static final String ACTION_STATE_CHANGED = "com.regiscar.player.STATE_CHANGED";

    private static final String CHANNEL_ID = "regiscar_player_ch";
    private static final int NOTIF_ID = 7401;

    private static PlaybackService instance;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Random random = new Random();

    private AudioManager audioManager;
    private MediaPlayer mediaPlayer;
    private MediaSession mediaSession;
    private AudioDspController dspController;

    private List<MusicScanner.Track> queue = new ArrayList<MusicScanner.Track>();
    private int currentIndex = -1;
    private boolean shuffleMode = false;
    private boolean repeatOne = false;
    private Bitmap currentArt = null;
    private boolean currentHasArt = false;
    private volatile boolean isScanningQueue = false;
    private static final String PREFS_LAST = "regiscar_player_last";
    private static final String KEY_LAST_PATH = "last_track_path";

    public static PlaybackService getInstance() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        dspController = new AudioDspController(this);
        createNotificationChannel();
        setupMediaSession();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundSafe();
        String act = intent != null ? intent.getAction() : null;
        if (ACTION_PLAY_PAUSE.equals(act)) {
            togglePlayPause();
        } else if (ACTION_PLAY.equals(act)) {
            if (!isPlaying()) togglePlayPause();
        } else if (ACTION_PAUSE.equals(act)) {
            if (isPlaying()) togglePlayPause();
        } else if (ACTION_NEXT.equals(act)) {
            playNext();
        } else if (ACTION_PREV.equals(act)) {
            playPrev();
        } else if (ACTION_REQUEST_STATE.equals(act)) {
            broadcastState();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (dspController != null) dspController.release();
        releasePlayer();
        if (mediaSession != null) {
            try { mediaSession.setActive(false); mediaSession.release(); } catch (Exception ignored) {}
        }
        bg.shutdownNow();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "RegisCar Player", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void startForegroundSafe() {
        try {
            MusicScanner.Track tr = getCurrentTrack();
            String title = tr != null ? tr.title : "RegisCar Player";
            String sub = tr != null ? (tr.artist + " • " + (isPlaying() ? "Tocando" : "Pausado")) : "Pronto para reproduzir";

            Intent open = new Intent(this, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);

            Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            b.setContentTitle(title)
                    .setContentText(sub)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentIntent(pi)
                    .setOngoing(isPlaying());
            startForeground(NOTIF_ID, b.build());
        } catch (Exception ignored) {}
    }

    private void setupMediaSession() {
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                mediaSession = new MediaSession(this, "RegisCarPlayer");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override public void onPlay() { if (!isPlaying()) togglePlayPause(); }
                    @Override public void onPause() { if (isPlaying()) togglePlayPause(); }
                    @Override public void onStop() { if (isPlaying()) togglePlayPause(); }
                    @Override public void onSkipToNext() { playNext(); }
                    @Override public void onSkipToPrevious() { playPrev(); }
                    @Override
                    public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                        if (mediaButtonIntent != null) {
                            KeyEvent ke = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                            if (ke != null && ke.getAction() == KeyEvent.ACTION_DOWN) {
                                int code = ke.getKeyCode();
                                if (code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_CHANNEL_UP) {
                                    playNext(); return true;
                                } else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                                    playPrev(); return true;
                                } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                                    togglePlayPause(); return true;
                                } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
                                    if (!isPlaying()) togglePlayPause(); return true;
                                } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE || code == KeyEvent.KEYCODE_MEDIA_STOP) {
                                    if (isPlaying()) togglePlayPause(); return true;
                                }
                            }
                        }
                        return super.onMediaButtonEvent(mediaButtonIntent);
                    }
                });
                mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
                mediaSession.setActive(true);
            } catch (Exception ignored) {}
        }
    }

    private void switchK4811ToArmAudio() {
        try {
            Intent src = new Intent("com.nwd.action.ACTION_REQUEST_CHANGE_SOURCE");
            src.putExtra("extra_source_id", (byte) 0);
            sendBroadcast(src);
            Intent unmute = new Intent("com.nwd.action.ACTION_SET_MUTE");
            unmute.putExtra("extra_mute", false);
            sendBroadcast(unmute);
            if (audioManager != null) {
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {}
    }

    public void playQueueAt(List<MusicScanner.Track> newQueue, int index) {
        if (newQueue != null && !newQueue.isEmpty()) {
            this.queue = new ArrayList<MusicScanner.Track>(newQueue);
        }
        playIndex(index);
    }

    private void saveLastTrackPath(String path) {
        if (path == null || path.isEmpty()) return;
        try {
            getSharedPreferences(PREFS_LAST, MODE_PRIVATE).edit().putString(KEY_LAST_PATH, path).apply();
        } catch (Throwable ignored) {}
    }

    private String getSavedLastTrackPath() {
        try {
            return getSharedPreferences(PREFS_LAST, MODE_PRIVATE).getString(KEY_LAST_PATH, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isAudioFileName(String name) {
        if (name == null) return false;
        String low = name.toLowerCase(java.util.Locale.US);
        return low.endsWith(".mp3") || low.endsWith(".m4a") || low.endsWith(".flac")
                || low.endsWith(".wav") || low.endsWith(".ogg") || low.endsWith(".aac");
    }

    private List<MusicScanner.Track> loadFolderTracksFast(File dir) {
        List<MusicScanner.Track> list = new ArrayList<MusicScanner.Track>();
        if (dir == null || !dir.isDirectory()) return list;
        File[] files = dir.listFiles();
        if (files == null) return list;
        java.util.Arrays.sort(files);
        for (File f : files) {
            if (f != null && f.isFile() && isAudioFileName(f.getName())) {
                MusicScanner.Track t = new MusicScanner.Track();
                t.path = f.getAbsolutePath();
                String nm = f.getName();
                int dot = nm.lastIndexOf('.');
                t.title = (dot > 0) ? nm.substring(0, dot) : nm;
                t.artist = "Artista Desconhecido";
                t.album = dir.getName();
                t.folderName = dir.getName();
                t.folderPath = dir.getAbsolutePath();
                list.add(t);
            }
        }
        return list;
    }

    private File findFirstAudioFolderBfs(int maxDirs) {
        java.util.ArrayDeque<File> q = new java.util.ArrayDeque<File>();
        String[] roots = new String[]{
                "/mnt/media_rw", "/storage", "/mnt/usb_storage",
                Environment.getExternalStorageDirectory().getAbsolutePath() + "/Music",
                Environment.getExternalStorageDirectory().getAbsolutePath() + "/Download",
                Environment.getExternalStorageDirectory().getAbsolutePath()
        };
        for (String r : roots) {
            File f = new File(r);
            if (f.exists() && f.isDirectory()) q.add(f);
        }
        int visited = 0;
        while (!q.isEmpty() && visited < maxDirs) {
            File cur = q.poll();
            if (cur == null) continue;
            visited++;
            String name = cur.getName();
            if (name.startsWith(".") || "Android".equals(name) || "emulated".equals(name) || "self".equals(name)) {
                if (!cur.getAbsolutePath().equals("/storage")) continue;
            }
            File[] children = cur.listFiles();
            if (children == null) continue;
            for (File c : children) {
                if (c.isFile() && isAudioFileName(c.getName())) {
                    return cur;
                }
            }
            for (File c : children) {
                if (c.isDirectory() && !c.getName().startsWith(".") && !"Android".equals(c.getName())) {
                    q.add(c);
                }
            }
        }
        return null;
    }

    public void playIndex(int idx) {
        if (queue.isEmpty()) {
            if (isScanningQueue) return;
            isScanningQueue = true;
            bg.execute(new Runnable() {
                @Override public void run() {
                    try {
                        // 1. Instant resume from last played track & its folder (< 0.1s even with 10,000+ USB songs!)
                        String lastPath = getSavedLastTrackPath();
                        if (lastPath != null && !lastPath.isEmpty()) {
                            File lf = new File(lastPath);
                            if (lf.exists() && lf.isFile()) {
                                List<MusicScanner.Track> folderList = loadFolderTracksFast(lf.getParentFile());
                                if (!folderList.isEmpty()) {
                                    int startIdx = 0;
                                    for (int i = 0; i < folderList.size(); i++) {
                                        if (lastPath.equals(folderList.get(i).path)) {
                                            startIdx = i;
                                            break;
                                        }
                                    }
                                    queue = folderList;
                                    isScanningQueue = false;
                                    playIndex(startIdx);
                                    return;
                                }
                            }
                        }
                        // 2. Fast first-folder lookup (< 0.3s) so Play starts immediately without waiting for 10,000 files!
                        File firstDir = findFirstAudioFolderBfs(120);
                        if (firstDir != null) {
                            List<MusicScanner.Track> fastList = loadFolderTracksFast(firstDir);
                            if (!fastList.isEmpty()) {
                                queue = fastList;
                                isScanningQueue = false;
                                playIndex(0);
                                return;
                            }
                        }
                        // 3. Full library scan fallback
                        List<MusicScanner.Track> found = MusicScanner.scanAllTracks(PlaybackService.this);
                        isScanningQueue = false;
                        if (!found.isEmpty()) {
                            queue = found;
                            playIndex(0);
                        } else {
                            broadcastState();
                        }
                    } finally {
                        isScanningQueue = false;
                    }
                }
            });
            return;
        }
        if (idx < 0) idx = queue.size() - 1;
        if (idx >= queue.size()) idx = 0;
        currentIndex = idx;
        final MusicScanner.Track tr = queue.get(currentIndex);
        saveLastTrackPath(tr.path);

        switchK4811ToArmAudio();
        releasePlayer();
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mediaPlayer.setDataSource(tr.path);
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer mp) {
                    if (repeatOne) playIndex(currentIndex);
                    else playNext();
                }
            });
            mediaPlayer.prepare();
            mediaPlayer.start();
            if (dspController != null) dspController.attachToSession(mediaPlayer.getAudioSessionId());
            int dur = mediaPlayer.getDuration();
            if (dur > 0) tr.durationMs = dur;
        } catch (Exception e) {
            releasePlayer();
            broadcastState();
            return;
        }

        currentArt = CoverArtManager.loadCachedCover(tr, 320);
        currentHasArt = saveArtToSharedFile(currentArt);
        startForegroundSafe();
        broadcastState();

        bg.execute(new Runnable() {
            @Override public void run() {
                MusicScanner.enrichMetadata(tr);
                Bitmap art = CoverArtManager.resolveOrFetchCover(tr, true);
                MusicScanner.Track cur = getCurrentTrack();
                if (cur != null && cur.path.equals(tr.path)) {
                    currentArt = art;
                    currentHasArt = saveArtToSharedFile(art);
                    publishSessionMetadata(tr, art, isPlaying());
                    startForegroundSafe();
                    broadcastState();
                }
            }
        });
    }

    public void updateCurrentTrackArt(MusicScanner.Track tr, Bitmap art) {
        if (tr == null || art == null) return;
        CoverArtManager.saveBitmapToCache(tr, art);
        MusicScanner.Track cur = getCurrentTrack();
        if (cur != null && cur.path.equals(tr.path)) {
            currentArt = art;
            currentHasArt = saveArtToSharedFile(art);
            publishSessionMetadata(cur, art, isPlaying());
            startForegroundSafe();
            broadcastState();
        }
    }

    public void togglePlayPause() {
        if (mediaPlayer == null) {
            playIndex(Math.max(0, currentIndex));
            return;
        }
        try {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
            } else {
                switchK4811ToArmAudio();
                mediaPlayer.start();
            }
            publishSessionMetadata(getCurrentTrack(), currentArt, isPlaying());
            startForegroundSafe();
            broadcastState();
        } catch (Exception ignored) {}
    }

    public void playNext() {
        if (queue.isEmpty()) {
            playIndex(0);
            return;
        }
        if (shuffleMode && queue.size() > 1) {
            int next = random.nextInt(queue.size());
            if (next == currentIndex) next = (next + 1) % queue.size();
            playIndex(next);
        } else {
            playIndex(currentIndex + 1);
        }
    }

    public void playPrev() {
        if (queue.isEmpty()) {
            playIndex(0);
            return;
        }
        playIndex(currentIndex - 1);
    }

    public void seekTo(int ms) {
        if (mediaPlayer != null) {
            try { mediaPlayer.seekTo(ms); } catch (Exception ignored) {}
        }
    }

    public boolean isPlaying() {
        try { return mediaPlayer != null && mediaPlayer.isPlaying(); } catch (Exception e) { return false; }
    }

    public int getCurrentPosition() {
        try { return mediaPlayer != null ? mediaPlayer.getCurrentPosition() : 0; } catch (Exception e) { return 0; }
    }

    public int getDuration() {
        try { return mediaPlayer != null ? mediaPlayer.getDuration() : 0; } catch (Exception e) { return 0; }
    }

    public int getAudioSessionId() {
        try { return mediaPlayer != null ? mediaPlayer.getAudioSessionId() : 0; } catch (Exception e) { return 0; }
    }

    public AudioDspController getDspController() {
        return dspController;
    }

    public MusicScanner.Track getCurrentTrack() {
        if (currentIndex >= 0 && currentIndex < queue.size()) return queue.get(currentIndex);
        return null;
    }

    public Bitmap getCurrentArt() { return currentArt; }
    public boolean isShuffleMode() { return shuffleMode; }
    public void setShuffleMode(boolean s) { this.shuffleMode = s; }
    public boolean isRepeatOne() { return repeatOne; }
    public void setRepeatOne(boolean r) { this.repeatOne = r; }

    private void releasePlayer() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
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
                                getCurrentPosition(), 1.0f)
                        .build();
                mediaSession.setPlaybackState(ps);
            } catch (Exception ignored) {}
        }
    }

    private File getSharedDir() {
        File dir = new File(Environment.getExternalStorageDirectory(), "RegisCar");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private boolean saveArtToSharedFile(Bitmap art) {
        File artFile = new File(getSharedDir(), "player_art.jpg");
        if (art == null) {
            if (artFile.exists()) artFile.delete();
            return false;
        }
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(artFile);
            art.compress(Bitmap.CompressFormat.JPEG, 86, fos);
            fos.flush();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
        }
    }

    private void saveStateJson(MusicScanner.Track tr, boolean playing, boolean hasArt, String artPath) {
        FileOutputStream fos = null;
        try {
            JSONObject obj = new JSONObject();
            obj.put("title", tr != null ? tr.title : "");
            obj.put("artist", tr != null ? tr.artist : "");
            obj.put("folder", tr != null ? tr.folderName : "");
            obj.put("playing", playing);
            obj.put("has_art", hasArt);
            obj.put("art_path", artPath);
            obj.put("ts", System.currentTimeMillis());
            File f = new File(getSharedDir(), "player_state.json");
            fos = new FileOutputStream(f);
            fos.write(obj.toString().getBytes("UTF-8"));
            fos.flush();
        } catch (Exception ignored) {
        } finally {
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
        }
    }

    public void broadcastState() {
        MusicScanner.Track tr = getCurrentTrack();
        boolean playing = isPlaying();
        String artPath = new File(getSharedDir(), "player_art.jpg").getAbsolutePath();
        saveStateJson(tr, playing, currentHasArt, artPath);

        Intent i = new Intent(ACTION_STATE_CHANGED);
        i.putExtra("title", tr != null ? tr.title : "");
        i.putExtra("artist", tr != null ? tr.artist : "");
        i.putExtra("folder", tr != null ? tr.folderName : "");
        i.putExtra("path", tr != null ? tr.path : "");
        i.putExtra("playing", playing);
        i.putExtra("has_art", currentHasArt);
        i.putExtra("art_path", artPath);
        i.putExtra("position_ms", getCurrentPosition());
        i.putExtra("duration_ms", getDuration());

        // Send explicitly to RegisCar Launcher AND locally for our own MainActivity
        Intent toLauncher = new Intent(i);
        toLauncher.setPackage("com.regiscar.launcher");
        sendBroadcast(toLauncher);

        Intent toSelf = new Intent(i);
        toSelf.setPackage(getPackageName());
        sendBroadcast(toSelf);
    }
}
