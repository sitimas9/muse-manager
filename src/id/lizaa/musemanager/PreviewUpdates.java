package id.lizaa.musemanager;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Kanal uji tetap. Server hanya menyediakan data versi, bukan alamat unduh bebas. */
final class PreviewUpdates {
    private static final String BASE = "https://raw.githubusercontent.com/"
            + UpdateChecker.REPO + "/preview-updates/";
    static final int MAX_APK = 32 * 1024 * 1024;
    static final String PACKAGE = "id.lizaa.musemanager.preview";

    static final class Entry {
        final int code;
        final String version, sha256;
        final long size;
        Entry(String json) throws Exception {
            JSONObject o = new JSONObject(json);
            version = o.getString("versionName");
            code = o.getInt("versionCode");
            sha256 = o.getString("sha256");
            size = o.getLong("size");
            if (!PACKAGE.equals(o.getString("package")) || !version.matches("[0-9]+(?:[.][0-9]+){1,2}-preview")
                    || version.length() > 40 || code < 1 || size <= 0 || size > MAX_APK
                    || !sha256.matches("[0-9a-f]{64}")) throw new IOException();
        }
        String path() { return "Muse-Uji-" + code + ".apk"; }
    }

    private static HttpURLConnection connect(String file) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + file).openConnection();
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent","MuseManager-Preview");
        c.setRequestProperty("Accept-Encoding","identity");
        return c;
    }

    static Entry latest() throws Exception {
        HttpURLConnection c = connect("preview.json");
        try {
            int status = c.getResponseCode();
            if (status == 404) return null;
            if (status != 200) throw new IOException();
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                copy(in,out,8192);
                return new Entry(new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        } finally { c.disconnect(); }
    }

    static void copy(InputStream in, OutputStream out, int limit) throws IOException {
        byte[] data = new byte[16384];
        int n, left = limit;
        while ((n=in.read(data)) != -1) {
            if (n == 0 || n > left) throw new IOException();
            out.write(data,0,n);
            left -= n;
        }
    }

    static final class Candidate {
        final File file;
        final String version;
        Candidate(File file, String version) { this.file = file; this.version = version; }
    }

    static Candidate obtain(Context ctx, Entry entry, android.net.Uri local) throws Exception {
        File dir = new File(ctx.getCacheDir(),"update");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        // Android tetap perlu membaca berkas melalui FileProvider setelah aplikasi berganti layar.
        File[] old = dir.listFiles((parent,name) -> name.startsWith("preview-") && name.endsWith(".apk"));
        if (old != null) for (File file : old)
            if (System.currentTimeMillis() - file.lastModified() > 86400000L) file.delete();
        File apk = File.createTempFile("preview-", ".apk",dir);
        boolean keep = false;
        HttpURLConnection c = null;
        try {
            if (entry != null) {
                c = connect(entry.path());
                if (c.getResponseCode() != 200) throw new IOException();
            }
            try (InputStream in = c == null ? ctx.getContentResolver().openInputStream(local) : c.getInputStream();
                 OutputStream out = new FileOutputStream(apk)) {
                if (in == null) throw new IOException();
                copy(in,out,entry == null ? MAX_APK : (int)entry.size);
            }
            Candidate result = new Candidate(apk,verify(ctx,apk,entry));
            keep = true;
            return result;
        } finally {
            if (c != null) c.disconnect();
            if (!keep) apk.delete();
        }
    }

    static String digest(File apk) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(apk)) {
            byte[] bytes = new byte[16384];
            int n;
            while ((n=input.read(bytes)) != -1) hash.update(bytes,0,n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : hash.digest()) hex.append(String.format(Locale.ROOT,"%02x",b & 255));
        return hex.toString();
    }

    static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    static Signature[] signers(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28
                ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners())
                : info.signatures;
    }

    static boolean matches(Signature[] current, Signature[] proposed) {
        return current != null && proposed != null && current.length == 1 && proposed.length == 1
                && current[0] != null && current[0].equals(proposed[0]);
    }

    static boolean eligible(String pkg, long installed, long next, String name, Entry entry) {
        return PACKAGE.equals(pkg) && next > installed && name != null
                && name.matches("[0-9]+(?:[.][0-9]+){1,2}-preview")
                && (entry == null || (entry.code == next && entry.version.equals(name)));
    }

    static String verify(Context ctx, File apk, Entry entry) throws Exception {
        if (entry != null && (apk.length()!=entry.size || !entry.sha256.equals(digest(apk))))
            throw new IOException();
        PackageManager pm = ctx.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
        PackageInfo installed = pm.getPackageInfo(ctx.getPackageName(),flags);
        PackageInfo next = pm.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        if (!PACKAGE.equals(installed.packageName) || next == null
                || !eligible(next.packageName,version(installed),version(next),next.versionName,entry)
                || !matches(signers(installed),signers(next)) || next.applicationInfo == null
                || next.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)
            throw new IOException();
        return next.versionName;
    }
}
