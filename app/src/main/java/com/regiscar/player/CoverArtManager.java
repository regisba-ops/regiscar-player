package com.regiscar.player;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CoverArtManager {
    private static final LruCache<String, Bitmap> COVER_MEM_CACHE = new LruCache<String, Bitmap>(3 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value == null ? 0 : value.getByteCount();
        }
    };

    public static void clearMemoryCache() {
        synchronized (COVER_MEM_CACHE) {
            COVER_MEM_CACHE.evictAll();
        }
    }

    public static class CoverCandidate {
        public String label;
        public String imageUrl;
        public Bitmap preview;
    }

    public static File getCacheDir() {
        File dir = new File(Environment.getExternalStorageDirectory(), "RegisCar/covers");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getCacheFileForTrack(MusicScanner.Track tr) {
        if (tr == null) return null;
        String key = (tr.path != null && !tr.path.isEmpty())
                ? tr.path.toLowerCase(Locale.US)
                : ((tr.artist != null ? tr.artist : "") + "|" + (tr.title != null ? tr.title : ""));
        return new File(getCacheDir(), md5Hex(key) + ".jpg");
    }

    public static Bitmap loadCachedCover(MusicScanner.Track tr, int reqSize) {
        File f = getCacheFileForTrack(tr);
        if (f == null || !f.exists() || f.length() < 512) return null;
        String cacheKey = f.getName() + "_" + reqSize;
        synchronized (COVER_MEM_CACHE) {
            Bitmap mem = COVER_MEM_CACHE.get(cacheKey);
            if (mem != null && !mem.isRecycled()) return mem;
        }
        Bitmap decoded = decodeFileSampled(f.getAbsolutePath(), reqSize);
        if (decoded != null) {
            synchronized (COVER_MEM_CACHE) {
                COVER_MEM_CACHE.put(cacheKey, decoded);
            }
        }
        return decoded;
    }

    public static boolean hasCachedOrEmbedded(MusicScanner.Track tr) {
        if (tr == null) return false;
        File f = getCacheFileForTrack(tr);
        if (f != null && f.exists() && f.length() >= 512) return true;
        Bitmap emb = MusicScanner.extractAlbumArt(tr.path, 128);
        if (emb != null) {
            saveBitmapToCache(tr, emb);
            return true;
        }
        return false;
    }

    /**
     * Resolves cover art in order:
     * 1) Local cache (/sdcard/RegisCar/covers/<hash>.jpg)
     * 2) Embedded ID3 picture
     * 3) Online search (iTunes HD -> Deezer -> Bing Images) and saves to cache
     */
    public static Bitmap resolveOrFetchCover(MusicScanner.Track tr, boolean allowOnline) {
        if (tr == null) return null;

        Bitmap cached = loadCachedCover(tr, 420);
        if (cached != null) return cached;

        Bitmap embedded = MusicScanner.extractAlbumArt(tr.path, 420);
        if (embedded != null) {
            saveBitmapToCache(tr, embedded);
            return embedded;
        }

        if (!allowOnline) return null;

        List<String> queries = buildQueriesForTrack(tr);
        for (String q : queries) {
            List<CoverCandidate> found = searchOnlineCandidates(q, 3);
            for (CoverCandidate c : found) {
                Bitmap bmp = downloadBitmap(c.imageUrl, 480);
                if (bmp != null) {
                    saveBitmapToCache(tr, bmp);
                    return bmp;
                }
            }
        }
        return null;
    }

    public static List<CoverCandidate> searchOnlineCandidates(String rawQuery, int maxResults) {
        List<CoverCandidate> out = new ArrayList<CoverCandidate>();
        Set<String> seenUrls = new LinkedHashSet<String>();
        String q = cleanText(rawQuery);
        if (q.isEmpty()) return out;

        // 1. iTunes Search API (official high-res album artwork 600x600)
        queryItunes(q, out, seenUrls, maxResults);

        // 2. Deezer Public API (great coverage for Brazilian artists & artist portraits)
        if (out.size() < maxResults) {
            queryDeezer(q, out, seenUrls, maxResults);
        }

        // 3. Bing Images fallback (for rare / local tracks)
        if (out.size() < maxResults) {
            queryBingImages(q + " album cover", out, seenUrls, maxResults);
        }
        return out;
    }

    public static boolean saveBitmapToCache(MusicScanner.Track tr, Bitmap bmp) {
        if (tr == null || bmp == null) return false;
        File dst = getCacheFileForTrack(tr);
        if (dst == null) return false;
        FileOutputStream fos = null;
        try {
            Bitmap scaled = scaleDownIfNeeded(bmp, 480, false);
            fos = new FileOutputStream(dst);
            scaled.compress(Bitmap.CompressFormat.JPEG, 86, fos);
            fos.flush();
            if (scaled != bmp && !scaled.isRecycled()) scaled.recycle();
            synchronized (COVER_MEM_CACHE) {
                COVER_MEM_CACHE.evictAll();
            }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
        }
    }

    public static List<String> buildQueriesForTrack(MusicScanner.Track tr) {
        List<String> queries = new ArrayList<String>();
        String title = cleanTrackTitle(tr.title);
        String artist = cleanArtist(tr.artist, tr.folderName);

        if (!artist.isEmpty() && !title.isEmpty() && !title.toLowerCase(Locale.US).contains(artist.toLowerCase(Locale.US))) {
            queries.add(artist + " " + title);
        }
        if (!title.isEmpty()) {
            queries.add(title);
        }
        if (!artist.isEmpty()) {
            queries.add(artist);
        }
        return queries;
    }

    private static void queryItunes(String q, List<CoverCandidate> out, Set<String> seen, int max) {
        HttpURLConnection conn = null;
        try {
            String url = "https://itunes.apple.com/search?term=" + URLEncoder.encode(q, "UTF-8")
                    + "&media=music&entity=song&country=BR&limit=6";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "RegisCarPlayer/1.2");
            if (conn.getResponseCode() != 200) return;

            String json = readAll(conn.getInputStream());
            JSONObject root = new JSONObject(json);
            JSONArray results = root.optJSONArray("results");
            if (results == null) return;
            for (int i = 0; i < results.length() && out.size() < max; i++) {
                JSONObject item = results.getJSONObject(i);
                String art = item.optString("artworkUrl100", "");
                if (art.isEmpty()) continue;
                art = art.replace("100x100bb", "600x600bb").replace("100x100", "600x600");
                if (seen.add(art)) {
                    CoverCandidate c = new CoverCandidate();
                    String an = item.optString("artistName", "");
                    String tn = item.optString("trackName", item.optString("collectionName", ""));
                    c.label = (an.isEmpty() ? tn : (an + " — " + tn)) + " (iTunes)";
                    c.imageUrl = art;
                    out.add(c);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void queryDeezer(String q, List<CoverCandidate> out, Set<String> seen, int max) {
        HttpURLConnection conn = null;
        try {
            String url = "https://api.deezer.com/search?q=" + URLEncoder.encode(q, "UTF-8") + "&limit=6";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "RegisCarPlayer/1.2");
            if (conn.getResponseCode() != 200) return;

            String json = readAll(conn.getInputStream());
            JSONObject root = new JSONObject(json);
            JSONArray data = root.optJSONArray("data");
            if (data == null) return;
            for (int i = 0; i < data.length() && out.size() < max; i++) {
                JSONObject item = data.getJSONObject(i);
                JSONObject album = item.optJSONObject("album");
                JSONObject artist = item.optJSONObject("artist");
                String cover = album != null ? album.optString("cover_big", album.optString("cover_medium", "")) : "";
                if (cover.isEmpty() && artist != null) {
                    cover = artist.optString("picture_big", artist.optString("picture_medium", ""));
                }
                if (!cover.isEmpty() && seen.add(cover)) {
                    CoverCandidate c = new CoverCandidate();
                    String an = artist != null ? artist.optString("name", "") : "";
                    String tn = item.optString("title", "");
                    c.label = (an.isEmpty() ? tn : (an + " — " + tn)) + " (Deezer)";
                    c.imageUrl = cover;
                    out.add(c);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void queryBingImages(String q, List<CoverCandidate> out, Set<String> seen, int max) {
        HttpURLConnection conn = null;
        try {
            String url = "https://www.bing.com/images/async?q=" + URLEncoder.encode(q, "UTF-8") + "&first=0&count=8";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
            if (conn.getResponseCode() != 200) return;

            String html = readAll(conn.getInputStream());
            Pattern p = Pattern.compile("turl&quot;:&quot;(https?://[^&]+?)&quot;");
            Matcher m = p.matcher(html);
            int idx = 1;
            while (m.find() && out.size() < max) {
                String u = m.group(1).replace("\\/", "/");
                if (seen.add(u)) {
                    CoverCandidate c = new CoverCandidate();
                    c.label = "Imagem Web #" + (idx++);
                    c.imageUrl = u;
                    out.add(c);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static Bitmap downloadBitmap(String urlStr, int reqSize) {
        if (urlStr == null || urlStr.isEmpty()) return null;
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "RegisCarPlayer/1.2");
            if (conn.getResponseCode() != 200) return null;
            in = conn.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0 && total < 1500 * 1024) {
                baos.write(buf, 0, n);
                total += n;
            }
            byte[] bytes = baos.toByteArray();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            int target = reqSize > 0 ? reqSize : 480;
            int sample = 1;
            while ((opts.outWidth / sample) > target * 2 || (opts.outHeight / sample) > target * 2) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            return bmp != null ? scaleDownIfNeeded(bmp, target, true) : null;
        } catch (Throwable e) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap scaleDownIfNeeded(Bitmap bmp, int maxDim, boolean recycleInput) {
        if (bmp == null || maxDim <= 0) return bmp;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= maxDim && h <= maxDim) return bmp;
        float ratio = Math.min(maxDim / (float) w, maxDim / (float) h);
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * ratio)), Math.max(1, Math.round(h * ratio)), true);
        if (recycleInput && scaled != bmp && !bmp.isRecycled()) bmp.recycle();
        return scaled;
    }

    private static Bitmap decodeFileSampled(String path, int reqSize) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            int sample = 1;
            while ((opts.outWidth / sample) > reqSize * 2 && (opts.outHeight / sample) > reqSize * 2) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable e) {
            return null;
        }
    }

    private static String cleanTrackTitle(String s) {
        if (s == null) return "";
        String t = s;
        // Remove leading track numbers like "01 - ", "02_", "12. "
        t = t.replaceFirst("^\\s*\\d{1,3}[\\s._-]+", "");
        // Remove common suffixes in brackets/parens
        t = t.replaceAll("(?i)\\[(official|oficial|audio|video|hd|lyrics|clipe|ao vivo|live|remaster)[^\\]]*\\]", " ");
        t = t.replaceAll("(?i)\\((official|oficial|audio|video|hd|lyrics|clipe|mp3|320k)[^\\)]*\\)", " ");
        t = t.replace('_', ' ');
        return cleanText(t);
    }

    private static String cleanArtist(String artist, String folderName) {
        if (artist == null) return "";
        String a = artist.trim();
        if (a.isEmpty() || "<unknown>".equalsIgnoreCase(a) || "Artista Desconhecido".equalsIgnoreCase(a)) return "";
        if (folderName != null && a.equalsIgnoreCase(folderName)) {
            String low = a.toLowerCase(Locale.US);
            if (low.equals("music") || low.equals("download") || low.equals("mp3")
                    || low.contains("pendrive") || low.contains("usb") || low.equals("audio")) {
                return "";
            }
        }
        return cleanText(a.replace('_', ' '));
    }

    private static String cleanText(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String readAll(InputStream is) throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return sb.toString();
    }

    private static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(Math.abs(s.hashCode()));
        }
    }
}
