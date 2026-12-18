package id.lizaa.musemanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.graphics.Insets;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.ProfileStore;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Muse Manager (buatan sendiri, v3).
 * Banyak akun muse.ai dalam satu aplikasi, sesi terpisah per akun,
 * proxy terpisah per akun. Tanpa telemetri, tanpa JS bridge.
 */
public class MainActivity extends Activity {
    private static final String HOME_URL = "https://muse.ai";
    private static final String CURRENT_VERSION = "3.1";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final long UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000;
    private static final int NAVY = Color.rgb(16, 24, 48);
    private static final int GOLD = Color.rgb(212, 175, 55);
    private static final int BG = Color.rgb(245, 246, 250);

    private AccountStore store;
    private List<Account> accounts = new ArrayList<>();

    private WebView webView;
    private Account activeAccount;
    private LocalProxyBridge bridge;
    private TextView statusBar;
    private ValueCallback<Uri[]> fileChooserCallback;
    private BroadcastReceiver downloadReceiver;

    private final Executor mainExecutor = runnable -> runOnUiThread(runnable);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new AccountStore(this);
        accounts = store.load();
        registerDownloadReceiver();
        showAccountList();
        maybeAutoUpdateCheck();
    }

    @Override
    protected void onDestroy() {
        if (downloadReceiver != null) {
            try { unregisterReceiver(downloadReceiver); } catch (Exception ignored) {}
            downloadReceiver = null;
        }
        stopBridge();
        destroyWebView();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else if (webView != null) {
            showAccountList();
        } else {
            super.onBackPressed();
        }
    }

    // ---------------------------------------------------------------- daftar akun

    private void showAccountList() {
        activeAccount = null;
        destroyWebView();
        stopBridge();
        // Kembali ke daftar: bersihkan override proxy supaya tidak nyangkut.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            ProxyController.getInstance().clearProxyOverride(mainExecutor, () -> {});
        }

        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(20), dp(16), dp(16));

        TextView title = text("Muse Manager", 24, NAVY, true);
        root.addView(title);
        TextView sub = text("Banyak akun muse.ai, sesi & proxy terpisah per akun.\n"
                + "Tes pakai akun buangan dulu ya.", 14, Color.DKGRAY, false);
        sub.setPadding(0, dp(4), 0, dp(16));
        root.addView(sub);

        if (accounts.isEmpty()) {
            TextView empty = text("Belum ada akun. Tap \"Tambah Akun\" di bawah.", 15, Color.DKGRAY, false);
            root.addView(empty);
        }

        for (Account a : accounts) {
            LinearLayout card = column();
            card.setBackgroundColor(Color.WHITE);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            card.setLayoutParams(lp);

            TextView name = text(a.name.isEmpty() ? "(tanpa nama)" : a.name, 18, NAVY, true);
            card.addView(name);
            TextView proxy = text(a.proxySummary(), 13, Color.DKGRAY, false);
            card.addView(proxy);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(8), 0, 0);
            Button open = button("Buka Muse");
            open.setOnClickListener(v -> openAccount(a));
            Button cek = button("Cek IP");
            cek.setOnClickListener(v -> cekIp(a, null));
            Button edit = button("Edit");
            edit.setOnClickListener(v -> showEditForm(a));
            row.addView(open);
            row.addView(cek);
            row.addView(edit);
            card.addView(row);

            LinearLayout row2 = new LinearLayout(this);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            Button dup = button("Duplikat");
            dup.setOnClickListener(v -> duplicateAccount(a));
            Button clear = button("Hapus Sesi");
            clear.setOnClickListener(v -> confirmClearSession(a));
            row2.addView(dup);
            row2.addView(clear);
            card.addView(row2);

            root.addView(card);
        }

        Button add = button("+ Tambah Akun");
        add.setOnClickListener(v -> showEditForm(null));
        root.addView(add);

        Button batch = button("Impor Proxy Massal");
        batch.setOnClickListener(v -> showBatchImport());
        root.addView(batch);

        Button update = button("Cek Update");
        update.setOnClickListener(v -> checkUpdate(true));
        root.addView(update);

        TextView note = text("\nCatatan: data akun & password proxy tersimpan lokal di HP ini "
                + "(tidak terenkripsi). Jangan pakai akun utama buat tes pertama.", 12, Color.GRAY, false);
        root.addView(note);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        applyInsets(scroll, 0, 0);
        setContentView(scroll);
    }

    // ---------------------------------------------------------------- form akun

    private void showEditForm(Account existing) {
        boolean isNew = existing == null;
        Account a = isNew ? new Account() : existing;

        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(20), dp(16), dp(16));

        root.addView(text(isNew ? "Tambah Akun" : "Edit Akun", 22, NAVY, true));

        EditText name = field("Nama akun (mis. Buangan 1)", a.name, false);
        root.addView(label("Nama akun"));
        root.addView(name);

        // Tempel satu baris proxy, kolom di bawah terisi otomatis.
        root.addView(label("Tempel proxy (opsional, satu baris)"));
        EditText paste = field("mis. user:pass@host:8080 atau https://host:7149", "", false);
        root.addView(paste);
        TextView pasteResult = text("", 13, Color.DKGRAY, false);
        pasteResult.setPadding(0, dp(4), 0, 0);
        Button pasteBtn = button("Isi dari Tempelan");
        root.addView(pasteBtn);
        root.addView(pasteResult);

        root.addView(label("Jenis proxy"));
        Spinner type = new Spinner(this);
        String[] types = {"Tanpa proxy", "HTTP", "HTTPS", "SOCKS5"};
        type.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, types));
        type.setSelection("http".equals(a.proxyType) ? 1
                : "https".equals(a.proxyType) ? 2
                : "socks5".equals(a.proxyType) ? 3 : 0);
        root.addView(type);

        EditText host = field("Host proxy (mis. gate.contoh.net)", a.host, false);
        root.addView(label("Host proxy"));
        root.addView(host);

        EditText port = field("Port (mis. 8080)", a.port > 0 ? String.valueOf(a.port) : "", false);
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(label("Port"));
        root.addView(port);

        EditText user = field("Username proxy (boleh kosong)", a.username, false);
        root.addView(label("Username proxy"));
        root.addView(user);

        EditText pass = field("Password proxy (boleh kosong)", a.password, true);
        root.addView(label("Password proxy"));
        root.addView(pass);

        pasteBtn.setOnClickListener(v -> {
            try {
                ProxyParser.Result r = ProxyParser.parse(paste.getText().toString());
                type.setSelection("http".equals(r.type) ? 1
                        : "https".equals(r.type) ? 2 : 3);
                host.setText(r.host);
                port.setText(String.valueOf(r.port));
                user.setText(r.username);
                pass.setText(r.password);
                paste.setText(""); // tempelan dibersihkan, kredensial tidak nangkring di layar
                pasteResult.setTextColor(Color.rgb(20, 110, 40));
                pasteResult.setText("Terisi: " + r.summary() + ". " + r.note
                        + " Periksa lagi, lalu tap Simpan.");
            } catch (IllegalArgumentException e) {
                pasteResult.setTextColor(Color.RED);
                pasteResult.setText("Tempelan tidak bisa dibaca: " + e.getMessage());
            }
        });

        Button save = button("Simpan");
        save.setOnClickListener(v -> {
            a.name = name.getText().toString().trim();
            int sel = type.getSelectedItemPosition();
            a.proxyType = sel == 1 ? "http" : sel == 2 ? "https" : sel == 3 ? "socks5" : "none";
            a.host = host.getText().toString().trim();
            String p = port.getText().toString().trim();
            a.port = p.isEmpty() ? 0 : Integer.parseInt(p);
            a.username = user.getText().toString().trim();
            a.password = pass.getText().toString();
            if (a.name.isEmpty()) {
                toast("Nama akun wajib diisi");
                return;
            }
            if (!"none".equals(a.proxyType) && (a.host.isEmpty() || a.port <= 0 || a.port > 65535)) {
                toast("Proxy dipilih tapi host/port belum benar");
                return;
            }
            if (isNew) accounts.add(a);
            store.save(accounts);
            toast("Tersimpan");
            showAccountList();
        });
        root.addView(save);

        Button cancel = button("Batal");
        cancel.setOnClickListener(v -> showAccountList());
        root.addView(cancel);

        if (!isNew) {
            Button del = button("Hapus Akun Ini");
            del.setTextColor(Color.RED);
            del.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Hapus akun?")
                    .setMessage("Akun \"" + a.name + "\" dihapus dari daftar. Sesi loginnya di WebView tidak ikut terhapus otomatis.")
                    .setPositiveButton("Hapus", (d, w) -> {
                        accounts.remove(a);
                        store.save(accounts);
                        showAccountList();
                    })
                    .setNegativeButton("Batal", null)
                    .show());
            root.addView(del);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        applyInsets(scroll, 0, 0);
        setContentView(scroll);
    }


    // ---------------------------------------------------------------- impor massal

    private void showBatchImport() {
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(20), dp(16), dp(16));
        root.addView(text("Impor Proxy Massal", 22, NAVY, true));
        root.addView(text("Tempel banyak proxy, satu per baris. Format sama seperti "
                + "tempel proxy biasa. Tiap baris valid jadi satu akun baru "
                + "bernama Akun 1, Akun 2, dan seterusnya. Duplikat dilewati.",
                13, Color.DKGRAY, false));

        EditText input = new EditText(this);
        input.setHint("user:pass@host:8080\nuser:pass@host:1080\nhttps://token.host:7149");
        input.setMinLines(6);
        input.setGravity(Gravity.TOP);
        root.addView(input);

        TextView result = text("", 13, Color.DKGRAY, false);
        result.setPadding(0, dp(8), 0, dp(8));

        final BatchImport.BatchResult[] pending = new BatchImport.BatchResult[1];
        Button create = button("Buat Akun");
        create.setEnabled(false);

        Button preview = button("Pratinjau");
        preview.setOnClickListener(v -> {
            Set<String> existing = new HashSet<>();
            for (Account a : accounts) {
                if (a.hasProxy()) existing.add(BatchImport.dedupeKey(a.host, a.port, a.username));
            }
            BatchImport.BatchResult r = BatchImport.parseBatch(input.getText().toString(), existing);
            pending[0] = r;
            StringBuilder sb = new StringBuilder();
            sb.append(r.valid.size()).append(" proxy valid siap jadi akun");
            if (r.duplicates > 0) sb.append(", ").append(r.duplicates).append(" duplikat dilewati");
            if (r.blankLines > 0) sb.append(", ").append(r.blankLines).append(" baris kosong dilewati");
            sb.append(".");
            for (ProxyParser.Result pr : r.valid) {
                sb.append("\n• ").append(pr.summary());
            }
            for (String err : r.errors) {
                sb.append("\n✗ ").append(err);
            }
            result.setText(sb.toString());
            create.setEnabled(!r.valid.isEmpty());
            create.setText(r.valid.isEmpty() ? "Buat Akun" : "Buat " + r.valid.size() + " Akun");
        });
        root.addView(preview);
        root.addView(result);

        create.setOnClickListener(v -> {
            BatchImport.BatchResult r = pending[0];
            if (r == null || r.valid.isEmpty()) return;
            List<String> names = new ArrayList<>();
            for (Account a : accounts) names.add(a.name);
            int next = BatchImport.nextAccountNumber(names);
            for (ProxyParser.Result pr : r.valid) {
                Account a = new Account();
                a.name = "Akun " + (next++);
                a.proxyType = pr.type;
                a.host = pr.host;
                a.port = pr.port;
                a.username = pr.username;
                a.password = pr.password;
                accounts.add(a);
            }
            store.save(accounts);
            toast(r.valid.size() + " akun dibuat");
            showAccountList();
        });
        root.addView(create);

        Button cancel = button("Batal");
        cancel.setOnClickListener(v -> showAccountList());
        root.addView(cancel);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        applyInsets(scroll, 0, 0);
        setContentView(scroll);
    }

    // ---------------------------------------------------------------- aksi per akun

    private void duplicateAccount(Account a) {
        Account copy = new Account(); // id baru = profil sesi baru
        copy.name = a.name + " salinan";
        copy.proxyType = a.proxyType;
        copy.host = a.host;
        copy.port = a.port;
        copy.username = a.username;
        copy.password = a.password;
        accounts.add(copy);
        store.save(accounts);
        toast("Akun diduplikat: " + copy.name + " (sesi login baru, belum login)");
        showAccountList();
    }

    private void confirmClearSession(Account a) {
        boolean multi = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        new AlertDialog.Builder(this)
                .setTitle("Hapus sesi " + a.name + "?")
                .setMessage(multi
                        ? "Cookie & storage akun ini dihapus. Nanti login ulang pas dibuka. "
                                + "Akun lain tidak terpengaruh."
                        : "PERINGATAN: WebView HP ini tidak mendukung multi-profile, jadi "
                                + "SEMUA sesi akun akan terhapus dan semua akun login ulang.")
                .setPositiveButton("Hapus Sesi", (d, w) -> {
                    if (multi) {
                        try {
                            ProfileStore.getInstance().deleteProfile(a.profileName());
                            toast("Sesi " + a.name + " dihapus");
                        } catch (Exception e) {
                            toast("Gagal hapus sesi: " + e.getMessage());
                        }
                    } else {
                        CookieManager.getInstance().removeAllCookies(null);
                        WebStorage.getInstance().deleteAllData();
                        toast("Semua sesi dihapus");
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ---------------------------------------------------------------- update aplikasi

    private void maybeAutoUpdateCheck() {
        SharedPreferences prefs = getSharedPreferences("update", MODE_PRIVATE);
        long last = prefs.getLong("terakhir_cek", 0);
        if (System.currentTimeMillis() - last < UPDATE_CHECK_INTERVAL_MS) return;
        prefs.edit().putLong("terakhir_cek", System.currentTimeMillis()).apply();
        checkUpdate(false);
    }

    /** Cek rilis terbaru di GitHub (langsung, tanpa proxy akun). */
    private void checkUpdate(boolean manual) {
        if (manual) toast("Mengecek update…");
        new Thread(() -> {
            try {
                UpdateChecker.Release rel = UpdateChecker.fetchLatest();
                runOnUiThread(() -> {
                    if (rel != null && UpdateChecker.compareVersions(rel.version, CURRENT_VERSION) > 0) {
                        showUpdateDialog(rel);
                    } else if (manual) {
                        toast("Sudah versi terbaru (" + CURRENT_VERSION + ")");
                    }
                });
            } catch (Exception e) {
                // Offline / GitHub tidak terjangkau: diam saja, jangan ganggu.
                if (manual) {
                    runOnUiThread(() -> toast("Cek update gagal: " + e.getMessage()
                            + ". Coba lagi pas online."));
                }
            }
        }, "cek-update").start();
    }

    private void showUpdateDialog(UpdateChecker.Release rel) {
        String notes = UpdateChecker.notesSnippet(rel.notes);
        new AlertDialog.Builder(this)
                .setTitle("Update tersedia: " + rel.tagName)
                .setMessage("Versi kamu " + CURRENT_VERSION + "."
                        + (notes.isEmpty() ? "" : "\n\n" + notes))
                .setPositiveButton("Download & Install", (d, w) -> downloadUpdate(rel))
                .setNegativeButton("Nanti", null)
                .show();
    }

    private void downloadUpdate(UpdateChecker.Release rel) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Mengunduh update " + rel.tagName);
        progress.setMessage("Sabar ya…");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();

        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "update");
                if (!dir.exists()) dir.mkdirs();
                File apk = new File(dir, "muse-manager-" + rel.version + ".apk");
                HttpURLConnection conn = (HttpURLConnection) new URL(rel.apkUrl).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "MuseManagerOurs/" + CURRENT_VERSION);
                conn.setInstanceFollowRedirects(true);
                int code = conn.getResponseCode();
                if (code != 200) throw new Exception("Download gagal, HTTP " + code);
                long total = rel.apkSize > 0 ? rel.apkSize : conn.getContentLengthLong();
                long done = 0;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            runOnUiThread(() -> progress.setProgress(pct));
                        }
                    }
                } finally {
                    conn.disconnect();
                }
                if (rel.apkSize > 0 && apk.length() != rel.apkSize) {
                    apk.delete();
                    throw new Exception("Ukuran file tidak cocok ("
                            + apk.length() + " dari " + rel.apkSize + " byte), download dibatalkan.");
                }
                runOnUiThread(() -> {
                    progress.dismiss();
                    installApk(apk);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    toast("Update gagal: " + e.getMessage());
                });
            }
        }, "download-update").start();
    }

    private void installApk(File apk) {
        // Android 8+: aplikasi butuh izin "install aplikasi tidak dikenal".
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("Izin install dibutuhkan")
                    .setMessage("Android mewajibkan izin khusus buat install update dari "
                            + "aplikasi ini. Tap 'Buka Pengaturan', nyalakan "
                            + "\"Izinkan dari sumber ini\", lalu kembali dan tap "
                            + "Cek Update lagi.")
                    .setPositiveButton("Buka Pengaturan", (d, w) -> {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    })
                    .setNegativeButton("Nanti", null)
                    .show();
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    // ---------------------------------------------------------------- buka akun / WebView

    private void openAccount(Account a) {
        activeAccount = a;
        destroyWebView();
        stopBridge();

        LinearLayout root = column();
        root.setBackgroundColor(Color.WHITE);

        // Bar atas dua baris supaya tombolnya lega ditap:
        // baris 1: Akun | nama akun | Cek IP
        // baris 2: Reload | Home
        LinearLayout bar = column();
        bar.setBackgroundColor(NAVY);
        bar.setPadding(dp(8), dp(4), dp(8), dp(4));

        LinearLayout barRow1 = new LinearLayout(this);
        barRow1.setOrientation(LinearLayout.HORIZONTAL);
        barRow1.setGravity(Gravity.CENTER_VERTICAL);

        Button back = smallButton("‹ Akun");
        back.setOnClickListener(v -> showAccountList());
        barRow1.addView(back);

        TextView title = text(a.name, 16, Color.WHITE, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        barRow1.addView(title);

        Button cek = smallButton("Cek IP");
        cek.setOnClickListener(v -> cekIp(a, statusBar));
        barRow1.addView(cek);
        bar.addView(barRow1);

        LinearLayout barRow2 = new LinearLayout(this);
        barRow2.setOrientation(LinearLayout.HORIZONTAL);
        barRow2.setGravity(Gravity.CENTER_VERTICAL);

        Button reload = smallButton("Reload");
        reload.setOnClickListener(v -> { if (webView != null) webView.reload(); });
        barRow2.addView(reload);

        Button home = smallButton("Home");
        home.setOnClickListener(v -> { if (webView != null) webView.loadUrl(HOME_URL); });
        barRow2.addView(home);
        bar.addView(barRow2);

        root.addView(bar);

        statusBar = text("Menyiapkan…", 12, Color.WHITE, false);
        statusBar.setBackgroundColor(Color.rgb(60, 70, 100));
        statusBar.setPadding(dp(10), dp(4), dp(10), dp(4));
        root.addView(statusBar);

        webView = new WebView(this);
        webView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(webView);
        applyInsets(root, 0, 0);
        setContentView(root);

        // Profil sesi terpisah per akun.
        boolean multiProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        if (multiProfile) {
            try {
                WebViewCompat.setProfile(webView, a.profileName());
            } catch (Exception e) {
                multiProfile = false;
            }
        }
        if (!multiProfile) {
            setStatus("PERINGATAN: WebView HP ini tidak mendukung multi-profile. "
                    + "Cookie & storage dibersihkan tiap ganti akun, jadi login ulang tiap pindah akun.");
            CookieManager.getInstance().removeAllCookies(null);
            WebStorage.getInstance().deleteAllData();
        }

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileChooserCallback != null) {
                    fileChooserCallback.onReceiveValue(null);
                }
                fileChooserCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accept = params.getAcceptTypes();
                String type = "*/*";
                if (accept != null && accept.length > 0 && !accept[0].trim().isEmpty()) {
                    type = accept[0].trim();
                }
                intent.setType(type);
                if (accept != null && accept.length > 1) {
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, accept);
                }
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(Intent.createChooser(intent, "Pilih file"),
                            REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    fileChooserCallback = null;
                    callback.onReceiveValue(null);
                    toast("Tidak ada aplikasi pemilih file: " + e.getMessage());
                    return false;
                }
                return true;
            }
        });
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) ->
                startDownload(url, userAgent, contentDisposition, mimeType));
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (activeAccount == a) setStatus(statusPrefix(a) + " • " + url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && activeAccount == a) {
                    // Fail-closed: tampilkan error, JANGAN matikan proxy diam-diam.
                    setStatus("GAGAL MUAT: " + error.getDescription()
                            + " — proxy TIDAK dimatikan. Cek proxy lalu Reload, atau kembali ke daftar akun.");
                }
            }
        });

        applyProxyThenLoad(a);
    }

    private String statusPrefix(Account a) {
        return a.hasProxy() ? "Proxy " + a.proxySummary() : "Tanpa proxy";
    }

    private void applyProxyThenLoad(Account a) {
        if (!a.hasProxy()) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                ProxyController.getInstance().clearProxyOverride(mainExecutor, () -> {
                    if (activeAccount == a && webView != null) {
                        setStatus("Tanpa proxy (koneksi langsung) • memuat muse.ai…");
                        webView.loadUrl(HOME_URL);
                    }
                });
            } else {
                setStatus("Tanpa proxy • memuat muse.ai…");
                webView.loadUrl(HOME_URL);
            }
            return;
        }

        // Ada proxy: wajib bisa pasang override, kalau tidak -> berhenti (fail-closed).
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            setStatus("BERHENTI: WebView HP ini tidak mendukung proxy override. "
                    + "Halaman TIDAK dimuat supaya IP asli tidak bocor. Update Android System WebView lalu coba lagi.");
            return;
        }

        // Proxy HTTPS tanpa username/password (mis. URnetwork, token di
        // hostname): langsung jadi aturan https:// di ProxyController,
        // tidak perlu jembatan lokal. Yang ber-auth tetap lewat jembatan
        // (TLS ke upstream + Proxy-Authorization di sana).
        final String proxyRule;
        if ("https".equals(a.proxyType) && !a.hasAuth()) {
            proxyRule = "https://" + a.host + ":" + a.port;
        } else {
            final int localPort;
            try {
                bridge = new LocalProxyBridge(a.proxyType, a.host, a.port, a.username, a.password);
                localPort = bridge.start();
            } catch (Exception e) {
                setStatus("BERHENTI: jembatan proxy lokal gagal jalan (" + e.getMessage()
                        + "). Halaman tidak dimuat.");
                return;
            }
            proxyRule = "http://127.0.0.1:" + localPort;
        }

        ProxyConfig.Builder builder = new ProxyConfig.Builder()
                .addProxyRule(proxyRule)
                .removeImplicitRules();
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)) {
            builder.setReverseBypassEnabled(false);
        }
        ProxyController.getInstance().setProxyOverride(builder.build(), mainExecutor, () -> {
            if (activeAccount == a && webView != null) {
                setStatus(statusPrefix(a) + " • proxy aktif, memuat muse.ai… "
                        + "Tap Cek IP dulu buat memastikan IP keluar sebelum login.");
                webView.loadUrl(HOME_URL);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE_CHOOSER || fileChooserCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int count = data.getClipData().getItemCount();
                result = new Uri[count];
                for (int i = 0; i < count; i++) {
                    result[i] = data.getClipData().getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        fileChooserCallback.onReceiveValue(result);
        fileChooserCallback = null;
    }

    /** Unduh file dari WebView ke folder Downloads publik via DownloadManager. */
    private void startDownload(String url, String userAgent,
                               String contentDisposition, String mimeType) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            toast("Download jenis ini belum didukung aplikasi kita");
            return;
        }
        try {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(fileName);
            req.setDescription("Unduhan dari Muse Manager");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null && !cookie.isEmpty()) req.addRequestHeader("Cookie", cookie);
            if (userAgent != null && !userAgent.isEmpty()) req.addRequestHeader("User-Agent", userAgent);
            if (mimeType != null && !mimeType.isEmpty()) req.setMimeType(mimeType);
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            dm.enqueue(req);
            toast("Mengunduh " + fileName + " ke folder Downloads…");
        } catch (Exception e) {
            toast("Download gagal dimulai: " + e.getMessage());
        }
    }

    private void registerDownloadReceiver() {
        downloadReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id < 0) return;
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                try (Cursor c = dm.query(new DownloadManager.Query().setFilterById(id))) {
                    if (c != null && c.moveToFirst()) {
                        int status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                        String title = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE));
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            toast("Download selesai: " + title + " (folder Downloads)");
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            int reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                            toast("Download gagal: " + title + " (kode " + reason + ")");
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(downloadReceiver, filter);
        }
    }

    private void cekIp(Account a, TextView target) {
        toast("Mengecek IP keluar…");
        new Thread(() -> {
            String msg;
            try {
                IpChecker.Result r = IpChecker.checkExitIpAndCountry(a);
                StringBuilder sb = new StringBuilder();
                sb.append("IP: ").append(r.ip);
                if (r.country != null) {
                    sb.append(" • Negara: ").append(r.country);
                    if (r.countryCode != null) sb.append(" (").append(r.countryCode).append(")");
                } else {
                    sb.append(" • Negara: tidak diketahui");
                    if (r.countryError != null) sb.append(" (").append(r.countryError).append(")");
                }
                sb.append("\nAkun: ").append(a.name)
                        .append(a.hasProxy() ? " lewat " + a.proxySummary() : " tanpa proxy");
                msg = sb.toString();
            } catch (Exception e) {
                msg = "Cek IP GAGAL (" + a.name + "): " + e.getClass().getSimpleName()
                        + " — " + e.getMessage();
            }
            String finalMsg = msg;
            runOnUiThread(() -> {
                if (target != null) target.setText(finalMsg);
                new AlertDialog.Builder(this)
                        .setTitle("Cek IP")
                        .setMessage(finalMsg)
                        .setPositiveButton("OK", null)
                        .show();
            });
        }, "cek-ip").start();
    }

    /**
     * targetSdk 35 memaksa edge-to-edge: konten digambar di bawah status
     * bar. Tambahkan padding sebesar inset status bar (atas) dan
     * navigation bar (bawah) supaya toolbar tidak tertutup jam/baterai
     * dan tombolnya bisa ditap.
     */
    private void applyInsets(View root, int baseTopDp, int baseBottomDp) {
        final int baseTop = dp(baseTopDp);
        final int baseBottom = dp(baseBottomDp);
        final int padLeft = root.getPaddingLeft();
        final int padRight = root.getPaddingRight();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            v.setPadding(padLeft, baseTop + bars.top, padRight, baseBottom + bars.bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    // ---------------------------------------------------------------- util

    private void setStatus(String msg) {
        if (statusBar != null) statusBar.setText(msg);
    }

    private void destroyWebView() {
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) parent.removeView(webView);
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
    }

    private void stopBridge() {
        if (bridge != null) {
            bridge.stop();
            bridge = null;
        }
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, Color.DKGRAY, true);
        t.setPadding(0, dp(14), 0, dp(2));
        return t;
    }

    private EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSingleLine(true);
        if (password) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        return e;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        return b;
    }

    private Button smallButton(String s) {
        Button b = button(s);
        b.setTextSize(15);
        b.setTextColor(GOLD);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinHeight(dp(48));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        return b;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
