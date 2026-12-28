package com.regiscar.player;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MusicScanner {
    public static class Track {
        public String path;
        public String title;
        public String artist;
        public String album;
        public String folderName;
        public String folderPath;
        public long durationMs;
    }

    public static class FolderGroup {
        public String name;
        public String path;
        public List<Track> tracks = new ArrayList<Track>();
    }

    public static List<Track> scanAllTracks(Context ctx) {
        Map<String, Track> byPath = new LinkedHashMap<String, Track>();

        // 1. Query Android MediaStore first (fast metadata!)
        Cursor c = null;
        try {
            String[] proj = new String[]{
                    MediaStore.Audio.Media.DATA,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.DURATION
            };
            c = ctx.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    proj,
                    MediaStore.Audio.Media.DURATION + " > 5000",
                    null,
                    MediaStore.Audio.Media.TITLE + " ASC"
            );
            if (c != null) {
                while (c.moveToNext()) {
                    String path = c.getString(0);
                    if (path == null || path.isEmpty()) continue;
                    File f = new File(path);
                    if (!f.exists() || !f.isFile() || !isAudioFile(f.getName())) continue;
                    Track t = new Track();
                    t.path = f.getAbsolutePath();
                    String title = c.getString(1);
                    t.title = (title != null && !title.trim().isEmpty()) ? title.trim() : stripExt(f.getName());
                    String artist = c.getString(2);
                    t.artist = (artist != null && !artist.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(artist.trim()))
                            ? artist.trim() : "Artista Desconhecido";
                    String album = c.getString(3);
                    t.album = (album != null && !album.trim().isEmpty()) ? album.trim() : "";
                    t.durationMs = c.getLong(4);
                    File parent = f.getParentFile();
                    t.folderPath = parent != null ? parent.getAbsolutePath() : "/";
                    t.folderName = parent != null ? parent.getName() : "Raiz";
                    byPath.put(t.path, t);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }

        // 2. Direct filesystem scan for internal Music/Download/RegisCar + USB flash drives on K4811!
        Set<File> roots = new LinkedHashSet<File>();
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            roots.add(new File(ext, "Music"));
            roots.add(new File(ext, "Download"));
            roots.add(new File(ext, "RegisCar/music"));
            roots.add(new File(ext, "Audio"));
            roots.add(new File(ext, "MP3"));
        }
        // Scan mounted USB / SD cards on K4811 (/storage/* and /mnt/media_rw/*)
        addMountedVolumes(new File("/storage"), roots);
        addMountedVolumes(new File("/mnt/media_rw"), roots);
        addMountedVolumes(new File("/mnt"), roots);

        for (File root : roots) {
            scanDirRecursive(root, byPath, 0);
        }

        List<Track> list = new ArrayList<Track>(byPath.values());
        Collections.sort(list, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                int fc = a.folderName.compareToIgnoreCase(b.folderName);
                if (fc != 0) return fc;
                return a.title.compareToIgnoreCase(b.title);
            }
        });
        return list;
    }

    private static void addMountedVolumes(File base, Set<File> out) {
        try {
            if (!base.exists() || !base.isDirectory()) return;
            File[] kids = base.listFiles();
            if (kids == null) return;
            for (File k : kids) {
                String n = k.getName().toLowerCase(Locale.US);
                if ("emulated".equals(n) || "self".equals(n) || "runtime".equals(n)
                        || "asec".equals(n) || "obb".equals(n) || "secure".equals(n)
                        || "vendor".equals(n) || "appfuse".equals(n) || "expand".equals(n)
                        || "sdcard".equals(n) || "user".equals(n) || "pass_through".equals(n)) continue;
                if (k.isDirectory() && k.canRead()) {
                    out.add(k);
                }
            }
        } catch (Exception ignored) {}
    }

    private static void scanDirRecursive(File dir, Map<String, Track> byPath, int depth) {
        if (depth > 4 || dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                String n = f.getName().toLowerCase(Locale.US);
                if ("android".equals(n) || "dcim".equals(n) || "alarms".equals(n)
                        || "notifications".equals(n) || "ringtones".equals(n)) continue;
                scanDirRecursive(f, byPath, depth + 1);
            } else if (f.isFile() && f.length() > 16384 && isAudioFile(f.getName())) {
                String canon;
                try { canon = f.getCanonicalPath(); } catch (Exception e) { canon = f.getAbsolutePath(); }
                if (!byPath.containsKey(canon)) {
                    Track t = new Track();
                    t.path = canon;
                    t.title = stripExt(f.getName());
                    t.artist = dir.getName();
                    t.album = "";
                    t.durationMs = 0;
                    File pf = new File(canon).getParentFile();
                    t.folderPath = pf != null ? pf.getAbsolutePath() : dir.getAbsolutePath();
                    t.folderName = pf != null ? pf.getName() : dir.getName();
                    byPath.put(canon, t);
                }
            }
        }
    }

    public static List<FolderGroup> groupByFolder(List<Track> all) {
        Map<String, FolderGroup> map = new LinkedHashMap<String, FolderGroup>();
        for (Track t : all) {
            FolderGroup g = map.get(t.folderPath);
            if (g == null) {
                g = new FolderGroup();
                g.name = t.folderName;
                g.path = t.folderPath;
                map.put(t.folderPath, g);
            }
            g.tracks.add(t);
        }
        List<FolderGroup> out = new ArrayList<FolderGroup>(map.values());
        Collections.sort(out, new Comparator<FolderGroup>() {
            @Override
            public int compare(FolderGroup a, FolderGroup b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    public static Bitmap extractAlbumArt(String path, int reqSize) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(path);
            byte[] pic = mmr.getEmbeddedPicture();
            if (pic != null && pic.length > 0) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(pic, 0, pic.length, opts);
                int sample = 1;
                while ((opts.outWidth / sample) > reqSize * 2 && (opts.outHeight / sample) > reqSize * 2) {
                    sample *= 2;
                }
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = sample;
                return BitmapFactory.decodeByteArray(pic, 0, pic.length, opts);
            }
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        return null;
    }

    public static void enrichMetadata(Track t) {
        if (t == null) return;
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(t.path);
            String title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (title != null && !title.trim().isEmpty()) t.title = title.trim();
            if (artist != null && !artist.trim().isEmpty()) t.artist = artist.trim();
            if (dur != null) {
                try { t.durationMs = Long.parseLong(dur); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    public static boolean isAudioFile(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".flac")
                || n.endsWith(".wav") || n.endsWith(".ogg") || n.endsWith(".aac") || n.endsWith(".opus");
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return (dot > 0) ? name.substring(0, dot) : name;
    }

    public static String formatTime(long ms) {
        if (ms <= 0) return "0:00";
        long sec = ms / 1000L;
        long m = sec / 60L;
        long s = sec % 60L;
        return String.format(Locale.US, "%d:%02d", m, s);
    }
}
