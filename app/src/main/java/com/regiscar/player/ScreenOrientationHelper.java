package com.regiscar.player;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Environment;
import android.util.DisplayMetrics;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

public class ScreenOrientationHelper {
    public static final String MODE_AUTO = "auto";
    public static final String MODE_LANDSCAPE = "landscape";
    public static final String MODE_PORTRAIT = "portrait";

    public static String getMode(Context ctx) {
        try {
            File f = new File(Environment.getExternalStorageDirectory(), "RegisCar/screen_orientation.txt");
            if (f.exists() && f.length() > 0) {
                FileInputStream fis = new FileInputStream(f);
                byte[] b = new byte[(int) Math.min(32, f.length())];
                int n = fis.read(b);
                fis.close();
                if (n > 0) {
                    String s = new String(b, 0, n, StandardCharsets.UTF_8).trim().toLowerCase();
                    if (MODE_LANDSCAPE.equals(s) || MODE_PORTRAIT.equals(s) || MODE_AUTO.equals(s)) return s;
                }
            }
        } catch (Exception ignored) {}
        return MODE_AUTO;
    }

    public static void applyToActivity(Activity act) {
        if (act == null) return;
        String mode = getMode(act);
        try {
            if (MODE_PORTRAIT.equals(mode)) {
                if (act.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
                    act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            } else if (MODE_LANDSCAPE.equals(mode)) {
                if (act.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                    act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            } else {
                if (act.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
                    act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
        } catch (Exception ignored) {}
    }

    public static boolean isPortrait(Context ctx) {
        if (ctx == null) return false;
        String mode = getMode(ctx);
        if (MODE_PORTRAIT.equals(mode)) return true;
        if (MODE_LANDSCAPE.equals(mode)) return false;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) return dm.heightPixels > dm.widthPixels;
        return ctx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }
}
