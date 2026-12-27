package com.regiscar.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class UpdateManager {
    public static final String REPO = "regisba-ops/regiscar-player";

    public static class ReleaseInfo {
        public String tagName;
        public String title;
        public String body;
        public String publishedDate;
        public String apkUrl;
        public String apkName;
        public long apkSizeBytes;
        public int compareToInstalled;
    }

    public interface DownloadProgressListener {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
    }

    private final Context ctx;
    private String lastError = "";

    public UpdateManager(Context context) {
        this.ctx = context.getApplicationContext();
    }

    public String getInstalledVersionName() {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    public String getLastError() { return lastError; }

    public List<ReleaseInfo> fetchReleases() {
        lastError = "";
        List<ReleaseInfo> result = new ArrayList<ReleaseInfo>();
        String installed = getInstalledVersionName();
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://api.github.com/repos/" + REPO + "/releases?per_page=20");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "RegisCarPlayer/" + installed);

            int code = conn.getResponseCode();
            if (code != 200) {
                lastError = "Erro ao consultar GitHub (HTTP " + code + ").";
                return result;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();

            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (obj.optBoolean("draft", false)) continue;
                ReleaseInfo info = new ReleaseInfo();
                info.tagName = obj.optString("tag_name", "").trim();
                info.title = obj.optString("name", "").trim();
                if (info.title.isEmpty()) info.title = "RegisCar Player " + info.tagName;
                info.body = obj.optString("body", "").trim();
                info.publishedDate = formatIsoDate(obj.optString("published_at", ""));

                JSONArray assets = obj.optJSONArray("assets");
                if (assets != null) {
                    for (int a = 0; a < assets.length(); a++) {
                        JSONObject asset = assets.getJSONObject(a);
                        String aName = asset.optString("name", "");
                        if (aName.toLowerCase(Locale.US).endsWith(".apk")) {
                            info.apkName = aName;
                            info.apkUrl = asset.optString("browser_download_url", "");
                            info.apkSizeBytes = asset.optLong("size", 0);
                            break;
                        }
                    }
                }
                if (info.apkUrl == null || info.apkUrl.isEmpty()) continue;
                info.compareToInstalled = compareVersions(info.tagName, installed);
                result.add(info);
            }
        } catch (Exception e) {
            lastError = "Sem conexão com o GitHub (" + e.getClass().getSimpleName() + "). Verifique o Wi-Fi.";
        } finally {
            if (conn != null) conn.disconnect();
        }
        return result;
    }

    public File downloadApk(ReleaseInfo release, DownloadProgressListener listener) {
        lastError = "";
        if (release == null || release.apkUrl == null || release.apkUrl.isEmpty()) {
            lastError = "Link do APK inválido.";
            return null;
        }
        File dir = resolveDownloadDir();
        if (!dir.exists()) dir.mkdirs();
        String safeName = (release.apkName != null && !release.apkName.isEmpty())
                ? release.apkName.replaceAll("[^a-zA-Z0-9._-]", "_")
                : ("RegisCar-Player-" + release.tagName + ".apk");
        File outFile = new File(dir, safeName);
        File tmpFile = new File(dir, safeName + ".part");

        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            String cur = release.apkUrl;
            for (int r = 0; r < 6; r++) {
                conn = (HttpURLConnection) new URL(cur).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "RegisCarPlayer/" + getInstalledVersionName());
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.isEmpty()) break;
                    cur = loc;
                    continue;
                }
                if (code != 200) {
                    lastError = "Falha no download (HTTP " + code + ").";
                    return null;
                }
                break;
            }
            long total = conn.getContentLength();
            if (total <= 0) total = release.apkSizeBytes;

            in = new BufferedInputStream(conn.getInputStream());
            fos = new FileOutputStream(tmpFile);
            byte[] buf = new byte[16384];
            long done = 0;
            int read, lastPct = -1;
            while ((read = in.read(buf)) != -1) {
                fos.write(buf, 0, read);
                done += read;
                if (listener != null) {
                    int pct = total > 0 ? (int) Math.min(100, (done * 100L) / total) : -1;
                    if (pct != lastPct) {
                        lastPct = pct;
                        listener.onProgress(pct, done, total);
                    }
                }
            }
            fos.flush(); fos.close(); fos = null;
            in.close(); in = null;
            if (outFile.exists()) outFile.delete();
            if (!tmpFile.renameTo(outFile)) {
                lastError = "Falha ao salvar APK.";
                return null;
            }
            ApkContentProvider.getUriForFile(outFile);
            return outFile;
        } catch (Exception e) {
            lastError = "Erro ao baixar APK: " + e.getMessage();
            if (tmpFile.exists()) tmpFile.delete();
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    public boolean canInstallPackages(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return activity.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    public void openUnknownSourcesSettings(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (Exception ignored) {}
        }
    }

    public boolean launchApkInstaller(Activity activity, File apkFile) {
        try {
            Uri uri = ApkContentProvider.getUriForFile(apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
            return true;
        } catch (Exception e) {
            lastError = e.getMessage();
            return false;
        }
    }

    public void launchUninstallCurrent(Activity activity) {
        Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + activity.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(i);
    }

    private File resolveDownloadDir() {
        try {
            File pub = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (pub != null && (pub.exists() || pub.mkdirs()) && pub.canWrite()) return pub;
        } catch (Exception ignored) {}
        File ext = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (ext != null && (ext.exists() || ext.mkdirs())) return ext;
        return ctx.getCacheDir();
    }

    public static int compareVersions(String v1, String v2) {
        int[] p1 = parseParts(v1), p2 = parseParts(v2);
        int len = Math.max(p1.length, p2.length);
        for (int i = 0; i < len; i++) {
            int a = i < p1.length ? p1[i] : 0;
            int b = i < p2.length ? p2[i] : 0;
            if (a != b) return a > b ? 1 : -1;
        }
        return 0;
    }

    private static int[] parseParts(String v) {
        if (v == null) return new int[]{0};
        String c = v.trim();
        if (c.startsWith("v") || c.startsWith("V")) c = c.substring(1);
        int d = c.indexOf('-');
        if (d > 0) c = c.substring(0, d);
        String[] s = c.split("\\.");
        int[] o = new int[s.length];
        for (int i = 0; i < s.length; i++) {
            try { o[i] = Integer.parseInt(s[i].replaceAll("[^0-9]", "")); } catch (Exception e) { o[i] = 0; }
        }
        return o;
    }

    private static String formatIsoDate(String iso) {
        if (iso == null || iso.isEmpty()) return "";
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = in.parse(iso);
            if (d != null) return new SimpleDateFormat("dd/MM/yyyy HH:mm", new Locale("pt", "BR")).format(d);
        } catch (Exception ignored) {}
        return iso.length() >= 10 ? iso.substring(0, 10) : iso;
    }
}
