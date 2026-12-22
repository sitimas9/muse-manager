package id.lizaa.musemanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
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
    private static final String CURRENT_VERSION = "3.14-preview";
    // UA Chrome desktop buat Mode desktop (v3.3): layout muse.ai versi
    // layar lebar, mis. edit File sistem yang sempit di tampilan mobile.
    private static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private int BG = 0xFFFAFBFD;
    private int CARD = Color.WHITE;
    private int FIELD = 0xFFEEF1F5;
    private int TEXT = 0xFF171B23;
    private int MUTED = 0xFF576172;
    private int ACCENT = 0xFF185ACB;
    private int GREEN = 0xFF087456;
    private int RED = 0xFFB32637;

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

    private int pickerCode() {
        if (nextPickerCode > 65535) nextPickerCode = 1000;
        return nextPickerCode++;
    }

    private final class UploadRequest {
        final WebView owner = webView;
        final Account account = activeAccount;
        final int generation = pageGeneration;
        final String url = owner.getUrl();
        final int code = pickerCode();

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

    private boolean dark;
    private PrivacyGate gate;
    private static final java.util.concurrent.ExecutorService STORE_IO =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean storeFailed;
    private String query = "";
    private boolean favoritesOnly;
    private android.widget.ListView accountList;
    private Rows rows;
    private boolean warmed;
    private final java.util.Map<String,String> health = new java.util.HashMap<>();

    private void palette() {
        dark = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            BG = 0xFF10151F; CARD = 0xFF1B2330; FIELD = 0xFF283345;
            TEXT = 0xFFF2F6FE; MUTED = 0xFFB3C0D4; ACCENT = 0xFF96C2FF;
            GREEN = 0xFF6CDAB3; RED = 0xFFFF929F;
        }
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        palette();
        gate = new PrivacyGate(this);
        backgroundEnabled = getSharedPreferences("options", MODE_PRIVATE).getBoolean("warm",false);
        LinearLayout loading = column();
        loading.setGravity(Gravity.CENTER);
        loading.addView(new ProgressBar(this));
        loading.addView(text("Membuka akun…", 15, MUTED, false));
        setContentView(loading);
        gate.whenOpen(() -> executeStore(() -> {
            try {
                store = openStore();
                List<Account> loaded = store.load();
                runOnUiThread(() -> gate.whenOpen(() -> {
                    accounts = loaded;
                    showAccountList();
                }));
            } catch (RuntimeException e) {
                runOnUiThread(() -> gate.whenOpen(this::storageError));
            }
        }));
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = true;
        gate.start();
    }

    @Override protected void onStop() {
        foreground = false;
        capture.cancel(null);
        if (gate.enabled() || capture.accessed || callMode) warm.clear();
        if (capture.accessed || callMode) showAccountList();
        gate.stop();
        super.onStop();
    }

    AccountStore openStore() { return new AccountStore(this); }
    void executeStore(Runnable task) { STORE_IO.execute(task); }

    private List<Account> snapshot() {
        List<Account> result = new ArrayList<>(accounts.size());
        for (Account a : accounts) result.add(a.copy());
        return result;
    }

    private boolean saveAccounts() {
        return saveAccounts(null);
    }

    private boolean saveAccounts(Runnable onSaved) {
        if (storeFailed) return false;
        List<Account> copy = snapshot();
        executeStore(() -> {
            boolean saved = store.save(copy);
            runOnUiThread(() -> gate.whenOpen(() -> {
                if (!saved) storageError();
                else if (onSaved != null) onSaved.run();
            }));
        });
        return !storeFailed;
    }

    private void storageError() {
        if (storeFailed) return;
        storeFailed = true;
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
        foreground = false;
        warm.clear();
        gate.destroy();
        if (downloadPanel != null) downloadPanel.dismiss();
        for (MediaStoreSink sink : history) sink.task.cancel();
        fileIO.shutdown();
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
        parkPage();
        if (broadcast != null) endQueue(true);
        editing = false;
        activeAccount = null;
        destroyWebView();
        stopBridge();
        if (routeReady && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            try {
                ProxyController.getInstance().clearProxyOverride(mainExecutor, () -> {});
            } catch (RuntimeException ignored) {}
        }
        routeReady = false;
        boolean empty = accounts.isEmpty();
        if (empty || (groupFilter != null && HubTools.members(accounts,groupFilter).isEmpty())) groupFilter = null;
        if (empty) { favoritesOnly = false; query = ""; }
        LinearLayout page = column();
        page.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{BG,0xFF111C2D} : new int[]{Color.WHITE, BG, 0xFFEAF3FF}));
        page.setPadding(dp(16), dp(10), dp(16), dp(8));
        LinearLayout header = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        if (!empty) header.addView(logo, dp(40), dp(40));
        TextView brand = text(empty ? "Uji 3.14" : "Muse Manager", empty ? 13 : 19,
                empty ? ACCENT : TEXT, true);
        oneLine(brand);
        brand.setPadding(dp(8),0,0,0);
        header.addView(brand, weighted(1));
        Button info = smallButton("Info");
        info.setContentDescription("Tentang Muse Manager dan pembaruan");
        info.setOnClickListener(v -> showInfo());
        header.addView(info);
        header.addView(new View(this), dp(6), 1);
        Button tools = icon("⋮", "Menu aplikasi");
        tools.setOnClickListener(this::appMenu);
        header.addView(tools);
        page.addView(header);
        rows = null;
        accountList = null;
        if (empty) {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            LinearLayout hero = column();
            hero.setGravity(Gravity.CENTER);
            hero.addView(logo, dp(136), dp(136));
            TextView title = text("Muse Manager", 29, TEXT, true);
            title.setGravity(Gravity.CENTER);
            hero.addView(title);
            TextView intro = text("Tambahkan akun pertama untuk membuka Muse. "
                    + "Kamu bisa mengatur proxy untuk setiap akun.", 16, MUTED, false);
            intro.setGravity(Gravity.CENTER);
            intro.setLineSpacing(dp(3), 1f);
            intro.setPadding(dp(14), dp(12), dp(14), dp(24));
            hero.addView(intro);
            hero.addView(addAction());
            hero.addView(importAction());
            Button restore = smallButton("Pulihkan cadangan");
            restore.setOnClickListener(v -> selectBackup(false));
            hero.addView(restore);
            scroll.addView(hero);
            page.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
        } else {
            LinearLayout shortcuts = row();
            shortcuts.setPadding(0,dp(10),0,0);
            Button hub = smallButton("Agent Hub");
            hub.setOnClickListener(v -> agentHub());
            Button broadcastButton = smallButton("Broadcast");
            broadcastButton.setOnClickListener(v -> chooseGroup());
            shortcuts.addView(hub,weighted(1));
            shortcuts.addView(new View(this),dp(8),1);
            shortcuts.addView(broadcastButton,weighted(1));
            page.addView(shortcuts);
            if (groupFilter != null) {
                Button clear = smallButton((groupFilter.isEmpty() ? "Tanpa grup" : groupFilter) + "  ×");
                clear.setOnClickListener(v -> { groupFilter = null; showAccountList(); });
                clear.setSingleLine();
                clear.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams chip = new LinearLayout.LayoutParams(-2,-2);
                chip.topMargin = dp(8);
                page.addView(clear,chip);
            }
            LinearLayout filters = row();
            filters.setPadding(0, dp(9), 0, dp(4));
            EditText search = field("Cari akun", query, false);
            search.setImeOptions(search.getImeOptions() | android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            filters.addView(search, weighted(1));
            filters.addView(new View(this),dp(8),1);
            Button stars = icon(favoritesOnly ? "★" : "☆", "Filter favorit");
            stars.setTextColor(ACCENT);
            filters.addView(stars);
            page.addView(filters);
            LinearLayout caption = row();
            TextView count = text("", 15, MUTED, true);
            caption.addView(count, weighted(1));
            Button downloads = smallButton("↓  Unduhan");
            downloads.setOnClickListener(v -> downloads());
            caption.addView(downloads);
            caption.setPadding(0,0,0,dp(10));
            page.addView(caption);
            accountList = new android.widget.ListView(this);
            accountList.setDivider(null);
            accountList.setDividerHeight(dp(12));
            accountList.setCacheColorHint(Color.TRANSPARENT);
            accountList.setSelector(android.R.color.transparent);
            rows = new Rows(count);
            rows.refresh();
            accountList.setAdapter(rows);
            stars.setOnClickListener(v -> {
                favoritesOnly = !favoritesOnly;
                stars.setText(favoritesOnly ? "★" : "☆");
                rows.refresh();
                accountList.setSelection(0);
            });
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int st, int n, int after) {}
                public void onTextChanged(CharSequence s, int st, int before, int n) {}
                public void afterTextChanged(Editable editable) {
                    if (rows == null) return;
                    query = editable.toString();
                    rows.refresh();
                    accountList.setSelection(0);
                }
            });
            page.addView(accountList, new LinearLayout.LayoutParams(-1,0,1));
            LinearLayout actions = row();
            actions.setPadding(0,dp(8),0,dp(4));
            actions.addView(importAction(), weighted(1));
            actions.addView(new View(this), dp(8), 1);
            actions.addView(addAction(), weighted(1.25f));
            page.addView(actions);
            if (!warmed) {
                warmed = true;
                // Siapkan mesin saat daftar sudah tampil tanpa membuka halaman akun.
                page.postDelayed(() -> {
                    if (!isDestroyed() && !isFinishing() && !gate.locked() && webView == null
                            && page.isAttachedToWindow()) {
                        try { WebSettings.getDefaultUserAgent(getApplicationContext()); }
                        catch (RuntimeException ignored) {}
                    }
                }, 400);
            }
        }
        TextView note = text("Data akun dienkripsi di perangkat ini.", 12, MUTED, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0,dp(6),0,dp(4));
        page.addView(note);
        applyInsets(page, 10, 8);
        setContentView(page);
        if (!gate.enabled()) getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private class Rows extends android.widget.BaseAdapter {
        private final TextView count;
        private List<Account> visible;
        Rows(TextView count) { this.count = count; }
        void refresh() {
            visible = AccountTools.visible(groupFilter == null ? accounts : HubTools.members(accounts,groupFilter), query, favoritesOnly);
            count.setText(visible.isEmpty() ? (favoritesOnly ? "Favorit kosong" : "Tidak ada hasil")
                    : (favoritesOnly ? "Favorit" : "Akun saya") + "  ·  " + visible.size());
            notifyDataSetChanged();
        }
        public int getCount() { return visible.size(); }
        public Account getItem(int at) { return visible.get(at); }
        public long getItemId(int at) { return at; }
        public View getView(int at, View recycled, ViewGroup parent) {
            AccountCard card = recycled == null ? new AccountCard() : (AccountCard) recycled.getTag();
            card.bind(getItem(at));
            return card.root;
        }
    }

    private class AccountCard {
        final LinearLayout root = column();
        final TextView avatar = text("", 19, ACCENT, true);
        final TextView name = text("", 17, TEXT, true);
        final TextView ip = text("", 13, MUTED, false);
        final TextView route = text("", 13, MUTED, false);
        final TextView role = text("",13,ACCENT,true);
        final Button more = icon("⋮", "Opsi akun");
        Account bound;
        AccountCard() {
            root.setTag(this);
            root.setOnLongClickListener(v -> { showAccountMenu(v,bound); return true; });
            GradientDrawable panel = rounded(CARD, 22);
            panel.setStroke(dp(1), dark ? 0xFF303E52 : 0xFFDEE6F1);
            root.setBackground(ripple(panel));
            root.setPadding(dp(14),dp(12),dp(14),dp(14));
            root.setOnClickListener(v -> openAccount(bound));
            LinearLayout top = row();
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(rounded(dark ? 0xFF263E60 : 0xFFDFECFF, 24));
            top.addView(avatar, dp(44), dp(44));
            LinearLayout details = column();
            details.setPadding(dp(12),0,0,0);
            oneLine(name); oneLine(ip);
            details.addView(name); details.addView(ip);
            top.addView(details, weighted(1));
            more.setOnClickListener(v -> showAccountMenu(v, bound));
            top.addView(more);
            root.addView(top);
            oneLine(role);
            role.setPadding(0,dp(6),0,0);
            root.addView(role);
            route.setPadding(dp(2),dp(9),0,dp(12));
            root.addView(route);
            LinearLayout controls = row();
            Button open = primary("Buka Muse");
            open.setOnClickListener(v -> openAccount(bound));
            Button check = button("Cek IP");
            check.setOnClickListener(v -> chooseIpCheck(bound, null, false));
            controls.addView(open, weighted(1.4f));
            controls.addView(new View(MainActivity.this),dp(8),1);
            controls.addView(check, weighted(1));
            root.addView(controls);
        }

        void bind(Account a) {
            bound = a;
            String display = a.name.trim().isEmpty() ? "Tanpa nama" : a.name.trim();
            name.setText(display);
            role.setText(a.group + (a.group.isEmpty() || a.role.isEmpty() ? "" : " · ") + a.role);
            role.setVisibility(role.length() == 0 ? View.GONE : View.VISIBLE);
            more.setContentDescription("Opsi akun " + display);
            avatar.setText(a.favorite ? "★" : display.substring(0,display.offsetByCodePoints(0,1))
                    .toUpperCase(java.util.Locale.ROOT));
            String last = a.lastIpSummary();
            String status = health.get(a.id);
            boolean failed = status != null && status.startsWith("Gagal");
            ip.setText(last.isEmpty() ? "IP belum tercatat" : failed ? "IP lama · " + last : last);
            ip.setTextColor(last.isEmpty() || failed ? MUTED : GREEN);
            route.setText((a.hasProxy() ? a.proxyType.toUpperCase(java.util.Locale.ROOT)
                    + "  ·  " + (a.proxyLabel.isEmpty() ? String.valueOf(a.port) : a.proxyLabel) : "Langsung") + (status == null ? "" : "  ·  " + status));
            route.setTextColor(status == null ? MUTED : status.startsWith("Gagal") ? RED : latencyColor(delays.getOrDefault(a.id,0L)));
        }
    }

    private void showInfo() {
        new AlertDialog.Builder(this).setTitle("Muse Manager " + CURRENT_VERSION)
                .setMessage("Pembaruan versi uji melalui GitHub memakai koneksi perangkat. "
                        + "Kamu juga bisa memilih APK lokal. Android meminta persetujuan sebelum memasang.")
                .setNegativeButton("Tutup",null)
                .setNeutralButton("Pilih APK", (d,w) -> pickUpdate())
                .setPositiveButton("Cek pembaruan", (d,w) -> checkPreview()).show();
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

    private String groupFilter;
    private HubTools.Queue broadcast;
    private final List<String> broadcastLog = new ArrayList<>();
    private final java.util.Map<String,Long> delays = new java.util.HashMap<>();

    private LinearLayout panel() {
        LinearLayout layout = column();
        layout.setPadding(dp(20), dp(12), dp(20), dp(12));
        return layout;
    }

    private void chooseGroup() {
        List<String> groups = HubTools.groups(accounts);
        if (groups.isEmpty()) { selectRecipients(accounts); return; }
        List<String> names = new ArrayList<>();
        names.add("Semua akun");
        names.addAll(groups);
        if (!HubTools.members(accounts,"").isEmpty()) names.add("Tanpa grup");
        new AlertDialog.Builder(this).setTitle("Broadcast · pilih grup")
                .setItems(names.toArray(new String[0]), (d,i) ->
                        selectRecipients(i == 0 ? accounts : HubTools.members(accounts,
                                i > groups.size() ? "" : groups.get(i-1))))
                .setNegativeButton("Batal",null).show();
    }

    void selectRecipients(List<Account> group) {
        List<Account> options = new ArrayList<>(group);
        String[] labels = new String[options.size()];
        for (int i=0; i<labels.length; i++) labels[i] = HubTools.name(options.get(i));
        boolean[] checks = new boolean[labels.length];
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Pilih agen")
                .setMultiChoiceItems(labels,checks,(d,i,on) -> checks[i] = on)
                .setPositiveButton("Lanjut",null).setNeutralButton("Pilih semua",null)
                .setNegativeButton("Batal",null).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean all = true;
            for (boolean value : checks) all &= value;
            for (int i=0; i<checks.length; i++) dialog.getListView().setItemChecked(i,checks[i] = !all);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText(all ? "Pilih semua" : "Kosongkan");
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            List<Account> selected = new ArrayList<>();
            for (int i=0; i<checks.length; i++) if (checks[i]) selected.add(options.get(i));
            if (selected.isEmpty()) { toast("Pilih minimal satu agen."); return; }
            dialog.dismiss();
            composeBroadcast(selected);
        });
    }

    private void templates(EditText editor) {
        executeStore(() -> {
            try {
                List<String> saved = store.prompts();
                runOnUiThread(() -> gate.whenOpen(() -> {
                    if (!editor.isAttachedToWindow()) return;
                    List<String> labels = new ArrayList<>();
                    labels.add("＋ Simpan prompt saat ini");
                    for (String text : saved) labels.add(text.substring(0,Math.min(64,text.length())));
                    AlertDialog menu = new AlertDialog.Builder(this).setTitle("Template favorit")
                            .setItems(labels.toArray(new String[0]),(d,i) -> {
                                if (i == 0) {
                                    String text = editor.getText().toString().trim();
                                    if (text.isEmpty()) { editor.setError("Isi prompt dahulu."); return; }
                                    saved.remove(text);
                                    if (saved.size() >= 30) { toast("Hapus satu template dahulu."); return; }
                                    saved.add(0,text);
                                    saveTemplates(saved);
                                    return;
                                }
                                new AlertDialog.Builder(this).setTitle("Template favorit")
                                        .setMessage("Gunakan template ini untuk mengganti draf saat ini?")
                                        .setPositiveButton("Gunakan",(dd,w) -> editor.setText(saved.get(i-1)))
                                        .setNeutralButton("Hapus",(dd,w) -> { saved.remove(i-1); saveTemplates(saved); })
                                        .setNegativeButton("Batal",null).show();
                            }).setNegativeButton("Tutup",null).create();
                    secureDialog(menu);
                }));
            } catch (Exception e) { runOnUiThread(() -> toast("Template tidak dapat dibaca.")); }
        });
    }

    private void secureDialog(AlertDialog dialog) {
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private void saveTemplates(List<String> prompts) {
        executeStore(() -> {
            try {
                store.savePrompts(prompts);
                runOnUiThread(() -> toast("Template diperbarui."));
            } catch (Exception e) { runOnUiThread(() -> toast("Template gagal disimpan.")); }
        });
    }

    void composeBroadcast(List<Account> selected) {
        LinearLayout panel = panel();
        TextView label = text("Periksa percakapan di tiap akun sebelum mengirim. "
                + "Riwayat hanya menyimpan jumlah dan waktu selama sesi ini.",14,MUTED,false);
        panel.addView(label);
        EditText editor = field("Tulis prompt untuk agen","",false);
        editor.setSingleLine(false);
        editor.setMinLines(3); editor.setMaxLines(7);
        editor.setGravity(Gravity.TOP);
        editor.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8000)});
        panel.addView(editor);
        Button library = smallButton("Template favorit");
        library.setOnClickListener(v -> templates(editor));
        panel.addView(library);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Broadcast · " + selected.size() + " agen")
                .setView(panel).setPositiveButton("Tinjau", null).setNegativeButton("Batal", null).create();
        secureDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String prompt = editor.getText().toString().trim();
            if (prompt.isEmpty()) { editor.setError("Prompt masih kosong."); return; }
            List<String> names = new ArrayList<>();
            for (Account a : selected) names.add(HubTools.name(a));
            AlertDialog confirm = new AlertDialog.Builder(this).setTitle("Mulai antrean?")
                    .setMessage(TextUtils.join("\n",names) + "\n\n" + prompt
                            + "\n\nSetiap pengiriman memerlukan tindakanmu di akun tujuan.")
                    .setNegativeButton("Kembali",null)
                    .setPositiveButton("Mulai", (d,w) -> {
                        dialog.dismiss();
                        broadcast = new HubTools.Queue(selected,prompt);
                        openAccount(broadcast.current());
                    }).create();
            secureDialog(confirm);
        });
    }

    private void queueBar(LinearLayout root, Account owner) {
        HubTools.Queue queue = broadcast;
        if (queue == null || queue.current() != owner) return;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout panel = column();
        panel.setPadding(dp(10),dp(6),dp(10),dp(6));
        panel.setBackgroundColor(CARD);
        TextView title = text("Broadcast  " + queue.progress(),13,ACCENT,true);
        panel.addView(title);
        LinearLayout actions = row();
        Button fill = smallButton("Isi draf");
        Button next = smallButton("Lanjut");
        Button stop = smallButton("Stop");
        stop.setTextColor(RED);
        actions.addView(fill,weighted(1.15f));
        actions.addView(next,weighted(1));
        actions.addView(stop,weighted(.85f));
        panel.addView(actions);
        root.addView(panel);
        int[] filledAt = {-1};
        String[] filledUrl = {null};
        fill.setOnClickListener(v -> {
            if (queue != broadcast || owner != activeAccount || !routeReady || loadFailed
                    || gate.locked() || webView == null || HubTools.origin(webView.getUrl()).isEmpty()) {
                toast("Buka chat Muse pada akun tujuan terlebih dahulu."); return;
            }
            if (filledAt[0] == pageGeneration && webView.getUrl().equals(filledUrl[0])) {
                AlertDialog send = new AlertDialog.Builder(this).setTitle("Kirim ke " + owner.name + "?")
                        .setMessage(queue.prompt)
                        .setPositiveButton("Kirim", (d,w) -> {
                            if (queue != broadcast || owner != activeAccount || gate.locked()
                                    || webView == null || filledAt[0] != pageGeneration || !routeReady
                                    || !foreground || loadFailed || !filledUrl[0].equals(webView.getUrl())) {
                                toast("Halaman berubah. Tinjau ulang percakapan."); return;
                            }
                            filledAt[0] = -1;
                            fill.setEnabled(false);
                            int before = pageGeneration;
                            webView.evaluateJavascript(HubTools.send(queue.prompt), value -> {
                                if (queue != broadcast || owner != activeAccount) return;
                                if (before != pageGeneration || "clicked".equals(BlobDownloader.unquoteJsResult(value))) {
                                    title.setText("Cek hasil di Muse sebelum mengetuk Lanjut.");
                                } else {
                                    title.setText("Kirim manual di Muse lalu ketuk Lanjut.");
                                    fill.setText("Isi draf");
                                    fill.setEnabled(true);
                                }
                            });
                        }).setNegativeButton("Batal",null).create();
                secureDialog(send);
                return;
            }
            fill.setText("Isi draf");
            final int reviewedPage = pageGeneration;
            final String reviewedUrl = webView.getUrl();
            AlertDialog review = new AlertDialog.Builder(this).setTitle("Draf untuk " + owner.name)
                    .setMessage(queue.prompt + "\n\nPeriksa akun yang sedang login. Gunakan tombol "
                            + "Kirim setelah meninjau draf atau kirim manual di Muse.")
                    .setNegativeButton("Batal",null).setPositiveButton("Isi draf", (d,w) -> {
                        if (queue != broadcast || owner != activeAccount || !routeReady || gate.locked()
                                || webView == null || !foreground || loadFailed || reviewedPage != pageGeneration
                                || !reviewedUrl.equals(webView.getUrl())) {
                            toast("Halaman berubah. Periksa percakapan dan coba lagi."); return;
                        }
                        int generation = pageGeneration;
                        webView.evaluateJavascript(HubTools.draft(queue.prompt), value -> {
                            if (queue != broadcast || owner != activeAccount || generation != pageGeneration
                                    || webView == null || !reviewedUrl.equals(webView.getUrl())) return;
                            String status = BlobDownloader.unquoteJsResult(value);
                            if ("ok".equals(status)) {
                                filledAt[0] = generation;
                                filledUrl[0] = reviewedUrl;
                                fill.setText("Kirim");
                                title.setText("Tinjau draf sebelum mengirim.");
                            }
                            else if ("occupied".equals(status)) toast("Draf lama tetap ada. Kosongkan dahulu.");
                            else toast("Kolom chat tidak ditemukan. Buka percakapan lalu coba lagi.");
                        });
                    }).create();
            secureDialog(review);
        });
        next.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Hasil untuk " + owner.name)
                .setMessage("Tunggu sampai pesan terkirim di Muse. Halaman ditutup saat beralih.")
                .setPositiveButton("Sudah dikirim",(d,w) -> nextAgent(queue,owner,true))
                .setNeutralButton("Lewati",(d,w) -> nextAgent(queue,owner,false))
                .setNegativeButton("Kembali",null).show());
        stop.setOnClickListener(v -> {
            if (broadcast == queue) {
                endQueue(true);
                root.removeView(panel);
                toast("Antrean dihentikan. Halaman saat ini tetap terbuka.");
            }
        });
    }

    private void nextAgent(HubTools.Queue queue, Account a, boolean sent) {
        if (queue != broadcast || !queue.advance(a,sent)) return;
        if (queue.current() != null) openAccount(queue.current());
        else {
            endQueue(false);
            showAccountList();
            broadcastHistory();
        }
    }

    private void endQueue(boolean stop) {
        if (broadcast == null) return;
        HubTools.Queue queue = broadcast;
        queue.stopped = stop;
        String time = android.text.format.DateFormat.format("HH:mm",System.currentTimeMillis()).toString();
        broadcastLog.add(0,time + (stop ? "  ·  Dihentikan" : "  ·  Selesai")
                + "\n" + queue.sent + " dikirim  ·  " + queue.skipped + " dilewati  ·  "
                + (queue.targets.size()-queue.at) + " tersisa");
        if (broadcastLog.size()>20) broadcastLog.remove(20);
        broadcast = null;
    }

    private void broadcastHistory() {
        new AlertDialog.Builder(this).setTitle("Riwayat Broadcast")
                .setMessage(broadcastLog.isEmpty() ? "Belum ada antrean di sesi ini."
                        : "Status berdasarkan konfirmasi kamu.\n\n" + TextUtils.join("\n\n",broadcastLog))
                .setNeutralButton("Bersihkan",(d,w) -> broadcastLog.clear()).setPositiveButton("Tutup",null).show();
    }

    private void agentHub() {
        int favorites = 0, proxies = 0;
        for (Account a : accounts) {
            if (a.favorite) favorites++;
            if (a.hasProxy()) proxies++;
        }
        java.util.Map<String,Integer> sizes = HubTools.groupSizes(accounts);
        int ungrouped = sizes.getOrDefault("",0);
        sizes.remove("");
        List<String> groups = new ArrayList<>(sizes.keySet());
        List<String> labels = new ArrayList<>();
        labels.add("Semua akun  ·  " + accounts.size());
        for (String group : groups) labels.add(group + "  ·  " + sizes.get(group));
        if (ungrouped > 0) labels.add("Tanpa grup  ·  " + ungrouped);
        LinearLayout summary = panel();
        summary.addView(text("Agent Hub",23,TEXT,true));
        summary.addView(text(favorites + " favorit  ·  " + proxies + " proxy  ·  " + groups.size()
                + " grup",14,MUTED,false));
        summary.addView(text("Pilih grup untuk memfilter daftar. Atur grup dan peran lewat ⋮ di kartu.",14,MUTED,false));
        new AlertDialog.Builder(this).setCustomTitle(summary)
                .setItems(labels.toArray(new String[0]), (d,w) -> {
                    groupFilter = w == 0 ? null : w > groups.size() ? "" : groups.get(w-1);
                    query = "";
                    favoritesOnly = false;
                    showAccountList();
                }).setNegativeButton("Tutup",null)
                .setNeutralButton("Konek Muse", (d,w) -> chooseAccount(true))
                .setPositiveButton("Broadcast", (d,w) -> chooseGroup()).show();
    }

    private void organize(Account a) {
        LinearLayout panel = panel();
        EditText group = field("Grup",a.group,false);
        EditText role = field("Peran agen",a.role,false);
        panel.addView(label("Grup"));
        panel.addView(group);
        List<String> groups = HubTools.groups(accounts);
        if (!groups.isEmpty()) {
            Button choose = smallButton("Pilih grup yang ada");
            choose.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Pilih grup")
                    .setItems(groups.toArray(new String[0]),(d,w) -> group.setText(groups.get(w))).show());
            panel.addView(choose);
        }
        panel.addView(label("Peran agen"));
        panel.addView(role);
        new AlertDialog.Builder(this).setTitle("Grup dan peran · " + a.name)
                .setView(panel).setNegativeButton("Batal",null)
                .setPositiveButton("Simpan",(d,w) -> {
                    a.group = group.getText().toString().trim();
                    a.role = role.getText().toString().trim();
                    groupFilter = null;
                    query = "";
                    if (saveAccounts()) showAccountList();
                }).show();
    }

    private void proxyManager() {
        List<Account> options = AccountTools.visible(accounts,"",false);
        List<String> entries = new ArrayList<>();
        for (Account a : options) entries.add(a.name + "\n" + (a.hasProxy() ?
                (a.proxyLabel.isEmpty() ? a.proxyType.toUpperCase(java.util.Locale.ROOT) : a.proxyLabel)
                : "Langsung") + "  ·  " + health.getOrDefault(a.id,"Belum diuji"));
        new AlertDialog.Builder(this).setTitle("Proxy Manager")
                .setItems(entries.toArray(new String[0]), (d,w) -> {
                    Account a = options.get(w);
                    new AlertDialog.Builder(this).setTitle(a.name)
                            .setItems(new String[]{"Edit proxy", "Uji koneksi"}, (dd,i) -> {
                                if (i == 0) showEditForm(a);
                                else chooseIpCheck(a,null,false);
                            }).show();
                }).setNegativeButton("Tutup",null).show();
    }

    private void testRoute(Account route, Button test, TextView result,
                           java.util.function.Supplier<Account> current) {
        new AlertDialog.Builder(this).setTitle("Uji proxy sebelum menyimpan")
                .setMessage("Pilih layanan HTTPS untuk memeriksa alamat IP keluar. "
                        + "Layanan pilihan akan melihat IP koneksi proxy.")
                .setNegativeButton("Batal", null)
                .setNeutralButton("ipify", (d,w) -> probe(route,false,test,result,current))
                .setPositiveButton("Country.is", (d,w) -> probe(route,true,test,result,current)).show();
    }

    private void probe(Account route, boolean country, Button test, TextView result,
                       java.util.function.Supplier<Account> current) {
        test.setEnabled(false);
        result.setTextColor(MUTED);
        result.setText("Menguji koneksi…");
        new Thread(() -> {
            String message;
            int color;
            try {
                IpChecker.Result r = IpChecker.check(route,country);
                message = "Berhasil · " + r.ip + (r.country == null ? "" : " · " + r.country)
                        + " · " + r.elapsedMs + " ms";
                color = latencyColor(r.elapsedMs);
            } catch (Exception e) {
                message = "Gagal. " + HubTools.problem(e);
                color = RED;
            }
            final int tint = color;
            final String status = message;
            runOnUiThread(() -> gate.whenOpen(() -> {
                if (!test.isAttachedToWindow()) return;
                test.setEnabled(true);
                if (!route.sameRoute(current.get())) { result.setText("Konfigurasi berubah. Uji lagi."); return; }
                result.setTextColor(tint);
                result.setText(status);
            }));
        }, "uji-proxy").start();
    }

    private int latencyColor(long ms) {
        return ms < 1000 ? GREEN : ms < 3000 ? (dark ? 0xFFFFCB77 : 0xFF905500) : RED;
    }

    private void appMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 6, 0, "Agent Hub").setEnabled(!accounts.isEmpty());
        menu.getMenu().add(0, 7, 0, "Proxy Manager").setEnabled(!accounts.isEmpty());
        menu.getMenu().add(0, 8, 0, "Broadcast").setEnabled(!accounts.isEmpty());
        menu.getMenu().add(0, 9, 0, "Smart Background" + (backgroundEnabled ? " · Aktif" : ""));
        menu.getMenu().add(0, 10, 0, "Riwayat Broadcast");
        menu.getMenu().add(0, 1, 0, "Unduhan");
        menu.getMenu().add(0, 2, 1, gate.enabled() ? "Matikan kunci privasi" : "Aktifkan kunci privasi");
        menu.getMenu().add(0, 3, 2, "Buat cadangan").setEnabled(!accounts.isEmpty());
        menu.getMenu().add(0, 4, 3, "Pulihkan cadangan");
        menu.getMenu().add(0, 5, 4, "Konek Muse").setEnabled(!accounts.isEmpty());
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 6: agentHub(); break;
                case 7: proxyManager(); break;
                case 8: chooseGroup(); break;
                case 9: smartBackground(); break;
                case 10: broadcastHistory(); break;
                case 1: downloads(); break;
                case 2: gate.toggle(); break;
                case 3: selectBackup(true); break;
                case 4: selectBackup(false); break;
                case 5: chooseAccount(true); break;
                default: return false;
            }
            return true;
        });
        menu.show();
    }

    private void chooseAccount(boolean invite) {
        List<Account> options = AccountTools.visible(accounts, "", false);
        if (broadcast != null) { toast("Selesaikan atau hentikan Broadcast dulu."); return; }
        if (!invite) options.remove(activeAccount);
        if (options.isEmpty()) {
            toast("Tambahkan akun lain untuk beralih.");
            return;
        }
        List<String> labels = new ArrayList<>();
        for (Account a : options) labels.add((a.favorite ? "★  " : "") + a.name);
        new AlertDialog.Builder(this)
                .setTitle(invite ? "Konek Muse melalui akun" : "Pindah akun")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    Account next = options.get(which);
                    if (invite) invitation(next);
                    else openAccount(next);
                })
                .setNegativeButton("Batal", null).show();
    }

    private void invitation(Account a) {
        if (broadcast != null) { toast("Hentikan Broadcast dulu."); return; }
        EditText input = field("Tautan undangan Muse", "", true);
        LinearLayout panel = column();
        panel.setPadding(dp(22), dp(14), dp(22), dp(6));
        panel.addView(text("Buka di akun " + a.name + ". Periksa identitas dan aturan berbagi "
                + "di Muse sebelum menyetujui. Aplikasi tidak mengirim balasan otomatis.", 15, TEXT, false));
        panel.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Konek Muse")
                .setView(panel).setNegativeButton("Batal", null)
                .setPositiveButton("Buka di Muse", null).create();
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> input.setText(""));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String raw = input.getText().toString().trim();
            if (!AccountTools.isInvitation(raw)) {
                input.setError("Gunakan tautan HTTPS lengkap dari muse.ai beserta bagian #.");
                return;
            }
            dialog.dismiss();
            if (a == activeAccount && webView != null && routeReady && !loadFailed) {
                privatePage = true; webView.loadUrl(raw);
            }
            else openAccount(a, raw);
        });
    }

    private static final int EXPORT = 502, IMPORT = 503;
    private int awaitingBackup;
    private final java.util.concurrent.ExecutorService fileIO =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private void selectBackup(boolean export) {
        if (awaitingBackup != 0) return;
        Intent pick = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "application/octet-stream" : "*/*");
        if (export) pick.putExtra(Intent.EXTRA_TITLE, "Muse-Manager.mmb");
        awaitingBackup = export ? EXPORT : IMPORT;
        try { startActivityForResult(pick, awaitingBackup); }
        catch (RuntimeException e) {
            awaitingBackup = 0;
            toast("Pemilih dokumen tidak tersedia.");
        }
    }

    private void backupPassword(boolean export, Uri uri) {
        LinearLayout panel = column();
        panel.setPadding(dp(22),dp(14),dp(22),dp(6));
        panel.addView(text(export ? "Cadangan mencakup pengaturan akun dan kata sandi proxy. "
                + "Simpan kata sandi cadangan di tempat aman. Sesi login tidak ikut."
                : "Akun baru ditambahkan dengan sesi kosong. Akun lama tetap ada.", 15, TEXT, false));
        EditText pass = field("Kata sandi cadangan", "", true);
        EditText confirm = field("Ulangi kata sandi", "", true);
        panel.addView(pass);
        if (export) panel.addView(confirm);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(export ? "Buat cadangan" : "Pulihkan cadangan").setView(panel)
                .setNegativeButton("Batal", null).setPositiveButton(export ? "Enkripsi" : "Baca",null).create();
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> { pass.setText(""); confirm.setText(""); });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (pass.length() < 12) { pass.setError("Gunakan setidaknya 12 karakter."); return; }
            if (export && !TextUtils.equals(pass.getText(),confirm.getText())) {
                confirm.setError("Kata sandi belum cocok."); return;
            }
            char[] key = new char[pass.length()];
            pass.getText().getChars(0,key.length,key,0);
            dialog.dismiss();
            List<Account> copy = export ? snapshot() : null;
            ProgressDialog progress = ProgressDialog.show(this, "", export
                    ? "Mengenkripsi cadangan…" : "Membaca cadangan…",true,false);
            fileIO.execute(() -> {
                List<Account> restored = null;
                boolean success = false;
                try {
                    if (export) {
                        byte[] bytes = AccountBackup.seal(copy, key);
                        try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                            if (out == null) throw new java.io.IOException();
                            out.write(bytes);
                        }
                    } else {
                        try (InputStream in = getContentResolver().openInputStream(uri)) {
                            restored = AccountBackup.read(in, key);
                        }
                    }
                    success = true;
                } catch (Exception ignored) {
                } finally { java.util.Arrays.fill(key, '\0'); }
                final boolean ok = success;
                final List<Account> read = restored;
                runOnUiThread(() -> gate.whenOpen(() -> {
                    progress.dismiss();
                    if (!ok) toast(export ? "Cadangan gagal dibuat. Periksa lokasi penyimpanan."
                            : "File atau kata sandi tidak sesuai. Data lama tetap utuh.");
                    else if (export) toast("Cadangan terenkripsi tersimpan.");
                    else confirmRestore(read);
                }));
            });
        });
    }

    private void confirmRestore(List<Account> candidates) {
        List<Account> add = AccountBackup.additions(accounts, candidates);
        if (add.isEmpty()) { toast("Semua akun sudah ada."); return; }
        new AlertDialog.Builder(this).setTitle("Tambahkan " + add.size() + " akun?")
                .setMessage((candidates.size() - add.size()) + " duplikat dilewati. "
                        + "Periksa pengaturan proxy masing-masing akun sebelum login.")
                .setPositiveButton("Tambahkan", (d,w) -> {
                    accounts.addAll(add);
                    query = "";
                    favoritesOnly = false;
                    if (saveAccounts(() -> toast("Akun dipulihkan."))) showAccountList();
                }).setNegativeButton("Batal",null).show();
    }

    private void showAccountMenu(View anchor, Account a) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 6, 0, a.favorite ? "Hapus dari favorit" : "Jadikan favorit");
        menu.getMenu().add(0, 7, 0, "Konek Muse");
        menu.getMenu().add(0, 8, 0, "Grup dan peran");
        menu.getMenu().add(0, 1, 0, "Edit");
        menu.getMenu().add(0, 2, 1, "Duplikat");
        menu.getMenu().add(0, 3, 2, "Hapus Sesi");
        menu.getMenu().add(0, 5, 3, "Tes Kebocoran");
        menu.getMenu().add(0, 4, 4, "Hapus Akun");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 6:
                    a.favorite = !a.favorite;
                    if (saveAccounts()) { rows.refresh(); accountList.setSelection(0); }
                    return true;
                case 7: invitation(a); return true;
                case 8: organize(a); return true;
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
                    warm.remove(a.id);
                    accounts.remove(a);
                    health.remove(a.id);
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
        EditText group = field("Grup",a.group,false);
        EditText role = field("Peran agen",a.role,false);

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
        TextView verdict = text("",14,MUTED,false);
        LinearLayout manual = column();
        root.addView(manual);
        manual.setVisibility(type.getSelectedItemPosition() == 0 ? View.GONE : View.VISIBLE);
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                verdict.setText("");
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
        EditText routeLabel = field("Misalnya, Jakarta", a.proxyLabel,false);
        manual.addView(label("Label proxy"));
        manual.addView(routeLabel);
        Button test = button("Uji proxy");
        manual.addView(test);
        manual.addView(verdict);
        java.util.function.Supplier<Account> currentRoute = () -> {
            Account probe = new Account();
            int sel = type.getSelectedItemPosition();
            probe.proxyType = sel == 1 ? "http" : sel == 2 ? "https" : sel == 3 ? "socks5" : "none";
            probe.host = host.getText().toString().trim();
            try { probe.port = Integer.parseInt(port.getText().toString().trim()); }
            catch (NumberFormatException ignored) {}
            probe.username = user.getText().toString().trim();
            probe.password = pass.getText().toString();
            return probe;
        };
        TextWatcher clearVerdict = new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int i,int n,int c) {}
            public void onTextChanged(CharSequence s,int i,int n,int c) {}
            public void afterTextChanged(Editable e) { verdict.setText(""); }
        };
        for (EditText e : new EditText[]{host,port,user,pass,paste}) e.addTextChangedListener(clearVerdict);
        test.setOnClickListener(v -> {
            Account probe = currentRoute.get();
            if (paste.length() > 0 || !probe.hasProxy()) {
                verdict.setTextColor(RED);
                verdict.setText("Isi host dan port yang valid. Terapkan tempelan sebelum menguji.");
                return;
            }
            testRoute(probe,test,verdict,currentRoute);
        });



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
        options.addView(sectionTitle("Agent Hub"));
        options.addView(label("Grup"));
        options.addView(group);
        options.addView(label("Peran agen"));
        options.addView(role);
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
            a.group = group.getText().toString().trim();
            a.role = role.getText().toString().trim();
            a.proxyLabel = "none".equals(newType) ? "" : routeLabel.getText().toString().trim();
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
                    health.remove(a.id);
                } else {
                    a.lastIp = existing.lastIp;
                    a.lastCountry = existing.lastCountry;
                    a.lastCountryCode = existing.lastCountryCode;
                    a.lastIpAt = existing.lastIpAt;
                }
                warm.remove(a.id);
                accounts.set(accounts.indexOf(existing), a);
            }
            groupFilter = null;
            if (isNew) { query = ""; favoritesOnly = false; }
            if (!saveAccounts(() -> toast("Tersimpan"))) return;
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
            favoritesOnly = false;
            groupFilter = null;
            query = "";
            if (!saveAccounts(() -> toast(r.valid.size() + " akun dibuat"))) return;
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
        copy.group = a.group;
        copy.role = a.role;
        copy.proxyLabel = a.proxyLabel;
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
                    warm.remove(a.id);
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

    private static final int UPDATE_SETTINGS = 510, UPDATE_FILE = 511;
    private boolean updating;
    private File waitingApk;
    private PreviewUpdates.Entry waitingEntry;

    private void checkPreview() {
        if (updating) return;
        updating = true;
        toast("Mengecek versi uji…");
        fileIO.execute(() -> {
            try {
                PreviewUpdates.Entry entry = PreviewUpdates.latest();
                long installed = PreviewUpdates.version(getPackageManager().getPackageInfo(getPackageName(),0));
                runOnUiThread(() -> gate.whenOpen(() -> {
                    updating = false;
                    if (entry == null) { toast("Kanal uji belum tersedia. Pilih APK dari penyimpanan."); return; }
                    if (entry.code <= installed) { toast("Versi uji ini sudah terbaru."); return; }
                    new AlertDialog.Builder(this).setTitle("Versi " + entry.version)
                            .setMessage("Unduh " + r0(entry.size) + " dari GitHub? Aplikasi akan memeriksa "
                                    + "ukuran, SHA-256, paket, versi dan tanda tangan.")
                            .setPositiveButton("Unduh", (d,w) -> getUpdate(entry,null))
                            .setNegativeButton("Nanti", null).show();
                }));
            } catch (Exception e) {
                runOnUiThread(() -> gate.whenOpen(() -> {
                    updating = false;
                    toast("Kanal uji tidak dapat diakses. Coba lagi atau pilih APK lokal.");
                }));
            }
        });
    }

    private void pickUpdate() {
        if (updating) return;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/vnd.android.package-archive"), UPDATE_FILE);
        } catch (RuntimeException e) { toast("Pemilih APK tidak tersedia."); }
    }

    private void getUpdate(PreviewUpdates.Entry entry, Uri uri) {
        if (updating) return;
        updating = true;
        ProgressDialog dialog = ProgressDialog.show(this, "", "Memeriksa APK…",true,false);
        fileIO.execute(() -> {
            try {
                PreviewUpdates.Candidate candidate = PreviewUpdates.obtain(this,entry,uri);
                File apk = candidate.file;
                String version = candidate.version;
                runOnUiThread(() -> gate.whenOpen(() -> {
                    updating = false;
                    dialog.dismiss();
                    new AlertDialog.Builder(this).setTitle("Pasang " + version + "?")
                            .setMessage("Tanda tangan cocok dengan aplikasi uji ini. Android akan "
                                    + "meminta konfirmasi instalasi.")
                            .setPositiveButton("Lanjutkan", (d,w) -> installPreview(apk,entry))
                            .setNegativeButton("Batal", (d,w) -> apk.delete())
                            .setOnCancelListener(d -> apk.delete()).show();
                }));
            } catch (Exception e) {
                runOnUiThread(() -> gate.whenOpen(() -> {
                    updating = false;
                    dialog.dismiss();
                    toast("APK tidak tersedia atau gagal verifikasi. Gunakan versi uji lebih baru dengan kunci yang sama.");
                }));
            }
        });
    }

    private void installPreview(File apk, PreviewUpdates.Entry entry) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this).setTitle("Izin instalasi Android")
                    .setMessage("Izinkan Muse Manager Uji memasang pembaruan, lalu kembali ke sini. "
                            + "Kamu bisa mencabut izin ini setelah instalasi.")
                    .setPositiveButton("Buka pengaturan", (d,w) -> {
                        waitingApk = apk; waitingEntry = entry;
                        try {
                            startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName())), UPDATE_SETTINGS);
                        } catch (RuntimeException e) {
                            waitingApk = null; waitingEntry = null;
                            apk.delete();
                            toast("Pengaturan instalasi tidak tersedia.");
                        }
                    }).setNegativeButton("Batal", (d,w) -> apk.delete())
                    .setOnCancelListener(d -> apk.delete()).show();
            return;
        }
        fileIO.execute(() -> {
            try {
                PreviewUpdates.verify(this,apk,entry);
                runOnUiThread(() -> gate.whenOpen(() -> {
                    try {
                        Uri uri = FileProvider.getUriForFile(this,getPackageName()+".fileprovider",apk);
                        startActivity(new Intent(Intent.ACTION_VIEW)
                                .setDataAndType(uri,"application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (RuntimeException e) { apk.delete(); toast("Pemasang Android tidak tersedia."); }
                }));
            } catch (Exception e) {
                apk.delete();
                runOnUiThread(() -> toast("Berkas verifikasi tidak lagi sesuai."));
            }
        });
    }

    private final WarmPages warm = new WarmPages();
    private final CaptureGate capture = new CaptureGate(this);
    private boolean backgroundEnabled, multiSession, privatePage, pageReady, callMode, foreground;
    private WebView resumedPage;

    private void smartBackground() {
        boolean supported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Smart Background")
                .setMessage(supported ? "Simpan hingga dua halaman akun langsung selama lima menit. "
                        + "Halaman dijeda. Mengganti proxy, memakai media, atau mengunci aplikasi "
                        + "dapat menutupnya. Simpan draf penting sebelum berpindah."
                        : "WebView ini belum mendukung profil terpisah. Halaman tetap ditutup saat beralih akun.")
                .setNegativeButton("Tutup", null);
        if (supported || backgroundEnabled) {
            dialog.setPositiveButton(backgroundEnabled ? "Matikan" : "Aktifkan", (d,w) -> {
                backgroundEnabled = !backgroundEnabled;
                if (!backgroundEnabled) warm.clear();
                getSharedPreferences("options", MODE_PRIVATE).edit().putBoolean("warm",backgroundEnabled).apply();
                toast(backgroundEnabled ? "Smart Background aktif." : "Halaman tersimpan ditutup.");
            });
        }
        dialog.show();
    }

    private void parkPage() {
        if (!backgroundEnabled || webView == null || !foreground || gate.locked() || !pageReady
                || capture.accessed || broadcast != null || callMode || pendingPicker != null || blobJob != null) return;
        if (HubTools.canKeep(activeAccount,multiSession,routeReady && !loadFailed,
                privatePage,webView.getUrl())) {
            try {
                warm.keep(activeAccount.id,webView);
                webView = null;
            } catch (RuntimeException ignored) { warm.clear(); }
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) warm.clear();
    }

    boolean permitsCapture(WebView owner, int generation, String origin) {
        return foreground && !gate.locked() && routeReady && !loadFailed && broadcast == null
                && owner != null && webView == owner && generation == pageGeneration
                && HubTools.sameMuse(owner.getUrl(),origin);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        capture.result(code,permissions,results);
    }

    private void voiceMode(Account a) {
        if (a.hasProxy() || broadcast != null) {
            toast("Panggilan WebRTC hanya tersedia pada koneksi langsung di luar Broadcast."); return;
        }
        boolean enable = !callMode;
        new AlertDialog.Builder(this).setTitle(enable ? "Aktifkan mode panggilan?" : "Akhiri mode panggilan?")
                .setMessage(enable ? "WebRTC bisa memperlihatkan IP perangkat. Hanya gunakan di Muse "
                        + "untuk akun ini. Kamera dan mikrofon tetap memerlukan persetujuan. "
                        + "Simpan draf sebelum halaman dimuat ulang."
                        : "Halaman akan dibuka ulang dengan pembatasan WebRTC.")
                .setPositiveButton(enable ? "Aktifkan" : "Akhiri", (d,w) -> {
                    warm.clear();
                    if (activeAccount == a) openAccount(a,HOME_URL,enable);
                }).setNegativeButton("Batal",null).show();
    }

    // ---------------------------------------------------------------- buka akun / WebView

    private void openAccount(Account a) { openAccount(a, HOME_URL); }

    private void openAccount(Account a, String destination) { openAccount(a,destination,false); }

    private void openAccount(Account a, String destination, boolean voice) {
        if (gate.locked() || !accounts.contains(a)) return;
        rows = null;
        accountList = null;
        boolean allowWarm = backgroundEnabled && "none".equals(a.proxyType)
                && HOME_URL.equals(destination) && !voice && broadcast == null
                && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        if (!allowWarm) warm.clear();
        WebView savedPage = allowWarm ? warm.take(a.id) : null;
        if (allowWarm && activeAccount != a) parkPage();
        destroyWebView();
        stopBridge();
        activeAccount = a;
        callMode = voice;
        resumedPage = savedPage;
        privatePage = !HOME_URL.equals(destination);
        pageReady = false;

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
        TextView title = text(a.name + "  ⌄", 16, TEXT, true);
        title.setContentDescription("Pindah akun");
        title.setMinHeight(dp(48));
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setOnClickListener(v -> chooseAccount(false));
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
        queueBar(root,a);

        webView = savedPage == null ? new WebView(this) : savedPage;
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
        multiSession = multiProfile;
        if (multiProfile) {
            try {
                if (savedPage == null) WebViewCompat.setProfile(opened, a.profileName());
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
                capture.request(opened,pageGeneration,request);
            }

            @Override public void onPermissionRequestCanceled(PermissionRequest request) {
                capture.cancel(request);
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
                if (gate.locked() || view != webView || !routeReady || loadFailed || pendingPicker != null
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
            if (!gate.locked() && webView == opened && activeAccount == a && routeReady) {
                startDownload(url, userAgent, contentDisposition, mimeType);
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url,
                                      android.graphics.Bitmap favicon) {
                if (view != webView) return;
                capture.cancel(null);
                pageReady = false;
                pageGeneration++;
                loadFailed = false;
                // Blokir GPS/WebRTC + samakan zona/bahasa sedini mungkin.
                injectLeakGuard(view, a);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != webView || loadFailed) return;
                pageReady = true;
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
                capture.cancel(null);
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
            prepareRoute(a, opened, destination);
        } else {
            // Tunggu callback penghapusan cookie sebelum memuat akun berikut.
            setStatus("Membersihkan sesi sebelumnya…");
            WebStorage.getInstance().deleteAllData();
            sessionCookies.removeAllCookies(removed -> {
                if (webView == opened && activeAccount == a) prepareRoute(a, opened, destination);
            });
        }
    }

    private String statusPrefix(Account a) {
        return a.hasProxy() ? "Proxy " + a.proxyType.toUpperCase(java.util.Locale.ROOT)
                : "Tanpa proxy";
    }

    private void prepareRoute(Account a, WebView opened, String destination) {
        try {
            applyProxyThenLoad(a, opened, destination);
        } catch (RuntimeException e) {
            routeReady = false;
            stopBridge();
            setStatus("Gagal mengatur koneksi. Periksa proxy dan buka ulang akun.");
        }
    }

    private void applyProxyThenLoad(Account a, WebView opened, String destination) {
        Runnable load = () -> {
            if (webView != opened || activeAccount != a) return;
            routeReady = true;
            setStatus(statusPrefix(a) + " • Memuat muse.ai…");
            if (opened == resumedPage && "none".equals(a.proxyType)) {
                resumedPage = null;
                opened.getSettings().setBlockNetworkLoads(false);
                opened.onResume();
                pageReady = true;
                setStatus("Halaman dilanjutkan · Koneksi langsung");
            } else opened.loadUrl(destination);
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
        if (requestCode == PrivacyGate.REQUEST) { gate.result(resultCode); return; }
        gate.whenOpen(() -> handleSelection(requestCode, resultCode, data));
    }

    private void handleSelection(int requestCode, int resultCode, Intent data) {
        if (requestCode == UPDATE_SETTINGS) {
            File apk = waitingApk;
            PreviewUpdates.Entry entry = waitingEntry;
            waitingApk = null; waitingEntry = null;
            if (apk != null && getPackageManager().canRequestPackageInstalls()) installPreview(apk,entry);
            else {
                if (apk != null) apk.delete();
                toast("Pemasangan dibatalkan.");
            }
            return;
        }
        if (requestCode == UPDATE_FILE) {
            Uri uri = data == null ? null : data.getData();
            if (resultCode == RESULT_OK && safeSelectedFile(uri)) getUpdate(null,uri);
            return;
        }
        if (requestCode == EXPORT || requestCode == IMPORT) {
            if (awaitingBackup != requestCode) return;
            awaitingBackup = 0;
            if (resultCode != RESULT_OK) return;
            Uri uri = data == null ? null : data.getData();
            if (!safeSelectedFile(uri)) { toast("Lokasi dokumen tidak valid."); return; }
            backupPassword(requestCode == EXPORT, uri);
            return;
        }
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
        Uri uri;
        String name, mime;
        long size = -1;
    }

    private PickedFile describe(Uri uri) {
        ContentResolver resolver = getContentResolver();
        PickedFile f = new PickedFile();
        f.uri = uri;
        f.mime = resolver.getType(uri);
        if (TextUtils.isEmpty(f.mime)) f.mime = "application/octet-stream";
        f.name = "file";
        try (Cursor c = resolver.query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null,null,null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && !c.isNull(i)) f.name = c.getString(i);
                i = c.getColumnIndex(OpenableColumns.SIZE);
                if (i >= 0 && !c.isNull(i)) f.size = c.getLong(i);
            }
        } catch (RuntimeException ignored) {}
        return f;
    }

    private void injectPickedFiles(UploadRequest request, List<Uri> uris) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Menyiapkan file");
        progress.setMessage("Memeriksa ukuran…");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();
        fileIO.execute(() -> {
            boolean large = false, success = false;
            try {
                List<PickedFile> files = new ArrayList<>();
                long known = 0;
                boolean exact = true;
                for (Uri uri : uris) {
                    PickedFile f = describe(uri);
                    if (f.size < 0) exact = false;
                    else if (f.size > UploadInjector.MAX_INJECT_BYTES - known) {
                        large = true;
                        return;
                    } else known += f.size;
                    files.add(f);
                }
                if (!"input".equals(uploadJs(request, UploadInjector.JS_FIND_INPUT))) return;
                long sent = 0;
                byte[] buffer = new byte[UploadInjector.CHUNK_BYTES];
                for (PickedFile f : files) {
                    if (!"ok".equals(uploadJs(request, UploadInjector.jsBeginFile(f.name,f.mime)))) return;
                    try (InputStream stream = getContentResolver().openInputStream(f.uri)) {
                        if (stream == null) throw new java.io.IOException();
                        int n;
                        while ((n = UploadInjector.readPart(stream, buffer)) > 0) {
                            if (sent + n > UploadInjector.MAX_INJECT_BYTES) {
                                large = true;
                                return;
                            }
                            String encoded = android.util.Base64.encodeToString(buffer,0,n,
                                    android.util.Base64.NO_WRAP);
                            if (!"ok".equals(uploadJs(request, UploadInjector.jsChunk(encoded)))) return;
                            sent += n;
                            final long done = sent, total = exact ? known : -1;
                            runOnUiThread(() -> {
                                if (!request.current()) return;
                                progress.setMessage("Diproses " + r0(done));
                                if (total > 0) progress.setProgress((int) (done * 100 / total));
                                else progress.setIndeterminate(true);
                            });
                        }
                    }
                }
                success = ("ok:" + files.size()).equals(uploadJs(request, UploadInjector.JS_FINISH));
            } catch (Exception ignored) {
            } finally {
                final boolean oversized = large, delivered = success;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    progress.dismiss();
                    if (request.owner == webView && request.generation == pageGeneration) {
                        request.owner.evaluateJavascript(UploadInjector.JS_CLEAR,null);
                    }
                    if (!request.current() || gate.locked()) return;
                    if (oversized) {
                        toast("Lebih dari 60 MB. Pilih ulang lewat pemilih halaman.");
                        triggerUploadLegacy(request.account);
                    } else if (delivered) {
                        setStatus(statusPrefix(request.account) + " · File diserahkan ke halaman.");
                    } else {
                        toast("File belum diserahkan. Coba lagi saat halaman siap atau gunakan cara lama.");
                    }
                });
            }
        });
    }

    private String uploadJs(UploadRequest request, String js) throws Exception {
        return evaluate(request.owner, request.generation, js, request);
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
        menu.getMenu().add(0, 16, 0, callMode ? "Akhiri panggilan" : "Mode panggilan");
        menu.getMenu().add(0, 13, 0, "Pindah akun");
        menu.getMenu().add(0, 14, 0, "Konek Muse");
        menu.getMenu().add(0, 15, 0, "Unduhan");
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
                case 16: voiceMode(a); return true;
                case 13: chooseAccount(false); return true;
                case 14: invitation(a); return true;
                case 15: downloads(); return true;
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

    final List<MediaStoreSink> history = new ArrayList<>();
    private AlertDialog downloadPanel;
    private DownloadTask blobJob;

    void downloads() {
        if (downloadPanel != null) downloadPanel.dismiss();
        LinearLayout list = column();
        list.setPadding(dp(20),dp(12),dp(20),0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        List<Runnable> updates = new ArrayList<>();
        if (history.isEmpty()) list.addView(text("Belum ada unduhan di sesi ini.", 15, MUTED, false));
        for (MediaStoreSink sink : history) {
            DownloadTask task = sink.task;
            TextView name = text("",16,TEXT,true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            list.addView(name);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            list.addView(bar, -1, dp(8));
            LinearLayout line = row();
            line.setPadding(0,0,0,dp(14));
            TextView state = text("",13,MUTED,false);
            Button action = smallButton("");
            line.addView(state,weighted(1));
            line.addView(action);
            list.addView(line);
            updates.add(() -> {
                boolean finished = task.finished;
                name.setText(task.name);
                bar.setVisibility(finished ? View.GONE : View.VISIBLE);
                bar.setIndeterminate(task.total <= 0);
                if (task.total > 0) bar.setProgress((int) (100.0 * task.done / task.total));
                state.setText(task.state + " · " + r0(task.done)
                        + (finished || task.total <= 0 ? "" : " / " + r0(task.total)));
                action.setText(finished ? "Buka" : "Batalkan");
                action.setVisibility(finished && !"Selesai".equals(task.state) ? View.GONE : View.VISIBLE);
                action.setEnabled(!task.cancelled && !"Menyimpan".equals(task.state));
                action.setOnClickListener(v -> {
                    if (finished) openDownloadedFile(sink, task.name);
                    else task.cancel();
                });
            });
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Unduhan sesi ini")
                .setView(scroll).setPositiveButton("Tutup", null)
                .setNeutralButton("Bersihkan riwayat", (d,w) -> history.removeIf(s -> s.task.finished))
                .create();
        downloadPanel = dialog;
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing() || isDestroyed()) return;
                boolean active = false;
                for (MediaStoreSink sink : history) active |= !sink.task.finished;
                for (Runnable update : updates) update.run();
                if (active) list.postDelayed(this, 300);
            }
        };
        if (gate.enabled()) dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> {
            list.removeCallbacks(tick);
            if (downloadPanel == dialog) downloadPanel = null;
        });
        dialog.show();
        tick.run();
    }

    private interface Transfer {
        void write(MediaStoreSink sink) throws Exception;
    }

    private void transfer(Account owner, String label, boolean blob, Transfer action) {
        if (isDestroyed() || gate.locked()) return;
        int active = 0;
        for (MediaStoreSink item : history) if (!item.task.finished) active++;
        if (active >= 3) { toast("Tunggu salah satu unduhan selesai."); return; }
        MediaStoreSink sink = new MediaStoreSink();
        DownloadTask job = sink.task;
        job.name = label;
        if (blob) blobJob = job;
        history.add(0, sink);
        while (history.size() > 20) {
            int i = history.size() - 1;
            while (!history.get(i).task.finished) i--;
            history.remove(i);
        }
        downloads();
        new Thread(() -> {
            boolean ok = false;
            try {
                job.start();
                action.write(sink);
                ok = true;
            } catch (Exception error) {
                sink.abort();
            } finally {
                job.finish(ok);
                runOnUiThread(() -> {
                    if (job == blobJob) blobJob = null;
                    if (isFinishing() || isDestroyed() || gate.locked() || activeAccount != owner) return;
                    setStatus("Unduhan · " + job.state);
                    if (downloadPanel == null && "Selesai".equals(job.state)) {
                        showDownloadDoneDialog(sink, job.name);
                    }
                });
            }
        }, "unduhan").start();
    }

    private void doDownload(Account a, String url, String userAgent,
                            String mimeType, boolean viaProxy) {
        if (activeAccount != a || sessionCookies == null || !routeReady) return;
        final String cookie = sessionCookies.getCookie(url);
        transfer(a, viaProxy ? "Melalui proxy" : "Koneksi langsung", false, sink ->
                Downloader.download(a, url, cookie, userAgent, mimeType, sink, sink.task, viaProxy));
    }

    /** Worker menunggu satu balasan WebView pada satu waktu dan berhenti saat halaman berubah. */
    private String evaluate(WebView page, int generation, String js) throws Exception {
        return evaluate(page,generation,js,null);
    }

    private String evaluate(WebView page, int generation, String js, UploadRequest upload)
            throws Exception {
        java.util.concurrent.CompletableFuture<String> answer = new java.util.concurrent.CompletableFuture<>();
        runOnUiThread(() -> {
            if (answer.isDone() || webView != page || generation != pageGeneration || loadFailed || isDestroyed()
                    || (upload != null && (gate.locked() || !upload.current()))) {
                answer.cancel(false);
                return;
            }
            page.evaluateJavascript(js, value -> {
                if (webView != page || generation != pageGeneration) answer.cancel(false);
                else answer.complete(BlobDownloader.unquoteJsResult(value));
            });
        });
        try { return answer.get(25, java.util.concurrent.TimeUnit.SECONDS); }
        finally { answer.cancel(false); }
    }

    private void startBlobDownload(Account a, String url, String disposition, String mimeHint) {
        if (webView == null || blobJob != null) { toast("Tunggu unduhan halaman selesai."); return; }
        WebView page = webView;
        int generation = pageGeneration;
        transfer(a, "File dari halaman", true, sink -> {
            DownloadTask job = sink.task;
            try {
                evaluate(page,generation,BlobDownloader.jsStart(url));
                long deadline = SystemClock.elapsedRealtime() + 60000;
                String status;
                do {
                    job.check();
                    status = evaluate(page,generation,BlobDownloader.JS_STATUS);
                    if (status == null || status.startsWith("error") || status.equals("none")
                            || SystemClock.elapsedRealtime() > deadline) throw new java.io.IOException();
                    if (status.startsWith("ready:")) break;
                    Thread.sleep(250);
                } while (true);
                String[] parts = status.split(":",4);
                long size = Long.parseLong(parts[1]);
                if (size < 0 || BlobDownloader.exceedsCap(size)) throw new java.io.IOException();
                String type = parts.length > 2 ? java.net.URLDecoder.decode(parts[2],"UTF-8") : "";
                String suggested = parts.length > 3 ? java.net.URLDecoder.decode(parts[3],"UTF-8") : "";
                String mime = type.isEmpty() ? mimeHint : type;
                String fileName = BlobDownloader.fileNameFor(disposition, suggested, mime);
                try (java.io.OutputStream out = sink.open(fileName,mime,size)) {
                    for (int i = 0; i < BlobDownloader.chunkCount(size); i++) {
                        job.check();
                        long offset = BlobDownloader.chunkOffset(i);
                        int length = BlobDownloader.chunkLength(size,i);
                        String b64 = evaluate(page,generation,BlobDownloader.jsChunk(offset,length));
                        byte[] bytes = java.util.Base64.getDecoder().decode(b64);
                        if (bytes.length != length) throw new java.io.IOException();
                        out.write(bytes);
                        job.onProgress(offset + length,size);
                    }
                }
                sink.commit();
            } finally {
                runOnUiThread(() -> {
                    if (page == webView && pageGeneration == generation) {
                        page.evaluateJavascript(BlobDownloader.JS_CLEANUP,null);
                    }
                });
            }
        });
    }

    private void startDataDownload(Account a, String url, String disposition, String mimeHint) {
        transfer(a, "File lokal", false, sink -> {
            BlobDownloader.DataUrl d = BlobDownloader.parseDataUrl(url);
            String name = BlobDownloader.fileNameFor(disposition,null,
                    mimeHint != null && !mimeHint.isEmpty() ? mimeHint : d.mime);
            try (java.io.OutputStream out = sink.open(name,d.mime,d.bytes.length)) {
                for (int offset = 0; offset < d.bytes.length;) {
                    sink.task.check();
                    int size = Math.min(65536,d.bytes.length - offset);
                    out.write(d.bytes,offset,size);
                    offset += size;
                    sink.task.onProgress(offset,d.bytes.length);
                }
            }
            sink.commit();
        });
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
    class MediaStoreSink implements Downloader.Sink {
        final DownloadTask task = new DownloadTask("");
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
            task.check();
            task.name = fileName;
            task.total = totalBytes;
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
            for (int i = 0; i < 1000; i++) {
                File candidate = new File(dir, i == 0 ? fileName : i + "-" + fileName);
                if (!candidate.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile()))
                    throw new java.io.IOException();
                if (candidate.createNewFile()) {
                    legacyFile = candidate;
                    task.name = candidate.getName();
                    return new FileOutputStream(candidate);
                }
            }
            throw new java.io.IOException();
        }

        @Override
        public void commit() throws Exception {
            task.committing();
            if (uri != null) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                if (getContentResolver().update(uri, values, null, null) < 1)
                    throw new java.io.IOException();
                task.name = savedFileName(task.name);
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
        if (!(callMode && !a.hasProxy() && !HubTools.origin(view.getUrl()).isEmpty()))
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
                ipError = HubTools.problem(e);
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
        if (callMode) sb.append("Mode panggilan aktif. IP dapat terlihat. ");
        sb.append("WebRTC belum diuji lewat jaringan. ");
        if (!pageOpen || pageTz == null) {
            sb.append("Status skrip belum diperiksa.");
        } else {
            sb.append(blocked ? "Halaman melaporkan skrip aktif." : "Skrip belum terkonfirmasi.");
        }
        sb.append("\nKamera dan mikrofon memerlukan persetujuan per permintaan.\n\n");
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
        if (webView == null && !editing && rows != null) rows.refresh();
    }

    private boolean acceptIpResult(Account a, IpChecker.Result r) {
        if (isDestroyed() || isFinishing() || !accounts.contains(a)) return false;
        if (r != null) delays.put(a.id,r.elapsedMs);
        health.put(a.id, r == null ? "Gagal saat dicek" : "Berhasil  ·  " + r.elapsedMs + " ms");
        if (r != null) {
            a.lastIp = r.ip;
            a.lastCountry = r.country == null ? "" : r.country;
            a.lastCountryCode = r.countryCode == null ? "" : r.countryCode;
            a.lastIpAt = System.currentTimeMillis();
            if (!saveAccounts()) return false;
        }
        return !gate.locked() && !editing && (activeAccount == null || activeAccount == a);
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
                msg = "Cek IP gagal. " + HubTools.problem(e);
            }
            String finalMsg = msg;
            IpChecker.Result result = r;
            runOnUiThread(() -> {
                if (!acceptIpResult(a, result)) return;
                if (target != null && target == statusBar) target.setText(finalMsg);
                else if (webView == null && !editing && rows != null) rows.refresh();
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
        capture.cancel(null);
        capture.accessed = false;
        callMode = false;
        resumedPage = null;
        if (blobJob != null) blobJob.cancel();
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
