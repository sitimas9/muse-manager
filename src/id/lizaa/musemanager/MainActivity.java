package id.lizaa.musemanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.Editable;
import android.widget.ImageView;
import android.widget.AdapterView;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.graphics.Insets;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.inputmethod.InputMethodManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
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
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.ProfileStore;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayOutputStream;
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
    private static final String CURRENT_VERSION = "3.12.1-preview";
    // UA Chrome desktop buat Mode desktop (v3.3): layout muse.ai versi
    // layar lebar, mis. edit File sistem yang sempit di tampilan mobile.
    private static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final long UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000;
    private static final int BG = 0xFFFAFBFD;
    private static final int CARD = Color.WHITE;
    private static final int FIELD = 0xFFEEF1F5;
    private static final int TEXT = 0xFF171B23;
    private static final int MUTED = 0xFF576172;
    private static final int ACCENT = 0xFF185ACB;
    private static final int GREEN = 0xFF087456;
    private static final int RED = 0xFFB32637;

    private boolean editing;
    private boolean routeReady;
    private CookieManager sessionCookies;
    private boolean loadFailed;

    private AccountStore store;
    private List<Account> accounts = new ArrayList<>();

    private WebView webView;
    private Account activeAccount;
    private LocalProxyBridge bridge;
    private TextView statusBar;
    private ProgressBar loadProgress;
    private ValueCallback<Uri[]> fileChooserCallback;
    // Akun yang sudah dikasih hint Mode desktop di File sistem (v3.5),
    // sekali per sesi aplikasi per akun.
    private final Set<String> libraryHinted = new HashSet<>();
    private int pageGeneration;
    private int nextPickerCode = 1000;
    private UploadRequest pendingPicker;

    private final class UploadRequest {
        final WebView owner = webView;
        final Account account = activeAccount;
        final int generation = pageGeneration;
        final String url = owner.getUrl();
        final int code = nextPickerCode++ & 0xFFFF;

        boolean current() {
            return owner == webView && account == activeAccount && routeReady && !loadFailed
                    && generation == pageGeneration && UploadFinder.isMuseUrl(url)
                    && url.equals(owner.getUrl());
        }
    }

    // v3.6: halaman >10 menit tanpa navigasi = hint Reload (tanpa
    // auto-reload, draf chat jangan sampai hilang).
    private long lastNavigationMs;
    private boolean staleHintShown;
    private final Handler staleHandler = new Handler(Looper.getMainLooper());
    private final Runnable staleChecker = new Runnable() {
        @Override public void run() {
            if (webView != null && activeAccount != null && !staleHintShown
                    && UploadInjector.isStalePage(lastNavigationMs,
                            System.currentTimeMillis())) {
                staleHintShown = true;
                setStatus(statusPrefix(activeAccount)
                        + " • halaman sudah lama tidak berpindah, tap ⟳ Reload"
                        + " kalau terasa macet (draf chat bisa hilang)");
            }
            if (webView != null) staleHandler.postDelayed(this, 60000);
        }
    };
    private String defaultUserAgent;
    // v3.7: mouse virtual + disiplin keyboard.
    private MouseOverlay mouseOverlay;
    private boolean mouseMode;
    private boolean mouseHintShown;
    private float touchDownX, touchDownY;
    private long touchDownMs;

    private final Executor mainExecutor = runnable -> runOnUiThread(runnable);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        store = openStore();
        try {
            accounts = store.load();
        } catch (IllegalStateException unavailable) {
            storageError();
            return;
        }
        showAccountList();
        if (!isPreview()) maybeAutoUpdateCheck();
    }

    AccountStore openStore() {
        return new AccountStore(this);
    }

    private boolean saveAccounts() {
        if (store.save(accounts)) return true;
        storageError();
        return false;
    }

    private void storageError() {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this)
                .setTitle("Penyimpanan akun tidak tersedia")
                .setMessage("Akun tidak dapat dibuka atau disimpan dengan aman. "
                        + "Tutup aplikasi lalu coba lagi. Jangan hapus data aplikasi.")
                .setCancelable(false)
                .setPositiveButton("Tutup", (dialog, which) -> finish())
                .show();
    }

    @Override
    protected void onDestroy() {
        activeAccount = null;
        routeReady = false;
        stopBridge();
        destroyWebView();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (routeReady && webView != null && webView.canGoBack()) {
            webView.goBack();
        } else if (webView != null || editing) {
            showAccountList();
        } else {
            super.onBackPressed();
        }
    }

    // ---------------------------------------------------------------- daftar akun

    private void showAccountList() {
        editing = false;
        activeAccount = null;
        destroyWebView();
        stopBridge();
        if (routeReady && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            try {
                ProxyController.getInstance().clearProxyOverride(mainExecutor, () -> {});
            } catch (RuntimeException ignored) {
                // Setiap pembukaan berikutnya wajib mengatur ulang rutenya.
            }
        }
        routeReady = false;

        boolean empty = accounts.isEmpty();
        LinearLayout page = column();
        page.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.WHITE, BG, 0xFFEAF3FF}));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = column();
        root.setPadding(dp(18), dp(12), dp(18), dp(18));
        scroll.addView(root);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout header = row();
        TextView badge = text(isPreview() ? "Versi uji 3.12.1" : "v" + CURRENT_VERSION, 12, ACCENT, true);
        badge.setPadding(dp(12), dp(7), dp(12), dp(7));
        badge.setBackground(rounded(0xFFE6F0FF, 20));
        header.addView(badge);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Button info = smallButton("Info");
        info.setBackground(ripple(rounded(FIELD, 24)));
        info.setContentDescription("Tentang Muse Manager dan pembaruan");
        info.setOnClickListener(v -> showInfo());
        header.addView(info);
        root.addView(header);

        LinearLayout hero = column();
        hero.setGravity(Gravity.CENTER);
        hero.setPadding(0, dp(empty ? 28 : 4), 0, dp(empty ? 36 : 16));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        int size = dp(empty ? 142 : 78);
        hero.addView(logo, new LinearLayout.LayoutParams(size, size));
        TextView title = text("Muse Manager", empty ? 29 : 23, TEXT, true);
        title.setGravity(Gravity.CENTER);
        hero.addView(title);
        if (empty) {
            TextView intro = text("Tambahkan akun pertama untuk membuka Muse. "
                    + "Kamu bisa mengatur proxy untuk setiap akun.", 16, MUTED, false);
            intro.setGravity(Gravity.CENTER);
            intro.setLineSpacing(dp(3), 1f);
            intro.setPadding(dp(14), dp(12), dp(14), dp(24));
            hero.addView(intro);
            hero.addView(addAction());
            hero.addView(importAction());
            root.addView(hero, new LinearLayout.LayoutParams(-1, -2, 1f));
        } else {
            root.addView(hero);
            TextView section = text("Akun saya  ·  " + accounts.size(), 17, TEXT, true);
            section.setPadding(dp(4), dp(4), 0, dp(12));
            root.addView(section);
            for (Account a : accounts) root.addView(accountCard(a));

            LinearLayout actions = row();
            actions.setPadding(dp(16), dp(8), dp(16), dp(12));
            actions.addView(importAction(), weighted(1));
            actions.addView(new View(this), dp(10), 1);
            actions.addView(addAction(), weighted(1.25f));
            page.addView(actions);
        }
        TextView note = text("Data akun dienkripsi di perangkat ini.", 12, MUTED, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(12), dp(6), dp(12), dp(4));
        root.addView(note);
        applyInsets(page, 0, 0);
        setContentView(page);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private boolean isPreview() {
        return getPackageName().endsWith(".preview");
    }

    private void showInfo() {
        new AlertDialog.Builder(this)
                .setTitle("Muse Manager " + CURRENT_VERSION)
                .setMessage((isPreview() ? "Versi uji memiliki akun dan sesi sendiri. "
                        + "Pembaruan versi utama tidak dipasang dari sini.\n\n" : "")
                        + "Cek IP sebelum login. Untuk mengubah atau menghapus akun, "
                        + "buka menu ⋮ di kartu akun.")
                .setNegativeButton("Tutup", null)
                .setPositiveButton("Cek rilis", (d, w) -> checkUpdate(true))
                .show();
    }

    private Button addAction() {
        Button add = primary("＋ Tambah akun");
        add.setOnClickListener(v -> showEditForm(null));
        return add;
    }

    private Button importAction() {
        Button batch = button("Impor proxy");
        batch.setOnClickListener(v -> showBatchImport());
        return batch;
    }

    private LinearLayout accountCard(Account a) {
        LinearLayout card = column();
        GradientDrawable panel = rounded(CARD, 24);
        panel.setStroke(dp(1), 0xFFE5EAF2);
        card.setBackground(ripple(panel));
        card.setPadding(dp(14), dp(12), dp(12), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        card.setOnClickListener(v -> openAccount(a));

        LinearLayout top = row();
        String display = a.name.trim().isEmpty() ? "Tanpa nama" : a.name.trim();
        TextView avatar = text(display.substring(0, display.offsetByCodePoints(0, 1))
                .toUpperCase(java.util.Locale.ROOT), 19, ACCENT, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(rounded(0xFFDFECFF, 24));
        top.addView(avatar, dp(46), dp(46));
        LinearLayout details = column();
        details.setPadding(dp(12), 0, 0, 0);
        TextView name = text(display, 17, TEXT, true);
        oneLine(name);
        details.addView(name);
        String last = a.lastIpSummary();
        TextView ip = text(last.isEmpty() ? "IP belum dicek" : last, 13,
                last.isEmpty() ? MUTED : GREEN, false);
        oneLine(ip);
        details.addView(ip);
        top.addView(details, weighted(1));
        Button more = icon("⋮", "Opsi akun " + display);
        more.setOnClickListener(v -> showAccountMenu(v, a));
        top.addView(more);
        card.addView(top);
        TextView route = text(a.hasProxy() ? a.proxyType.toUpperCase(java.util.Locale.ROOT)
                + "  ·  Port " + a.port + (a.hasAuth() ? "  ·  Autentikasi" : "")
                : "Koneksi langsung", 13, MUTED, false);
        route.setPadding(dp(2), dp(10), 0, dp(12));
        card.addView(route);

        LinearLayout controls = row();
        Button open = primary("Buka Muse");
        open.setOnClickListener(v -> openAccount(a));
        Button check = button("Cek IP");
        check.setOnClickListener(v -> chooseIpCheck(a, null, false));
        controls.addView(open, weighted(1.4f));
        controls.addView(new View(this), dp(8), 1);
        controls.addView(check, weighted(1));
        card.addView(controls);
        return card;
    }

    private void showAccountMenu(View anchor, Account a) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "Edit");
        menu.getMenu().add(0, 2, 1, "Duplikat");
        menu.getMenu().add(0, 3, 2, "Hapus Sesi");
        menu.getMenu().add(0, 5, 3, "Tes Kebocoran");
        menu.getMenu().add(0, 4, 4, "Hapus Akun");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: showEditForm(a); return true;
                case 2: duplicateAccount(a); return true;
                case 3: confirmClearSession(a); return true;
                case 5: chooseIpCheck(a, null, true); return true;
                case 4: confirmDeleteAccount(a); return true;
                default: return false;
            }
        });
        menu.show();
    }

    private void confirmDeleteAccount(Account a) {
        new AlertDialog.Builder(this)
                .setTitle("Hapus akun?")
                .setMessage("Akun \"" + a.name + "\" dihapus dari daftar. "
                        + "Sesi loginnya di WebView tidak ikut terhapus otomatis.")
                .setPositiveButton("Hapus", (d, w) -> {
                    accounts.remove(a);
                    if (!saveAccounts()) return;
                    showAccountList();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ---------------------------------------------------------------- form akun

    private void showEditForm(Account existing) {
        boolean isNew = existing == null;
        // Formulir memakai salinan agar hasil cek yang terlambat tidak menimpa rute baru.
        Account a = isNew ? new Account() : existing.copy();

        editing = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(18), dp(16), dp(24));
        root.addView(formHeader(isNew ? "Tambah akun" : "Edit akun"));

        // --- seksi akun ---
        EditText name = field("Misalnya, Studio", a.name, false);
        root.addView(label("Nama akun"));
        root.addView(name);

        // --- seksi tempel proxy ---
        root.addView(sectionTitle("Koneksi"));
        root.addView(label("Tempel proxy (opsional)"));
        EditText paste = field("user:pass@host:8080", "", true);
        root.addView(paste);
        TextView pasteResult = text("", 13, MUTED, false);
        pasteResult.setPadding(0, dp(4), 0, 0);
        Button pasteBtn = button("Isi dari Tempelan");
        root.addView(pasteBtn);
        pasteResult.setVisibility(View.GONE);
        root.addView(pasteResult);

        // --- seksi proxy manual ---
        root.addView(label("Jenis proxy"));
        Spinner type = new Spinner(this);
        String[] types = {"Tanpa proxy", "HTTP", "HTTPS", "SOCKS5"};
        type.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, types));
        type.setSelection("http".equals(a.proxyType) ? 1
                : "https".equals(a.proxyType) ? 2
                : "socks5".equals(a.proxyType) ? 3 : 0);
        type.setBackground(rounded(FIELD, 16));
        type.setPadding(dp(10), dp(6), dp(10), dp(6));
        type.setMinimumHeight(dp(48));
        FrameLayout select = new FrameLayout(this);
        select.addView(type, new FrameLayout.LayoutParams(-1, -2));
        TextView down = text("⌄", 18, MUTED, true);
        down.setGravity(Gravity.CENTER);
        down.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        select.addView(down, new FrameLayout.LayoutParams(dp(44), -1, Gravity.END));
        root.addView(select);
        LinearLayout manual = column();
        root.addView(manual);
        manual.setVisibility(type.getSelectedItemPosition() == 0 ? View.GONE : View.VISIBLE);
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                manual.setVisibility(pos == 0 ? View.GONE : View.VISIBLE);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        EditText host = field("Host proxy (mis. gate.contoh.net)", a.host, false);
        manual.addView(label("Host proxy"));
        manual.addView(host);

        EditText port = field("Port (mis. 8080)", a.port > 0 ? String.valueOf(a.port) : "", false);
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        manual.addView(label("Port"));
        manual.addView(port);

        EditText user = field("Username proxy (boleh kosong)", a.username, false);
        manual.addView(label("Username proxy"));
        manual.addView(user);

        EditText pass = field("Password proxy (boleh kosong)", a.password, true);
        manual.addView(label("Password proxy"));
        LinearLayout passRow = new LinearLayout(this);
        passRow.setOrientation(LinearLayout.HORIZONTAL);
        passRow.setGravity(Gravity.CENTER_VERTICAL);
        pass.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        passRow.addView(pass);
        Button showPass = smallButton("Lihat");
        final boolean[] passVisible = {false};
        showPass.setOnClickListener(v -> {
            passVisible[0] = !passVisible[0];
            pass.setInputType(InputType.TYPE_CLASS_TEXT | (passVisible[0]
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            showPass.setText(passVisible[0] ? "Sembunyi" : "Lihat");
            pass.setSelection(pass.getText().length());
        });
        passRow.addView(showPass);
        manual.addView(passRow);
        TextView authNotice = text("Kata sandi ke proxy HTTP dan SOCKS5 biasa dikirim tanpa "
                + "enkripsi. Gunakan proxy HTTPS bila tersedia.", 13, MUTED, false);
        manual.addView(authNotice);

        LinearLayout options = column();
        options.setVisibility(View.GONE);
        Button expand = button("Pengaturan lanjutan  ⌄");
        expand.setOnClickListener(v -> {
            boolean show = options.getVisibility() != View.VISIBLE;
            options.setVisibility(show ? View.VISIBLE : View.GONE);
            expand.setText(show ? "Tutup pengaturan  ⌃" : "Pengaturan lanjutan  ⌄");
        });
        root.addView(expand);
        root.addView(options);
        // --- seksi tampilan ---
        options.addView(sectionTitle("Tampilan"));
        CheckBox desktop = new CheckBox(this);
        desktop.setText("Mode desktop (tampilan layar lebar)");
        desktop.setTextColor(TEXT);
        desktop.setTextSize(15);
        desktop.setChecked(a.desktopMode);
        desktop.setMinHeight(dp(48));
        options.addView(desktop);
        options.addView(text("Nyalakan bila halaman muse.ai sempit/susah diedit, "
                + "mis. File sistem. Bisa juga diganti dari menu ⋮ pas akun dibuka.",
                12, MUTED, false));

        // --- seksi download ---
        options.addView(sectionTitle("Download"));
        CheckBox alwaysProxy = new CheckBox(this);
        alwaysProxy.setText("Download selalu lewat proxy");
        alwaysProxy.setTextColor(TEXT);
        alwaysProxy.setTextSize(15);
        alwaysProxy.setChecked(a.downloadAlwaysProxy);
        alwaysProxy.setMinHeight(dp(48));
        options.addView(alwaysProxy);
        options.addView(text("Jika akun memakai proxy, kamu bisa memilih rute untuk setiap unduhan. "
                + "Unduhan langsung memperlihatkan IP koneksi perangkat ke server tujuan. "
                + "Nyalakan opsi ini untuk selalu memakai proxy akun.",
                12, MUTED, false));
        CheckBox kbLock = new CheckBox(this);
        kbLock.setText("Kunci keyboard (tidak pernah muncul di akun ini)");
        kbLock.setTextColor(TEXT);
        kbLock.setTextSize(15);
        kbLock.setChecked(a.keyboardLocked);
        kbLock.setMinHeight(dp(48));
        options.addView(kbLock);
        options.addView(text("Buat baca-baca/klik-klik tanpa keyboard nongol nutupin "
                + "layar. Bisa juga diganti dari tombol ⌨ pas akun dibuka.",
                12, MUTED, false));

        // --- seksi privasi / tes kebocoran (v3.11) ---
        options.addView(sectionTitle("Privasi"));
        CheckBox syncTz = new CheckBox(this);
        syncTz.setText("Samakan zona waktu & bahasa dengan proxy");
        syncTz.setTextColor(TEXT);
        syncTz.setTextSize(15);
        syncTz.setChecked(a.syncTzLang);
        syncTz.setMinHeight(dp(48));
        options.addView(syncTz);
        options.addView(text("Pilih IP dan negara di Cek IP untuk menyesuaikan zona waktu dan bahasa. "
                + "Hasilnya bergantung pada halaman dan WebView. Izin lokasi dinonaktifkan. "
                + "Tes Kebocoran belum menguji lalu lintas WebRTC.",
                12, MUTED, false));
        EditText manualTz = field("Zona waktu manual (mis. America/New_York)", a.manualTimezone, false);
        options.addView(label("Zona waktu manual (boleh kosong)"));
        options.addView(manualTz);
        EditText manualLoc = field("Bahasa manual (mis. en-US)", a.manualLocale, false);
        options.addView(label("Bahasa manual (boleh kosong)"));
        options.addView(manualLoc);

        TextView formError = text("", 14, RED, false);
        formError.setPadding(0, dp(12), 0, 0);
        formError.setVisibility(View.GONE);
        root.addView(formError);

        pasteBtn.setOnClickListener(v -> {
            pasteResult.setVisibility(View.VISIBLE);
            try {
                ProxyParser.Result r = ProxyParser.parse(paste.getText().toString());
                type.setSelection("http".equals(r.type) ? 1
                        : "https".equals(r.type) ? 2 : 3);
                host.setText(r.host);
                port.setText(String.valueOf(r.port));
                user.setText(r.username);
                pass.setText(r.password);
                paste.setText("");
                pasteResult.setTextColor(GREEN);
                pasteResult.setText("Terisi: " + r.summary() + ". " + r.note
                        + " Periksa lagi, lalu tap Simpan.");
            } catch (IllegalArgumentException e) {
                pasteResult.setTextColor(RED);
                pasteResult.setText("Tempelan tidak bisa dibaca: " + e.getMessage());
            }
        });

        Button save = primary("Simpan");
        save.setOnClickListener(v -> {
            formError.setVisibility(View.VISIBLE);
            String newName = name.getText().toString().trim();
            int sel = type.getSelectedItemPosition();
            String newType = sel == 1 ? "http" : sel == 2 ? "https" : sel == 3 ? "socks5" : "none";
            String newHost = host.getText().toString().trim();
            String p = port.getText().toString().trim();
            int newPort = 0;
            boolean portOk = true;
            if (!p.isEmpty()) {
                try { newPort = Integer.parseInt(p); } catch (NumberFormatException e) { portOk = false; }
            }
            // Validasi inline: tandai kolom yang salah, jangan simpan setengah.
            name.setError(null); host.setError(null); port.setError(null);
            if (newName.isEmpty()) {
                name.setError("Nama wajib diisi");
                formError.setText("Nama akun wajib diisi.");
                name.requestFocus();
                return;
            }
            if (!"none".equals(newType) && newHost.isEmpty()) {
                host.setError("Host wajib diisi");
                formError.setText("Proxy dipilih tapi host masih kosong.");
                host.requestFocus();
                return;
            }
            if (!"none".equals(newType) && (!portOk || newPort <= 0 || newPort > 65535)) {
                port.setError("Port 1-65535");
                formError.setText("Port proxy harus angka 1 sampai 65535.");
                port.requestFocus();
                return;
            }
            if (!paste.getText().toString().trim().isEmpty()) {
                paste.setError("Pilih Isi dari Tempelan atau kosongkan kolom ini");
                paste.requestFocus();
                return;
            }
            a.name = newName;
            a.proxyType = newType;
            a.host = newHost;
            a.port = newPort;
            a.username = user.getText().toString().trim();
            a.password = pass.getText().toString();
            a.desktopMode = desktop.isChecked();
            a.downloadAlwaysProxy = alwaysProxy.isChecked();
            a.keyboardLocked = kbLock.isChecked();
            a.syncTzLang = syncTz.isChecked();
            a.manualTimezone = manualTz.getText().toString().trim();
            a.manualLocale = manualLoc.getText().toString().trim();
            if (isNew) {
                accounts.add(a);
            } else {
                if (!a.sameRoute(existing)) {
                    a.clearLastIp();
                } else {
                    a.lastIp = existing.lastIp;
                    a.lastCountry = existing.lastCountry;
                    a.lastCountryCode = existing.lastCountryCode;
                    a.lastIpAt = existing.lastIpAt;
                }
                accounts.set(accounts.indexOf(existing), a);
            }
            if (!saveAccounts()) return;
            toast("Tersimpan");
            showAccountList();
        });
        root.addView(save);

        Button cancel = button("Batal");
        cancel.setOnClickListener(v -> showAccountList());
        root.addView(cancel);

        if (!isNew) {
            Button del = button("Hapus Akun Ini");
            del.setTextColor(RED);
            del.setOnClickListener(v -> confirmDeleteAccount(existing));
            root.addView(del);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        applyInsets(scroll, 0, 0);
        setContentView(scroll);
    }

    private TextView sectionTitle(String s) {
        TextView t = text(s, 17, TEXT, true);
        t.setPadding(0, dp(20), 0, dp(2));
        return t;
    }

    // ---------------------------------------------------------------- impor massal

    private void showBatchImport() {
        editing = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(20), dp(16), dp(16));
        root.addView(formHeader("Impor proxy"));
        root.addView(text("Tempel satu proxy per baris, lalu periksa pratinjau. "
                + "Setiap proxy valid menjadi akun baru. Duplikat dilewati. "
                + "Kata sandi ke proxy HTTP dan SOCKS5 biasa dikirim tanpa enkripsi.", 15, MUTED, false));

        EditText input = new EditText(this);
        input.setHint("user:pass@host:8080\nuser:pass@host:1080\nhttps://token.host:7149");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        protectInput(input);
        input.setMinLines(6);
        input.setTextSize(15);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = dp(18);
        input.setLayoutParams(inputLp);
        input.setGravity(Gravity.TOP);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setBackground(rounded(FIELD, 16));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(input);

        TextView result = text("", 13, MUTED, false);
        result.setPadding(0, dp(8), 0, dp(8));

        final BatchImport.BatchResult[] pending = new BatchImport.BatchResult[1];
        Button create = primary("Buat Akun");
        create.setEnabled(false);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                pending[0] = null;
                result.setText("");
                create.setEnabled(false);
                create.setText("Buat Akun");
            }
            @Override public void afterTextChanged(Editable s) {}
        });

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
            if (!saveAccounts()) return;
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
        copy.desktopMode = a.desktopMode;
        copy.downloadAlwaysProxy = a.downloadAlwaysProxy;
        copy.keyboardLocked = a.keyboardLocked;
        copy.syncTzLang = a.syncTzLang;
        copy.manualTimezone = a.manualTimezone;
        copy.manualLocale = a.manualLocale;
        // lastIp sengaja kosong: salinan belum pernah dicek.
        accounts.add(copy);
        if (!saveAccounts()) return;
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
                            toast("Gagal menghapus sesi. Tutup akun dan coba lagi.");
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
                    if (isFinishing() || isDestroyed()) return;
                    if (isPreview()) {
                        toast(rel == null ? "Belum ada APK rilis." :
                                "Rilis utama " + rel.tagName + ". Versi uji tetap terpisah.");
                    } else if (rel != null && UpdateChecker.compareVersions(rel.version, CURRENT_VERSION) > 0) {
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
        root.setBackgroundColor(BG);

        // Tombol utama tetap muat pada lebar 320dp. Aksi lain tersedia di menu.
        routeReady = false;
        loadFailed = false;
        LinearLayout bar = row();
        bar.setBackgroundColor(CARD);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        Button back = icon("‹", "Kembali ke daftar akun");
        back.setOnClickListener(v -> showAccountList());
        bar.addView(back);
        TextView title = text(a.name, 16, TEXT, true);
        title.setPadding(dp(10), 0, dp(6), 0);
        oneLine(title);
        bar.addView(title, weighted(1));
        Button upload = icon("↑", "Upload file");
        upload.setOnClickListener(v -> triggerUpload(a));
        bar.addView(upload);
        Button reload = icon("↻", "Muat ulang");
        reload.setOnClickListener(v -> { if (routeReady && webView != null) webView.reload(); });
        bar.addView(reload);
        Button overflow = icon("⋮", "Menu halaman");
        overflow.setOnClickListener(v -> showWebViewMenu(v, a));
        bar.addView(overflow);
        root.addView(bar);

        loadProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loadProgress.setMax(100);
        loadProgress.setProgress(0);
        loadProgress.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        root.addView(loadProgress);

        statusBar = text("Menyiapkan…", 12, MUTED, false);
        statusBar.setBackgroundColor(CARD);
        statusBar.setPadding(dp(10), dp(3), dp(10), dp(5));
        statusBar.setMaxLines(2);
        statusBar.setEllipsize(TextUtils.TruncateAt.END);
        statusBar.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Status koneksi").setMessage(statusBar.getText())
                .setPositiveButton("Tutup", null).show());
        root.addView(statusBar);

        webView = new WebView(this);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        // Keyboard (v3.8): bisa fokus, tidak auto-fokus di awal;
        // penjaga hanya menahan autofocus halaman, tap pengguna bebas.
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.clearFocus();
        FrameLayout webWrap = new FrameLayout(this);
        webWrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        webWrap.addView(webView);
        mouseMode = false;
        mouseOverlay = new MouseOverlay(this, new MouseOverlay.Listener() {
            @Override public void onCursorClick(float x, float y) {
                dispatchWebClick(x, y, false);
            }
            @Override public void onCursorLongClick(float x, float y) {
                dispatchWebClick(x, y, true);
            }
            @Override public void onScrollBy(float dy) {
                if (webView != null) webView.scrollBy(0, Math.round(-dy));
            }
            @Override public void onZoomBy(float factor) {
                if (webView != null) webView.zoomBy(factor);
            }
        });
        mouseOverlay.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        webWrap.addView(mouseOverlay);
        root.addView(webWrap);
        installKeyboardDiscipline(a);
        applyInsets(root, 0, 0);
        setContentView(root);

        final WebView opened = webView;
        boolean multiProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        if (multiProfile) {
            try {
                WebViewCompat.setProfile(opened, a.profileName());
                sessionCookies = WebViewCompat.getProfile(opened).getCookieManager();
            } catch (RuntimeException e) {
                setStatus("Profil akun tidak bisa dibuka. Kembali ke daftar dan coba lagi.");
                return;
            }
        } else {
            sessionCookies = CookieManager.getInstance();
            toast("WebView ini belum mendukung profil terpisah. Login ulang saat ganti akun.");
        }

        WebSettings s = webView.getSettings();
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        // Mode desktop per akun (v3.3); UA default disimpan buat balik mobile.
        if (defaultUserAgent == null) defaultUserAgent = s.getUserAgentString();
        s.setUserAgentString(a.desktopMode ? DESKTOP_UA : defaultUserAgent);
        // Latency v3.2: cache default (pakai cache HTTP), gambar langsung
        // dimuat, safe browsing tetap nyala, render hardware.
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setLoadsImagesAutomatically(true);
        s.setBlockNetworkImage(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            s.setSafeBrowsingEnabled(true);
        }
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setInitialScale(0); // 0 = skala default WebView
        // Media (video hasil generate) boleh autoplay seperti sebelumnya.
        s.setMediaPlaybackRequiresUserGesture(false);
        // GPS selalu mati (v3.11): lokasi asli tidak boleh bocor ke halaman.
        s.setGeolocationEnabled(false);
        // setAcceptThirdPartyCookies diterapkan pada WebView yang bersangkutan.
        sessionCookies.setAcceptCookie(true);
        sessionCookies.setAcceptThirdPartyCookies(webView, true);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                // GPS selalu ditolak (v3.11), tanpa dialog.
                callback.invoke(origin, false, false);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // Versi uji tidak meminta izin kamera atau mikrofon di manifest.
                request.deny();
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (view == webView && loadProgress != null) {
                    loadProgress.setProgress(newProgress);
                    loadProgress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (view != webView || !routeReady || loadFailed || pendingPicker != null
                        || !UploadFinder.isMuseUrl(view.getUrl())) return false;
                pendingPicker = new UploadRequest();
                fileChooserCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                // Izin baca URI hasil pilihan diteruskan ke WebView (v3.5).
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                // Accept types halaman bisa berupa ekstensi (.pdf) yang
                // bukan MIME valid buat ACTION_GET_CONTENT; saring yang
                // berbentuk MIME saja, sisanya jatuh ke */* (v3.5).
                String[] accept = params.getAcceptTypes();
                java.util.List<String> mimes = new ArrayList<>();
                if (accept != null) {
                    for (String t : accept) {
                        if (t != null && t.trim().contains("/")) mimes.add(t.trim());
                    }
                }
                intent.setType(mimes.size() == 1 ? mimes.get(0) : "*/*");
                if (mimes.size() > 1) {
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            mimes.toArray(new String[0]));
                }
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(Intent.createChooser(intent, "Pilih file"),
                            pendingPicker.code);
                } catch (Exception e) {
                    fileChooserCallback = null;
                    pendingPicker = null;
                    toast("Pemilih file tidak tersedia.");
                    return false;
                }
                return true;
            }
        });
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (webView == opened && activeAccount == a && routeReady) {
                startDownload(url, userAgent, contentDisposition, mimeType);
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url,
                                      android.graphics.Bitmap favicon) {
                if (view != webView) return;
                pageGeneration++;
                loadFailed = false;
                // Blokir GPS/WebRTC + samakan zona/bahasa sedini mungkin.
                injectLeakGuard(view, a);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != webView || loadFailed) return;
                lastNavigationMs = System.currentTimeMillis();
                staleHintShown = false;
                if (activeAccount == a) {
                    // Hint sekali per sesi per akun (v3.5): di File sistem
                    // tampilan mobile tombol upload/edit sering tidak
                    // kelihatan; Mode desktop biasanya menampilkannya.
                    boolean hint = UploadFinder.shouldHintDesktop(
                            url, a.desktopMode, libraryHinted.contains(a.name));
                    if (hint) libraryHinted.add(a.name);
                    setStatus(statusPrefix(a) + " • " + (url == null ? "" : Uri.parse(url).getHost()) + (hint
                            ? " • Tip: Mode desktop buat tombol upload/edit" : ""));
                }
                // Halaman tanpa meta viewport dirender selebar desktop lalu
                // dikecilkan paksa (susah diedit). Suntik viewport mobile
                // HANYA bila halaman belum punya; tanpa JS bridge.
                view.evaluateJavascript(keyboardGuardJs(a.keyboardLocked), null);
                injectLeakGuard(view, a);
                view.evaluateJavascript(
                        "(function(){if(!document.querySelector('meta[name=viewport]')){"
                        + "var m=document.createElement('meta');m.name='viewport';"
                        + "m.content='width=device-width, initial-scale=1';"
                        + "document.head.appendChild(m);}})()", null);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url,
                                               boolean isReload) {
                if (view != webView) return;
                pageGeneration++;
                // Navigasi SPA juga dihitung, biar hint basi tidak salah tembak.
                lastNavigationMs = System.currentTimeMillis();
                staleHintShown = false;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && activeAccount == a && view == webView) {
                    loadFailed = true;
                    // Fail-closed: tampilkan error, JANGAN matikan proxy diam-diam.
                    setStatus("Halaman gagal dimuat. Periksa koneksi dan muat ulang.");
                }
            }
        });

        lastNavigationMs = System.currentTimeMillis();
        staleHintShown = false;
        staleHandler.removeCallbacks(staleChecker);
        staleHandler.postDelayed(staleChecker, 60000);
        if (multiProfile) {
            prepareRoute(a, opened);
        } else {
            // Tunggu callback penghapusan cookie sebelum memuat akun berikut.
            setStatus("Membersihkan sesi sebelumnya…");
            WebStorage.getInstance().deleteAllData();
            sessionCookies.removeAllCookies(removed -> {
                if (webView == opened && activeAccount == a) prepareRoute(a, opened);
            });
        }
    }

    private String statusPrefix(Account a) {
        return a.hasProxy() ? "Proxy " + a.proxyType.toUpperCase(java.util.Locale.ROOT)
                : "Tanpa proxy";
    }

    private void prepareRoute(Account a, WebView opened) {
        try {
            applyProxyThenLoad(a, opened);
        } catch (RuntimeException e) {
            routeReady = false;
            stopBridge();
            setStatus("Gagal mengatur koneksi. Periksa proxy dan buka ulang akun.");
        }
    }

    private void applyProxyThenLoad(Account a, WebView opened) {
        Runnable load = () -> {
            if (webView != opened || activeAccount != a) return;
            routeReady = true;
            setStatus(statusPrefix(a) + " • Memuat muse.ai…");
            opened.loadUrl(HOME_URL);
        };
        if (!a.hasProxy()) {
            if (!"none".equals(a.proxyType)) {
                setStatus("Konfigurasi proxy tidak lengkap. Periksa pengaturan akun.");
                return;
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                ProxyController.getInstance().clearProxyOverride(mainExecutor, load);
            } else {
                load.run();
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
            String host = a.host.contains(":") && !a.host.startsWith("[")
                    ? "[" + a.host + "]" : a.host;
            proxyRule = "https://" + host + ":" + a.port;
        } else {
            final int localPort;
            try {
                bridge = new LocalProxyBridge(a.proxyType, a.host, a.port, a.username, a.password);
                localPort = bridge.start();
            } catch (Exception e) {
                setStatus("Koneksi proxy gagal. Halaman tidak dimuat.");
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
        ProxyController.getInstance().setProxyOverride(builder.build(), mainExecutor, load);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        UploadRequest request = pendingPicker;
        if (request == null || request.code != requestCode) return;
        pendingPicker = null;
        ValueCallback<Uri[]> callback = fileChooserCallback;
        fileChooserCallback = null;
        List<Uri> picked = new ArrayList<>();
        if (resultCode == RESULT_OK && data != null && request.current()) {
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    picked.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                picked.add(data.getData());
            }
        }
        for (Uri uri : picked) {
            if (!safeSelectedFile(uri)) {
                picked = new ArrayList<>();
                toast("Pilihan file tidak valid.");
                break;
            }
        }
        if (callback != null) {
            callback.onReceiveValue(picked.isEmpty() ? null : picked.toArray(new Uri[0]));
        } else if (!picked.isEmpty()) {
            injectPickedFiles(request, picked);
        }
    }

    boolean safeSelectedFile(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null) return false;
        return !(getPackageName() + ".fileprovider").equalsIgnoreCase(uri.getHost());
    }

    /**
     * Aksi Upload toolbar (v3.6): pemilih file Android dibuka LANGSUNG,
     * tanpa menunggu JS halaman (v3.5 lama karena halaman lewat proxy
     * sibuk/basi). File terpilih disuntik ke input halaman sesudahnya.
     */
    private void triggerUpload(Account a) {
        if (!routeReady || webView == null || activeAccount != a) {
            toast("Buka akunnya dulu baru upload");
            return;
        }
        String url = webView.getUrl();
        if (!UploadFinder.isMuseUrl(url)) {
            toast("Upload hanya buat halaman muse.ai");
            return;
        }
        if (pendingPicker != null || loadFailed) return;
        pendingPicker = new UploadRequest();
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(Intent.createChooser(intent, "Pilih file"),
                    pendingPicker.code);
        } catch (Exception e) {
            pendingPicker = null;
            toast("Pemilih file tidak tersedia.");
        }
    }

    /**
     * Cara lama (v3.5): cari input/tombol upload di DOM lalu klik lewat
     * evaluateJavascript; klik input memicu onShowFileChooser. Tetap
     * disediakan di menu ⋮ dan buat file >60MB.
     */
    private void triggerUploadLegacy(Account a) {
        if (!routeReady || webView == null || activeAccount != a) {
            toast("Buka akunnya dulu baru upload");
            return;
        }
        String url = webView.getUrl();
        if (!UploadFinder.isMuseUrl(url)) {
            toast("Upload hanya buat halaman muse.ai");
            return;
        }
        webView.evaluateJavascript(UploadFinder.JS, value -> {
            String status = value == null ? "" : value.replace("\"", "").trim();
            if ("input".equals(status) || "button".equals(status)) {
                setStatus(statusPrefix(a) + " \u2022 membuka pemilih file\u2026");
            } else {
                toast("Tombol upload tidak ditemukan di halaman ini. "
                        + "Coba nyalakan Mode desktop lalu tap Upload lagi.");
            }
        });
    }

    private static class PickedFile {
        String name;
        String mime;
        byte[] bytes;
    }

    /**
     * Suntik file terpilih ke input[type=file] halaman (v3.6): baca byte
     * via ContentResolver di thread latar, kirim base64 per 256KB lewat
     * evaluateJavascript berurutan, rakit File+DataTransfer di halaman.
     * Total >60MB = peringatan + cara lama. Input tidak ketemu = URI
     * dibuang agar file tidak pernah dicoba ulang di halaman berikutnya.
     */
    private void injectPickedFiles(UploadRequest request, List<Uri> uris) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Menyiapkan file\u2026");
        progress.setMessage("Membaca file terpilih\u2026");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            List<PickedFile> files = new ArrayList<>();
            long total = 0;
            String error = null;
            for (Uri uri : uris) {
                try {
                    PickedFile f = readPickedFile(uri, UploadInjector.MAX_INJECT_BYTES - total);
                    total += f.bytes.length;
                    files.add(f);
                    if (UploadInjector.shouldUseLegacy(total)) break;
                } catch (Exception e) {
                    error = "Gagal membaca file terpilih.";
                    break;
                }
            }
            final long totalBytes = total;
            final String readError = error;
            runOnUiThread(() -> {
                if (!request.current()) {
                    progress.dismiss();
                    return;
                }
                if (readError != null) {
                    progress.dismiss();
                    toast("Gagal membaca file: " + readError);
                    return;
                }
                if (UploadInjector.shouldUseLegacy(totalBytes)) {
                    progress.dismiss();
                    toast("File terlalu besar buat jalur cepat (>60MB), "
                            + "pakai cara lama ya");
                    triggerUploadLegacy(request.account);
                    return;
                }
                webView.evaluateJavascript(UploadInjector.JS_FIND_INPUT, value -> {
                    String status = value == null ? "" : value.replace("\"", "").trim();
                    if (!"input".equals(status)) {
                        progress.dismiss();
                        toast("Kolom upload tidak ditemukan. Pilih ulang file setelah halaman siap.");
                        return;
                    }
                    sendFileChunks(request, files, 0, 0, 0, totalBytes, progress);
                });
            });
        }, "upload-inject").start();
    }

    /** Kirim potongan base64 berurutan: file ke-fi, potongan ke-ci. */
    private void sendFileChunks(UploadRequest request, List<PickedFile> files, int fi, int ci,
                                long sentBytes, long totalBytes,
                                ProgressDialog progress) {
        if (!request.current()) {
            progress.dismiss();
            return;
        }
        if (fi >= files.size()) {
            webView.evaluateJavascript(UploadInjector.JS_FINISH, value -> {
                progress.dismiss();
                String status = value == null ? "" : value.replace("\"", "").trim();
                if (!request.current()) return;
                if (status.startsWith("ok:")) {
                    toast("File masuk ke halaman, upload jalan\u2026");
                    setStatus(statusPrefix(request.account) + " \u2022 " + status.substring(3)
                            + " file diserahkan ke halaman, menunggu upload\u2026");
                } else if ("none".equals(status)) {
                    toast("Input upload hilang dari halaman. "
                            + "Reload lalu tap Upload lagi.");
                } else {
                    toast("Upload gagal disiapkan. Coba menu \u22ee Upload file (cara lama).");
                }
            });
            return;
        }
        PickedFile f = files.get(fi);
        if (ci == 0) {
            progress.setMessage("Menyiapkan " + f.name + "\u2026");
            webView.evaluateJavascript(UploadInjector.jsBeginFile(f.name, f.mime),
                    v -> sendFileChunks(request, files, fi, 1, sentBytes, totalBytes, progress));
            return;
        }
        int chunkIndex = ci - 1;
        int chunks = UploadInjector.chunkCount(f.bytes.length);
        if (chunkIndex >= chunks) {
            sendFileChunks(request, files, fi + 1, 0, sentBytes, totalBytes, progress);
            return;
        }
        int len = UploadInjector.chunkLength(f.bytes.length, chunkIndex);
        int off = chunkIndex * UploadInjector.CHUNK_BYTES;
        String b64 = android.util.Base64.encodeToString(
                f.bytes, off, len, android.util.Base64.NO_WRAP);
        long newSent = sentBytes + len;
        if (totalBytes > 0) {
            progress.setProgress((int) (newSent * 100 / totalBytes));
        }
        webView.evaluateJavascript(UploadInjector.jsChunk(b64),
                v -> sendFileChunks(request, files, fi, ci + 1, newSent, totalBytes, progress));
    }

    /** Baca satu URI terpilih; nama+MIME dari provider, batas byte dijaga. */
    private PickedFile readPickedFile(Uri uri, long maxBytes) throws Exception {
        ContentResolver resolver = getContentResolver();
        PickedFile f = new PickedFile();
        f.mime = resolver.getType(uri);
        if (f.mime == null || f.mime.isEmpty()) f.mime = "application/octet-stream";
        f.name = null;
        try (Cursor c = resolver.query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) f.name = c.getString(idx);
            }
        }
        if (f.name == null || f.name.isEmpty()) {
            String seg = uri.getLastPathSegment();
            f.name = (seg == null || seg.isEmpty()) ? "file" : seg;
        }
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) throw new Exception("file tidak bisa dibuka");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                // Berhenti baca begitu lewat batas: pemanggil jatuh ke
                // cara lama, memori tidak meledak.
                if (out.size() > maxBytes) break;
            }
            f.bytes = out.toByteArray();
        }
        return f;
    }


    // ---------------------------------------------------------------- keyboard + mouse (v3.7, keyboard diperbaiki v3.8)

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null && focus != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        } catch (Exception ignored) {}
    }

    /**
     * JS penjaga keyboard (v3.8, logika di KeyboardGuard): hanya
     * menahan autofocus halaman di 2 detik pertama sebelum ada gestur
     * pengguna. Setelah pengguna tap di mana pun, fokus kolom ketik
     * tidak pernah di-blur lagi — v3.7 terlalu agresif sampai keyboard
     * tidak pernah muncul (kolom chat SPA/contenteditable ikut kena).
     */
    private String keyboardGuardJs(boolean locked) {
        return KeyboardGuard.guardJs(locked);
    }

    /** Keyboard sedang tampil? Best-effort; API <30 anggap tampil. */
    private boolean isKeyboardVisible() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsets insets =
                        getWindow().getDecorView().getRootWindowInsets();
                if (insets != null) {
                    return insets.isVisible(
                            android.view.WindowInsets.Type.ime());
                }
            }
        } catch (Exception ignored) {}
        return true;
    }

    /** Minta IME tampil di WebView, dicoba dua kali (fokus halaman
     *  kadang baru beres sesaat setelah tap/klik kursor). */
    private void showKeyboardSoon() {
        if (webView == null) return;
        webView.requestFocus();
        Runnable show = () -> {
            if (webView == null) return;
            try {
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(webView,
                            InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Exception ignored) {}
        };
        webView.postDelayed(show, 200);
        webView.postDelayed(show, 500);
    }

    /**
     * Paksa tampilkan keyboard (tekan lama ⌨ / menu ⋮): buka kunci
     * bila terkunci, fokuskan kolom ketik terakhir/pertama lewat JS,
     * lalu minta IME tampil. Jalan keluar kalau keyboard bandel.
     */
    private void forceShowKeyboard(Account a) {
        if (a.keyboardLocked) {
            a.keyboardLocked = false;
            if (!saveAccounts()) return;
            toast("⌨ Kunci keyboard dibuka");
        }
        if (webView == null) return;
        webView.evaluateJavascript(keyboardGuardJs(false), null);
        webView.evaluateJavascript(KeyboardGuard.forceFocusJs(), value -> {
            if (value == null || !value.contains("ok")) {
                toast("⌨ Kolom ketik tidak ketemu di halaman ini");
            }
        });
        showKeyboardSoon();
    }

    /**
     * Sisi native keyboard (v3.8, permisif): tap di luar kolom ketik
     * hanya menutup IME bila keyboard memang tampil dan tidak ada
     * fokus editable yang baru (<1 detik). TIDAK ada clearFocus/blur
     * lagi — itu yang di v3.7 melawan fokus halaman sampai keyboard
     * tidak pernah muncul. Kunci nyala = tiap sentuhan menutup IME.
     */
    private void installKeyboardDiscipline(Account a) {
        webView.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                touchDownX = e.getX();
                touchDownY = e.getY();
                touchDownMs = System.currentTimeMillis();
                // WebView harus pegang fokus native supaya tap kolom
                // ketik bisa memunculkan IME.
                v.requestFocus();
                if (a.keyboardLocked) hideKeyboard();
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    && activeAccount == a && webView != null) {
                long dur = System.currentTimeMillis() - touchDownMs;
                float dist = VirtualMouse.distance(
                        touchDownX, touchDownY, e.getX(), e.getY());
                if (VirtualMouse.classify(dur, dist)
                        == VirtualMouse.Gesture.TAP) {
                    if (a.keyboardLocked) {
                        hideKeyboard();
                        webView.evaluateJavascript(
                                "if(document.activeElement)"
                                + "document.activeElement.blur();", null);
                    } else {
                        webView.evaluateJavascript(
                                KeyboardGuard.tapProbeJs(
                                        e.getX(), e.getY(),
                                        v.getWidth(), v.getHeight()),
                                value -> {
                                    boolean editable = value != null
                                            && value.contains("editable");
                                    boolean recent = value != null
                                            && value.contains("recent");
                                    long sinceFocus = recent
                                            ? 0 : Long.MAX_VALUE;
                                    if (KeyboardGuard
                                            .shouldHideOnTapOutside(
                                                    false, editable,
                                                    isKeyboardVisible(),
                                                    sinceFocus)) {
                                        hideKeyboard();
                                    }
                                });
                    }
                }
            }
            return false; // sentuhan tetap diteruskan ke WebView
        });
    }

    private void toggleKeyboardLock(Account a) {
        a.keyboardLocked = !a.keyboardLocked;
        if (!saveAccounts()) return;
        if (webView != null) {
            webView.evaluateJavascript(keyboardGuardJs(a.keyboardLocked), null);
        }
        if (a.keyboardLocked) {
            hideKeyboard();
            if (webView != null) webView.evaluateJavascript(
                    "if(document.activeElement)"
                    + "document.activeElement.blur();", null);
            toast("⌨ Keyboard dikunci: tidak akan muncul di akun ini "
                    + "(tekan lama ⌨ buat memaksa tampil)");
        } else {
            toast("⌨ Kunci keyboard mati: tap kolom ketik buat ngetik");
        }
    }

    private void toggleMouseMode(Account a) {
        mouseMode = !mouseMode;
        if (mouseOverlay != null) mouseOverlay.setMouseEnabled(mouseMode);
        if (mouseMode) {
            hideKeyboard();
            toast("🖱 Mode mouse nyala: geser jari = gerak kursor, tap = klik, "
                    + "tahan = klik kanan, strip kanan/dua jari = scroll, "
                    + "cubit = zoom");
            mouseHintShown = true;
        } else {
            toast("🖱 Mode mouse mati, sentuhan normal lagi");
        }
    }

    /**
     * Klik sintetis di posisi kursor: DOWN/UP langsung ke WebView.
     * Long click menahan DOWN ~650ms supaya menu konteks halaman muncul.
     * Klik kursor di kolom ketik membuka keyboard (v3.8): WebView
     * diminta fokus native dulu, lalu titik kursor diprobe; bila
     * editable dan tidak dikunci, IME diminta tampil eksplisit —
     * sentuhan sintetis saja kadang tidak cukup buat WebView.
     */
    private void dispatchWebClick(float x, float y, boolean longClick) {
        if (webView == null) return;
        webView.requestFocus();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now,
                MotionEvent.ACTION_DOWN, x, y, 0);
        webView.dispatchTouchEvent(down);
        down.recycle();
        Runnable sendUp = () -> {
            if (webView == null) return;
            MotionEvent up = MotionEvent.obtain(now, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_UP, x, y, 0);
            webView.dispatchTouchEvent(up);
            up.recycle();
        };
        if (longClick) {
            new Handler(Looper.getMainLooper()).postDelayed(sendUp, 650);
        } else {
            sendUp.run();
            final Account a = activeAccount;
            if (a != null && !a.keyboardLocked) {
                webView.evaluateJavascript(
                        KeyboardGuard.tapProbeJs(x, y,
                                webView.getWidth(), webView.getHeight()),
                        value -> {
                            if (value != null
                                    && value.contains("editable")) {
                                showKeyboardSoon();
                            }
                        });
            }
        }
    }

    /** Menu ⋮ di toolbar WebView: ganti Mode desktop tanpa keluar akun. */
    private void showWebViewMenu(View anchor, Account a) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 11, 0, "Cek IP");
        menu.getMenu().add(0, 12, 0, "Beranda Muse");
        menu.getMenu().add(0, 4, 0, "Upload file");
        menu.getMenu().add(0, 5, 0, "⬆ Upload file (cara lama)");
        menu.getMenu().add(0, 1, 1, a.desktopMode
                ? "Mode desktop: Nyala (tap buat matikan)"
                : "Mode desktop: Mati (tap buat nyalakan)");
        menu.getMenu().add(0, 6, 2, mouseMode
                ? "🖱 Mode mouse: Nyala (tap buat matikan)"
                : "🖱 Mode mouse: Mati (tap buat nyalakan)");
        menu.getMenu().add(0, 7, 3, a.keyboardLocked
                ? "⌨ Kunci keyboard: Nyala (tap buat matikan)"
                : "⌨ Kunci keyboard: Mati (tap buat nyalakan)");
        menu.getMenu().add(0, 8, 4, "⌨ Tampilkan keyboard");
        menu.getMenu().add(0, 9, 5, "Tes Kebocoran");
        menu.getMenu().add(0, 10, 6, a.syncTzLang
                ? "Zona waktu & bahasa ikut proxy: Nyala (tap buat matikan)"
                : "Zona waktu & bahasa ikut proxy: Mati (tap buat nyalakan)");
        menu.getMenu().add(0, 2, 7, "Reload halaman");
        menu.getMenu().add(0, 3, 8, "Kembali ke daftar akun");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 11:
                    chooseIpCheck(a, statusBar, false);
                    return true;
                case 12:
                    if (routeReady && webView != null) webView.loadUrl(HOME_URL);
                    return true;
                case 4:
                    triggerUpload(a);
                    return true;
                case 5:
                    triggerUploadLegacy(a);
                    return true;
                case 1:
                    a.desktopMode = !a.desktopMode;
                    if (!saveAccounts()) return true;
                    if (routeReady && webView != null) {
                        webView.getSettings().setUserAgentString(
                                a.desktopMode ? DESKTOP_UA : defaultUserAgent);
                        toast(a.desktopMode ? "Mode desktop nyala, memuat ulang…"
                                : "Mode mobile, memuat ulang…");
                        webView.reload();
                    }
                    return true;
                case 6:
                    toggleMouseMode(a);
                    return true;
                case 7:
                    toggleKeyboardLock(a);
                    return true;
                case 8:
                    forceShowKeyboard(a);
                    return true;
                case 9:
                    chooseIpCheck(a, null, true);
                    return true;
                case 10:
                    a.syncTzLang = !a.syncTzLang;
                    if (!saveAccounts()) return true;
                    toast(a.syncTzLang
                            ? "Zona waktu & bahasa ikut proxy, memuat ulang…"
                            : "Zona waktu & bahasa HP lagi, memuat ulang…");
                    if (routeReady && webView != null) webView.reload();
                    return true;
                case 2:
                    if (routeReady && webView != null) webView.reload();
                    return true;
                case 3:
                    showAccountList();
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    /**
     * Unduh file dari WebView (v3.4: pilihan rute per download).
     * Akun berproxy + setting "selalu lewat proxy" mati = dialog dulu:
     * Lewat Proxy (memakai kuota proxy) atau Langsung (cepat,
     * IP asli + cookie terlihat server tujuan). Akun tanpa proxy atau
     * setting nyala = tanpa dialog.
     */
    private void startDownload(String url, String userAgent,
                               String contentDisposition, String mimeType) {
        final Account a = activeAccount;
        if (a == null || !routeReady) {
            toast("Download dibatalkan: tidak ada akun aktif");
            return;
        }
        // blob:/data: (v3.9): byte-nya sudah di memori halaman, tidak
        // ada jaringan sama sekali — tanpa dialog rute proxy, kuota
        // proxy tidak kepotong, IP/cookie tidak ke mana-mana.
        if (BlobDownloader.isBlobUrl(url)) {
            startBlobDownload(a, url, contentDisposition, mimeType);
            return;
        }
        if (BlobDownloader.isDataUrl(url)) {
            startDataDownload(a, url, contentDisposition, mimeType);
            return;
        }
        if (url == null || !url.startsWith("https://")) {
            toast("Unduhan jaringan memerlukan HTTPS.");
            return;
        }
        Downloader.Route route = Downloader.decideRoute(a.hasProxy(), a.downloadAlwaysProxy);
        if (route == Downloader.Route.ASK) {
            String host = "Tidak diketahui";
            try {
                String h = new java.net.URI(url).getHost();
                if (h != null && !h.isEmpty()) host = h;
            } catch (Exception ignored) { return; }
            String fileHint = Downloader.fileNameFrom(contentDisposition, url, mimeType);
            new AlertDialog.Builder(this)
                    .setTitle("Download file")
                    .setMessage(fileHint + "\nDari: " + host + "\n\n"
                            + "Lewat proxy memakai kuota proxy. Unduhan langsung memperlihatkan "
                            + "IP koneksi perangkat ke server tujuan.\n\n"
                            + "Kedua rute dapat menyertakan cookie akun untuk URL HTTPS awal.")
                    .setPositiveButton("Lewat Proxy", (d, w) ->
                            doDownload(a, url, userAgent, mimeType, true))
                    .setNeutralButton("Langsung", (d, w) ->
                            doDownload(a, url, userAgent, mimeType, false))
                    .setNegativeButton("Batal", null)
                    .show();
        } else {
            doDownload(a, url, userAgent, mimeType, route == Downloader.Route.PROXY);
        }
    }

    private void doDownload(Account a, String url, String userAgent,
                            String mimeType, boolean viaProxy) {
        if (activeAccount != a || sessionCookies == null || !routeReady) return;
        final String cookie = sessionCookies.getCookie(url);
        if (!viaProxy && a.hasProxy()) {
            toast("Download langsung (tanpa proxy)…");
        }
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle(viaProxy && a.hasProxy()
                ? "Mengunduh lewat proxy " + a.name
                : "Mengunduh langsung (tanpa proxy)");
        progress.setMessage("Menyiapkan…");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();

        new Thread(() -> {
            MediaStoreSink sink = new MediaStoreSink();
            try {
                Downloader.Result r = Downloader.download(a, url, cookie, userAgent, mimeType,
                        sink, (done, total) -> runOnUiThread(() -> {
                            if (total > 0) {
                                progress.setProgress((int) (done * 100 / total));
                                progress.setMessage(r0(done) + " dari " + r0(total));
                            } else {
                                progress.setIndeterminate(true);
                                progress.setMessage(r0(done) + " terunduh…");
                            }
                        }), viaProxy);
                runOnUiThread(() -> {
                    progress.dismiss();
                    toast("Download selesai: " + r.fileName + " (folder Downloads)");
                    setStatus("Download selesai: " + r.fileName);
                    showDownloadDoneDialog(sink, r.fileName);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    toast("Download gagal. Periksa koneksi atau ruang penyimpanan.");
                    setStatus("Download gagal."
                            + (viaProxy && a.hasProxy()
                                    ? " — tidak dialihkan ke koneksi langsung." : ""));
                });
            }
        }, "download-file").start();
    }

    /**
     * Download blob: (v3.9). JS fetch blob-nya, native menarik per
     * potongan base64 256KB dan menulis streaming ke Downloads.
     * Semua lokal: tanpa jaringan, tanpa dialog rute proxy.
     */
    private boolean blobDownloadBusy;

    private void startBlobDownload(Account a, String url,
                                   String contentDisposition, String mimeHint) {
        if (webView == null) {
            toast("Download GAGAL: halaman tidak terbuka");
            return;
        }
        if (blobDownloadBusy) {
            toast("Download dari halaman masih jalan, tunggu selesai dulu");
            return;
        }
        blobDownloadBusy = true;
        toast("Mengambil file dari halaman (tanpa jaringan)…");
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Mengunduh dari halaman (tanpa jaringan)");
        progress.setMessage("Menyiapkan…");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();
        final long deadline = System.currentTimeMillis() + 60_000;
        webView.evaluateJavascript(BlobDownloader.jsStart(url), value ->
                pollBlobReady(a, contentDisposition, mimeHint, progress, deadline));
    }

    private void pollBlobReady(Account a, String contentDisposition, String mimeHint,
                               ProgressDialog progress, long deadline) {
        if (webView == null) {
            finishBlobDownload(progress, null,
                    "halaman tertutup di tengah download");
            return;
        }
        webView.evaluateJavascript(BlobDownloader.JS_STATUS, value -> {
            String status = BlobDownloader.unquoteJsResult(value);
            if (status != null && status.startsWith("ready:")) {
                String[] parts = status.split(":", 4);
                long size;
                String type = "";
                String suggested = "";
                try {
                    size = Long.parseLong(parts[1]);
                    if (parts.length > 2) {
                        type = java.net.URLDecoder.decode(parts[2], "UTF-8");
                    }
                    if (parts.length > 3) {
                        suggested = java.net.URLDecoder.decode(parts[3], "UTF-8");
                    }
                } catch (Exception e) {
                    finishBlobDownload(progress, null, "status file tidak terbaca");
                    return;
                }
                if (BlobDownloader.exceedsCap(size)) {
                    finishBlobDownload(progress, null,
                            "file " + r0(size) + " terlalu besar buat download"
                            + " dari halaman (batas 200 MB)");
                    return;
                }
                String mime = type.isEmpty() ? mimeHint : type;
                String fileName = BlobDownloader.fileNameFor(
                        contentDisposition, suggested, mime);
                MediaStoreSink sink = new MediaStoreSink();
                java.io.OutputStream out;
                try {
                    out = sink.open(fileName, mime, size);
                } catch (Exception e) {
                    finishBlobDownload(progress, null, "Penyimpanan file gagal.");
                    return;
                }
                pullBlobChunk(progress, sink, out, fileName, size, 0);
            } else if (status != null && status.startsWith("error:")) {
                finishBlobDownload(progress, null,
                        "halaman gagal membaca file");
            } else if (status == null || status.equals("none")) {
                finishBlobDownload(progress, null,
                        "file di halaman hilang (halaman mungkin reload),"
                        + " coba download lagi");
            } else if (System.currentTimeMillis() > deadline) {
                finishBlobDownload(progress, null,
                        "halaman lama menyiapkan file (>60 detik),"
                        + " coba download lagi");
            } else {
                new Handler(Looper.getMainLooper()).postDelayed(() ->
                        pollBlobReady(a, contentDisposition, mimeHint,
                                progress, deadline), 300);
            }
        });
    }

    private void pullBlobChunk(ProgressDialog progress, MediaStoreSink sink,
                               java.io.OutputStream out, String fileName,
                               long size, int index) {
        if (index >= BlobDownloader.chunkCount(size)) {
            try {
                out.flush();
                out.close();
                sink.commit();
            } catch (Exception e) {
                sink.abort();
                finishBlobDownload(progress, null, "Penyimpanan file gagal.");
                return;
            }
            finishBlobDownload(progress, fileName, null, sink);
            return;
        }
        if (webView == null) {
            try { out.close(); } catch (Exception ignored) {}
            sink.abort();
            finishBlobDownload(progress, null, "halaman tertutup di tengah download");
            return;
        }
        long offset = BlobDownloader.chunkOffset(index);
        int length = BlobDownloader.chunkLength(size, index);
        webView.evaluateJavascript(BlobDownloader.jsChunk(offset, length), value -> {
            String b64 = BlobDownloader.unquoteJsResult(value);
            if (b64 == null || b64.isEmpty()) {
                try { out.close(); } catch (Exception ignored) {}
                sink.abort();
                finishBlobDownload(progress, null,
                        "potongan file hilang di tengah jalan, coba lagi");
                return;
            }
            new Thread(() -> {
                try {
                    byte[] bytes = java.util.Base64.getDecoder().decode(b64);
                    out.write(bytes);
                } catch (Exception e) {
                    try { out.close(); } catch (Exception ignored) {}
                    sink.abort();
                    runOnUiThread(() -> finishBlobDownload(progress, null,
                            "Gagal menulis file."));
                    return;
                }
                long done = offset + length;
                runOnUiThread(() -> {
                    if (size > 0) {
                        progress.setProgress((int) (done * 100 / size));
                        progress.setMessage(r0(done) + " dari " + r0(size));
                    }
                    pullBlobChunk(progress, sink, out, fileName, size, index + 1);
                });
            }, "blob-download").start();
        });
    }

    private void finishBlobDownload(ProgressDialog progress,
                                    String fileName, String error) {
        finishBlobDownload(progress, fileName, error, null);
    }

    /** Selesai/gagal blob: bersihkan buffer halaman, kabari pengguna. */
    private void finishBlobDownload(ProgressDialog progress,
                                    String fileName, String error,
                                    MediaStoreSink sink) {
        blobDownloadBusy = false;
        if (webView != null) {
            webView.evaluateJavascript(BlobDownloader.JS_CLEANUP, null);
        }
        progress.dismiss();
        if (error == null) {
            toast("Download selesai: " + fileName + " (folder Downloads)");
            setStatus("Download selesai: " + fileName);
            showDownloadDoneDialog(sink, fileName);
        } else {
            toast("Download GAGAL: " + error);
            setStatus("Download GAGAL: " + error);
        }
    }

    /** Download data: diparse native, ditulis ke Downloads. Tanpa jaringan. */
    private void startDataDownload(Account a, String url,
                                   String contentDisposition, String mimeHint) {
        toast("Mengambil file dari halaman (tanpa jaringan)…");
        new Thread(() -> {
            MediaStoreSink sink = new MediaStoreSink();
            try {
                BlobDownloader.DataUrl d = BlobDownloader.parseDataUrl(url);
                String mime = d.mime;
                String fileName = BlobDownloader.fileNameFor(
                        contentDisposition, null,
                        mimeHint != null && !mimeHint.isEmpty() ? mimeHint : mime);
                java.io.OutputStream out = sink.open(fileName, mime, d.bytes.length);
                try {
                    out.write(d.bytes);
                    out.flush();
                    out.close();
                } catch (Exception e) {
                    try { out.close(); } catch (Exception ignored) {}
                    sink.abort();
                    throw e;
                }
                sink.commit();
                runOnUiThread(() -> {
                    toast("Download selesai: " + fileName + " (folder Downloads)");
                    setStatus("Download selesai: " + fileName);
                    showDownloadDoneDialog(sink, fileName);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    toast("Download gagal. Periksa koneksi atau ruang penyimpanan.");
                    setStatus("Download gagal.");
                });
            }
        }, "data-download").start();
    }

    private static String r0(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    /**
     * Dialog selesai download (v3.10): toast cepat hilang dan pengguna
     * tidak tahu file-nya di mana, jadi dialog ini menetap sampai
     * ditutup dan menyediakan tombol Buka file. Dipanggil di UI thread
     * dari ketiga jalur (HTTP, blob, data:).
     */
    private void showDownloadDoneDialog(MediaStoreSink sink, String fileName) {
        if (isFinishing() || isDestroyed()) return;
        final String savedName = sink != null
                ? sink.savedFileName(fileName) : fileName;
        new AlertDialog.Builder(this)
                .setTitle("Download selesai")
                .setMessage(savedName + "\nTersimpan di folder Downloads")
                .setPositiveButton("Buka file", (d, w) ->
                        openDownloadedFile(sink, savedName))
                .setNegativeButton("Tutup", null)
                .show();
    }

    /** Buka hasil download dengan aplikasi pilihan Android. */
    private void openDownloadedFile(MediaStoreSink sink, String fileName) {
        Uri uri = sink != null ? sink.resultUri() : null;
        if (uri == null && sink != null && sink.resultFile() != null) {
            // Android 8-9: file di folder Downloads khusus aplikasi,
            // dibagikan lewat FileProvider yang sama dengan update APK.
            try {
                uri = FileProvider.getUriForFile(this,
                        getPackageName() + ".fileprovider", sink.resultFile());
            } catch (Exception e) {
                uri = null;
            }
        }
        if (uri == null) {
            toast("File tidak ditemukan lagi, cek folder Downloads");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, Downloader.mimeForOpen(fileName,
                sink != null ? sink.savedMime() : null));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("Tidak ada aplikasi untuk membuka file ini. "
                    + "File tetap tersimpan di folder Downloads.");
        } catch (Exception e) {
            toast("Gagal membuka file. File tetap tersimpan di folder Downloads.");
        }
    }

    /**
     * Tujuan unduhan: folder Downloads publik via MediaStore (Android 10+,
     * tanpa izin storage). Android 8-9: folder Downloads khusus aplikasi.
     */
    private class MediaStoreSink implements Downloader.Sink {
        private Uri uri;
        private java.io.File legacyFile;
        private String requestedName;
        private String mimeType;

        /** Uri MediaStore hasil download (Android 10+), null di legacy. */
        Uri resultUri() { return uri; }

        /** File legacy hasil download (Android 8-9), null di MediaStore. */
        java.io.File resultFile() { return legacyFile; }

        String savedMime() {
            if (uri != null) {
                try {
                    String type = getContentResolver().getType(uri);
                    if (type != null && !type.isEmpty()) return type;
                } catch (Exception ignored) {}
            }
            return mimeType;
        }

        /**
         * Nama persis tersimpan: MediaStore bisa mengganti nama bila
         * bentrok (mis. "gambar (1).png"), jadi tanya balik DISPLAY_NAME.
         */
        String savedFileName(String fallback) {
            if (uri != null) {
                try (Cursor c = getContentResolver().query(uri,
                        new String[]{MediaStore.Downloads.DISPLAY_NAME},
                        null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        String name = c.getString(0);
                        if (name != null && !name.isEmpty()) return name;
                    }
                } catch (Exception ignored) {}
            }
            if (legacyFile != null) return legacyFile.getName();
            return fallback != null && !fallback.isEmpty()
                    ? fallback : requestedName;
        }

        @Override
        public java.io.OutputStream open(String fileName, String mimeType, long totalBytes)
                throws Exception {
            this.requestedName = fileName;
            this.mimeType = mimeType;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                if (mimeType != null && !mimeType.isEmpty()) {
                    values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                }
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver resolver = getContentResolver();
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new Exception("MediaStore menolak membuat file unduhan");
                java.io.OutputStream out = resolver.openOutputStream(uri);
                if (out == null) throw new Exception("Tidak bisa membuka file unduhan");
                return out;
            }
            java.io.File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) throw new Exception("Folder Downloads tidak tersedia");
            if (!dir.exists()) dir.mkdirs();
            legacyFile = new java.io.File(dir, fileName);
            return new FileOutputStream(legacyFile);
        }

        @Override
        public void commit() {
            if (uri != null) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
            }
        }

        @Override
        public void abort() {
            if (uri != null) {
                try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                uri = null;
            }
            if (legacyFile != null) {
                legacyFile.delete();
                legacyFile = null;
            }
        }
    }


    // ---------------------------------------------------------------- tes kebocoran (v3.11)

    /** Suntik pemblokir GPS/WebRTC + (bila nyala) zona waktu/bahasa proxy. */
    private void injectLeakGuard(WebView view, Account a) {
        view.evaluateJavascript(LeakGuard.BLOCK_JS, null);
        if (a.syncTzLang) {
            LeakGuard.Profile profile = LeakGuard.resolve(
                    a.manualTimezone, a.manualLocale, a.lastCountryCode);
            if (profile != null && profile.known()) {
                view.evaluateJavascript(LeakGuard.spoofJs(profile), null);
            }
        }
    }

    /**
     * Panel Tes Kebocoran: IP+negara lewat proxy, zona waktu & bahasa
     * yang dilihat halaman, status skrip, dan batas pengujian.
     * Dari kartu akun (halaman belum dibuka) nilai halaman ditandai
     * belum dicek; dari menu WebView nilai halaman diambil live.
     */
    private void chooseIpCheck(Account a, TextView target, boolean privacy) {
        new AlertDialog.Builder(this)
                .setTitle(privacy ? "Tes Kebocoran" : "Cek IP")
                .setMessage("Pilih satu layanan HTTPS. Layanan melihat IP koneksi akun. "
                        + "Nama akun dan cookie Muse tidak dikirim.\n\n"
                        + "IP saja menggunakan ipify.org. IP dan negara menggunakan country.is.")
                .setPositiveButton("IP saja", (d, w) -> runIpCheck(a, target, privacy, false))
                .setNeutralButton("IP dan negara", (d, w) -> runIpCheck(a, target, privacy, true))
                .setNegativeButton("Batal", null).show();
    }

    private void runIpCheck(Account a, TextView target, boolean privacy, boolean country) {
        if (privacy) leakTest(a, country);
        else cekIp(a, target, country);
    }

    private void leakTest(Account a, boolean country) {
        toast("Tes kebocoran jalan…");
        final String[] pageProbe = {null};
        final boolean pageOpen = webView != null && activeAccount == a && routeReady && !loadFailed;
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(pageOpen ? 2 : 1);
        if (pageOpen) {
            webView.evaluateJavascript(LeakGuard.PROBE_JS, value -> {
                pageProbe[0] = value;
                latch.countDown();
            });
        }
        new Thread(() -> {
            IpChecker.Result r = null;
            String ipError = null;
            try {
                r = IpChecker.check(a, country);
            } catch (Exception e) {
                ipError = "layanan atau rute tidak tersedia";
            }
            latch.countDown();
            try { latch.await(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException ignored) {}
            final IpChecker.Result fr = r;
            final String fErr = ipError;
            runOnUiThread(() -> {
                if (!acceptIpResult(a, fr)) return;
                showLeakResult(a, fr, fErr, pageProbe[0], pageOpen);
            });
        }, "tes-kebocoran").start();
    }

    void showLeakResult(Account a, IpChecker.Result r, String ipError,
                                String probeJson, boolean pageOpen) {
        StringBuilder sb = new StringBuilder();
        sb.append("Akun: ").append(a.name)
                .append(a.hasProxy() ? " lewat " + a.proxySummary() : " tanpa proxy")
                .append("\n\n");
        if (r != null) {
            sb.append("IP publik: ").append(r.ip).append("\n");
            sb.append("Negara IP: ").append(r.country == null
                    ? "tidak diketahui" : r.country
                    + (r.countryCode == null ? "" : " (" + r.countryCode + ")"))
                    .append("\n");
        } else {
            sb.append("IP publik: GAGAL dicek (").append(ipError).append(")\n");
        }
        LeakGuard.Profile expected = LeakGuard.resolve(a.manualTimezone,
                a.manualLocale, r != null ? r.countryCode : a.lastCountryCode);
        String pageTz = null, pageLang = null;
        boolean blocked = false;
        if (probeJson != null) {
            try {
                org.json.JSONObject o = new org.json.JSONObject(
                        new org.json.JSONTokener(probeJson).nextValue().toString());
                pageTz = o.optString("tz", "");
                pageLang = o.optString("lang", "");
                blocked = o.optBoolean("blocked", false);
            } catch (Exception ignored) {}
        }
        if (pageOpen && pageTz != null) {
            sb.append("Zona waktu halaman: ").append(pageTz).append("\n");
            sb.append("Bahasa halaman: ").append(pageLang).append("\n");
        } else {
            sb.append("Zona waktu & bahasa halaman: belum dicek "
                    + "(buka akunnya, lalu Tes Kebocoran dari menu ⋮)\n");
        }
        sb.append("Izin lokasi WebView dinonaktifkan.\n");
        sb.append("WebRTC belum diuji lewat jaringan. ");
        if (!pageOpen || pageTz == null) {
            sb.append("Status skrip belum diperiksa.");
        } else {
            sb.append(blocked ? "Halaman melaporkan skrip aktif." : "Skrip belum terkonfirmasi.");
        }
        sb.append("\nAplikasi tidak meminta izin kamera atau mikrofon.\n\n");
        sb.append("Tes ini memeriksa rute aplikasi dan informasi halaman. "
                + "Kecocokan zona waktu dan bahasa tidak membuktikan IP atau data lain aman.\n");
        if (r == null || r.countryCode == null) {
            sb.append("Pilih IP dan negara untuk membandingkan pengaturan halaman.");
        } else if (!a.syncTzLang) {
            sb.append("⚠ Samakan zona waktu & bahasa masih MATI buat akun ini. "
                    + "Nyalakan di Edit akun atau menu ⋮ pas akun dibuka.");
        } else if (expected == null || !expected.known()) {
            sb.append("⚠ Negara proxy belum ketahuan, jadi zona waktu/bahasa "
                    + "belum bisa disamakan. Cek IP dulu, atau isi manual di Edit akun.");
        } else if (!pageOpen || pageTz == null) {
            sb.append("Target selaras: ").append(expected.timezone)
                    .append(" • ").append(expected.locale)
                    .append(" (").append(expected.source).append("). "
                    + "Buka akunnya buat verifikasi halaman.");
        } else if (LeakGuard.aligned(expected, pageTz, pageLang)) {
            sb.append("✓ Selaras: halaman melihat ").append(pageTz)
                    .append(" • ").append(pageLang)
                    .append(", cocok negara IP keluar.");
        } else {
            sb.append("⚠ Belum selaras: target ").append(expected.timezone)
                    .append(" • ").append(expected.locale)
                    .append(", halaman masih ").append(pageTz)
                    .append(" • ").append(pageLang)
                    .append(". Reload halaman lalu tes lagi.");
        }
        new AlertDialog.Builder(this)
                .setTitle("Tes Kebocoran")
                .setMessage(sb.toString())
                .setPositiveButton("OK", null)
                .show();
        if (webView == null && !editing) showAccountList();
    }

    private boolean acceptIpResult(Account a, IpChecker.Result r) {
        if (isDestroyed() || isFinishing() || !accounts.contains(a)) return false;
        if (r != null) {
            a.lastIp = r.ip;
            a.lastCountry = r.country == null ? "" : r.country;
            a.lastCountryCode = r.countryCode == null ? "" : r.countryCode;
            a.lastIpAt = System.currentTimeMillis();
            if (!saveAccounts()) return false;
        }
        return !editing && (activeAccount == null || activeAccount == a);
    }

    private void cekIp(Account a, TextView target, boolean country) {
        toast("Mengecek IP keluar…");
        new Thread(() -> {
            String msg;
            IpChecker.Result r = null;
            try {
                r = IpChecker.check(a, country);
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
                sb.append("\nWaktu cek: ").append(r.elapsedMs).append(" ms");
                msg = sb.toString();
            } catch (Exception e) {
                msg = "Cek IP gagal. Periksa koneksi dan pengaturan proxy.";
            }
            String finalMsg = msg;
            IpChecker.Result result = r;
            runOnUiThread(() -> {
                if (!acceptIpResult(a, result)) return;
                if (target != null && target == statusBar) target.setText(finalMsg);
                else if (webView == null && !editing) showAccountList();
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
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(padLeft + bars.left, baseTop + bars.top,
                        padRight + bars.right, baseBottom + bars.bottom);
            } else {
                v.setPadding(padLeft + insets.getSystemWindowInsetLeft(),
                        baseTop + insets.getSystemWindowInsetTop(),
                        padRight + insets.getSystemWindowInsetRight(),
                        baseBottom + insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    // ---------------------------------------------------------------- util

    private void setStatus(String msg) {
        if (statusBar != null) statusBar.setText(msg);
    }

    private void destroyWebView() {
        staleHandler.removeCallbacks(staleChecker);
        sessionCookies = null;
        statusBar = null;
        loadProgress = null;
        if (fileChooserCallback != null) {
            fileChooserCallback.onReceiveValue(null);
            fileChooserCallback = null;
        }
        mouseMode = false;
        mouseOverlay = null;
        pendingPicker = null;
        pageGeneration++;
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
        TextView t = text(s, 13, MUTED, true);
        t.setPadding(0, dp(14), 0, dp(7));
        return t;
    }

    private void protectInput(EditText field) {
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        field.setImeOptions(field.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        if (Build.VERSION.SDK_INT >= 29) field.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
    }

    private EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSingleLine(true);
        e.setTextColor(TEXT);
        e.setTextSize(16);
        e.setHintTextColor(MUTED);
        e.setBackground(rounded(FIELD, 16));
        e.setPadding(dp(12), dp(11), dp(12), dp(11));
        e.setMinHeight(dp(48));
        if (password) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        protectInput(e);
        return e;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout.LayoutParams weighted(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }

    private void oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
    }

    private LinearLayout formHeader(String title) {
        LinearLayout header = row();
        header.setPadding(0, 0, 0, dp(12));
        Button back = icon("‹", "Kembali ke daftar akun");
        back.setOnClickListener(v -> showAccountList());
        header.addView(back);
        TextView heading = text(title, 21, TEXT, true);
        heading.setPadding(dp(12), 0, 0, 0);
        header.addView(heading, weighted(1));
        return header;
    }

    private Drawable ripple(Drawable background) {
        return new RippleDrawable(ColorStateList.valueOf(0x241C5CCB), background, null);
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setStateListAnimator(null);
        b.setBackgroundTintList(null);
        b.setBackground(ripple(rounded(FIELD, 28)));
        b.setMinHeight(dp(50));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private Button primary(String s) {
        Button b = button(s);
        b.setTextColor(Color.WHITE);
        GradientDrawable blue = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF0967D8, 0xFF444ADE});
        blue.setCornerRadius(dp(28));
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, rounded(0xFF788699, 28));
        states.addState(new int[]{}, ripple(blue));
        b.setBackground(states);
        return b;
    }

    /** Latar membulat polos buat kartu/chip/tombol (tanpa dependensi baru). */
    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private Button smallButton(String s) {
        Button b = button(s);
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        b.setMinHeight(dp(48));
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        b.setTextColor(ACCENT);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        return b;
    }

    private Button icon(String s, String description) {
        Button b = smallButton(s);
        b.setTextSize(22);
        b.setTextColor(TEXT);
        b.setPadding(0, 0, 0, 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        b.setContentDescription(description);
        b.setTooltipText(description);
        return b;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
