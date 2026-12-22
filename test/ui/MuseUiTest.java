package id.lizaa.musemanager;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import javax.crypto.SecretKey;
import javax.crypto.KeyGenerator;
import android.widget.PopupMenu;
import android.widget.CompoundButton;
import android.graphics.Bitmap;
import org.robolectric.shadows.ShadowPopupMenu;
import org.robolectric.shadows.ShadowAlertDialog;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import java.io.FileOutputStream;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35}, qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MuseUiTest {
    private MainActivity app;
    private AccountStore store;

    // Robolectric tidak menyediakan Android Keystore. Kunci ephemeral hanya untuk JVM tes.
    public static class TestActivity extends MainActivity {
        private SecretKey key;
        @Override void executeStore(Runnable task) { task.run(); }
        @Override AccountStore openStore() {
            return new AccountStore(this, create -> {
                if (key == null && create) {
                    KeyGenerator generator = KeyGenerator.getInstance("AES");
                    generator.init(256);
                    key = generator.generateKey();
                }
                return key;
            });
        }
    }

    @Before public void launch() {
        app = Robolectric.buildActivity(TestActivity.class).setup().get();
        store = app.openStore();
        assertEquals("id.lizaa.musemanager.preview", app.getPackageName());
    }

    private View root() { return app.findViewById(android.R.id.content); }

    private TextView find(View view, String label) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof TextView) {
            TextView t = (TextView) view;
            if (label.contentEquals(t.getText()) || label.equals(t.getHint())
                    || label.equals(t.getContentDescription())) return t;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i=0; i<group.getChildCount(); i++) {
                TextView hit = find(group.getChildAt(i), label);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private TextView get(String label) {
        shadowOf(Looper.getMainLooper()).idle();
        TextView t = find(root(), label);
        assertNotNull(label, t);
        return t;
    }

    private void tap(String label) {
        TextView button = get(label);
        assertTrue(label, button.isEnabled());
        if (button instanceof CompoundButton) {
            CompoundButton checkbox = (CompoundButton) button;
            boolean before = checkbox.isChecked();
            checkbox.performClick();
            assertNotEquals(label, before, checkbox.isChecked());
        } else {
            assertTrue(label, button.performClick());
        }
    }

    private void screenshot(String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        if (Build.VERSION.SDK_INT < 35) return;
        View root = root();
        int w = root.getWidth(), h = root.getHeight();
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(bitmap));
        try (FileOutputStream file = new FileOutputStream("build/ui/screens/" + name + ".png")) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
        }
    }

    @Test public void accountForm() throws Exception {
        int[] pos = new int[2];
        get("＋ Tambah akun").getLocationOnScreen(pos);
        assertTrue("Tambah akun harus langsung terlihat", pos[1] + get("＋ Tambah akun").getHeight()
                <= root().getHeight());
        screenshot("start");
        tap("＋ Tambah akun");
        screenshot("form");
        tap("Simpan");
        assertTrue(store.load().isEmpty());
        get("Misalnya, Studio").setText("Studio");
        tap("Simpan");
        assertEquals("Studio", store.load().get(0).name);
        screenshot("accounts");
        tap("＋ Tambah akun");
        app.onBackPressed();
        get("Studio");
    }

    @Test public void importRequiresFreshPreview() throws Exception {
        tap("Impor proxy");
        EditText input = (EditText) get("user:pass@host:8080\nuser:pass@host:1080\nhttps://token.host:7149");
        input.setText("server.example:8080");
        tap("Pratinjau");
        assertTrue(get("Buat 1 Akun").isEnabled());
        input.setText("satu.example:8080\ndua.example:1080\nsatu.example:8080");
        assertFalse(get("Buat Akun").isEnabled());
        tap("Pratinjau");
        screenshot("import");
        tap("Buat 2 Akun");
        assertEquals(2, store.load().size());
        assertEquals("satu.example", store.load().get(0).host);
        assertEquals("socks5", store.load().get(1).proxyType);
        int[] pos = new int[2];
        get("Buka Muse").getLocationOnScreen(pos);
        assertTrue("Kartu pertama harus langsung terlihat", pos[1] < root().getHeight());
        screenshot("list");
    }

    @Test public void proxyForm() throws Exception {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Draf");
        get("user:pass@host:8080").setText("https://user:pass@server.example:8888");
        tap("Simpan");
        assertTrue(store.load().isEmpty());
        tap("Isi dari Tempelan");
        assertEquals("server.example", get("Host proxy (mis. gate.contoh.net)").getText().toString());
        TextView port = get("Port (mis. 8080)");
        port.setText("999999999999999");
        tap("Simpan");
        assertTrue(store.load().isEmpty());
        port.setText("8888");
        tap("Simpan");
        Account saved = store.load().get(0);
        assertEquals("https", saved.proxyType);
        assertEquals("pass", saved.password);
        assertEquals(8888, saved.port);
    }

    @Test public void importBack() {
        tap("Impor proxy");
        app.onBackPressed();
        get("Muse Manager");
        assertTrue(store.load().isEmpty());
        assertFalse(app.isFinishing());
    }

    @Config(qualifiers = "w320dp-h600dp-xhdpi")
    @Test public void openAndClose() throws Exception {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Studio dengan nama yang sangat panjang");
        tap("Simpan");
        tap("Buka Muse");
        TextView menu = get("Menu halaman");
        int[] pos = new int[2];
        menu.getLocationOnScreen(pos);
        assertTrue(pos[0] + menu.getWidth() <= root().getWidth());
        tap("Kembali ke daftar akun");
        get("Buka Muse");
    }

    private void choose(String name, int id) {
        tap("Opsi akun " + name);
        PopupMenu menu = ShadowPopupMenu.getLatestPopupMenu();
        assertTrue(shadowOf(menu).getOnMenuItemClickListener()
                .onMenuItemClick(menu.getMenu().findItem(id)));
        menu.dismiss();
    }

    @Test public void editDuplicateAndDelete() {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Draf");
        tap("Simpan");
        String profile = store.load().get(0).profileName();
        choose("Draf", 1);
        get("Misalnya, Studio").setText("Studio");
        tap("Simpan");
        assertEquals(profile, store.load().get(0).profileName());
        choose("Studio", 2);
        assertEquals(2, store.load().size());
        assertNotEquals(profile, store.load().get(1).profileName());
        choose("Studio salinan", 4);
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        get("Studio");
        assertEquals(1, store.load().size());
        assertEquals(profile, store.load().get(0).profileName());
    }

    @Test public void advancedSettingsAndCancel() {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Tulis");
        tap("Pengaturan lanjutan  ⌄");
        tap("Mode desktop (tampilan layar lebar)");
        tap("Download selalu lewat proxy");
        tap("Simpan");
        assertTrue(store.load().get(0).desktopMode);
        assertTrue(store.load().get(0).downloadAlwaysProxy);
        choose("Tulis", 1);
        get("Misalnya, Studio").setText("Ganti");
        tap("Batal");
        assertEquals("Tulis", store.load().get(0).name);
    }

    @Test public void sessionClearCanBeCancelled() {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Satu");
        tap("Simpan");
        choose("Satu", 3);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(dialog.isShowing());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        get("Satu");
        assertEquals(1, store.load().size());
    }

    @Test public void previewInfo() {
        tap("Info");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(dialog.isShowing());
        assertEquals("Cek pembaruan", dialog.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
        dialog.dismiss();
    }

    @Test public void parseRelease() throws Exception {
        String data = "{\"tag_name\":\"v3.11\",\"assets\":[{\"name\":\"app.apk\","
                + "\"browser_download_url\":\"https://example.com/app.apk\",\"size\":123}]}";
        UpdateChecker.Release release = UpdateChecker.parseRelease(data);
        assertEquals("3.11", release.version);
        assertEquals(123, release.apkSize);
        assertNull(UpdateChecker.parseRelease("{\"tag_name\":\"v3.11\",\"assets\":[]}"));
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences("akun", 0);
    }

    private Account fixture() {
        Account a = new Account();
        a.name = "SYNTHETIC_ACCOUNT";
        a.proxyType = "https";
        a.host = "token-test.example";
        a.port = 443;
        a.username = "SYNTHETIC_USER";
        a.password = "SYNTHETIC_PASSWORD";
        a.lastIp = "192.0.2.44";
        return a;
    }

    @Test public void migratesLegacyAccountAndRemovesPlaintext() throws Exception {
        Account a = fixture();
        String legacy = new org.json.JSONArray().put(a.toJson()).toString();
        prefs().edit().putString("daftar_akun_json", legacy).commit();
        assertEquals(a.profileName(), store.load().get(0).profileName());
        assertFalse(prefs().contains("daftar_akun_json"));
        String encoded = prefs().getString("akun_gcm_v1", null);
        assertNotNull(encoded);
        String raw = new String(java.util.Base64.getDecoder().decode(encoded),
                java.nio.charset.StandardCharsets.ISO_8859_1);
        for (String secret : new String[]{a.name, a.host, a.username, a.password, a.lastIp}) {
            assertFalse(raw.contains(secret));
            assertFalse(prefs().getAll().toString().contains(secret));
        }
        assertEquals(a.password, app.openStore().load().get(0).password);
        assertTrue(store.save(java.util.Collections.singletonList(a)));
        assertNotEquals(encoded, prefs().getString("akun_gcm_v1", null));
    }

    @Test public void missingKeyDoesNotOverwriteAccounts() {
        store.load();
        assertTrue(store.save(java.util.Collections.singletonList(fixture())));
        String record = prefs().getString("akun_gcm_v1", null);
        AccountStore locked = new AccountStore(app, create -> {
            assertFalse(create);
            throw new java.security.KeyStoreException();
        });
        assertThrows(IllegalStateException.class, locked::load);
        assertFalse(locked.save(new java.util.ArrayList<>()));
        assertEquals(record, prefs().getString("akun_gcm_v1", null));
    }

    @Test public void noFallbackAfterStorageDamage() {
        store.load();
        assertTrue(store.save(java.util.Collections.singletonList(fixture())));
        prefs().edit().putString("akun_gcm_v1", "rusak").putString("daftar_akun_json", "[]").commit();
        assertThrows(IllegalStateException.class, store::load);
        assertFalse(store.save(new java.util.ArrayList<>()));
        assertEquals("rusak", prefs().getString("akun_gcm_v1", null));
    }

    @Test public void migrationFailureKeepsOriginalData() throws Exception {
        AccountStore locked = new AccountStore(app, create -> { throw new java.security.KeyStoreException(); });
        String legacy = new org.json.JSONArray().put(fixture().toJson()).toString();
        prefs().edit().putString("daftar_akun_json", legacy).commit();
        assertThrows(IllegalStateException.class, locked::load);
        assertEquals(legacy, prefs().getString("daftar_akun_json", null));
        assertFalse(prefs().contains("akun_gcm_v1"));
    }

    @Test public void formsProtectSensitiveFields() {
        tap("＋ Tambah akun");
        int secure = WindowManager.LayoutParams.FLAG_SECURE;
        assertEquals(secure, app.getWindow().getAttributes().flags & secure);
        EditText paste = (EditText) get("user:pass@host:8080");
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO, paste.getImportantForAutofill());
        assertFalse(paste.isSaveEnabled());
        assertNotEquals(0, paste.getImeOptions() & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        tap("Batal");
        assertEquals(0, app.getWindow().getAttributes().flags & secure);
        tap("Impor proxy");
        assertEquals(secure, app.getWindow().getAttributes().flags & secure);
    }

    @Test public void uploadOnlyAcceptsProviderContent() {
        assertTrue(app.safeSelectedFile(android.net.Uri.parse("content://documents.example/image/17")));
        assertFalse(app.safeSelectedFile(android.net.Uri.parse("file:///tmp/test")));
        assertFalse(app.safeSelectedFile(android.net.Uri.parse("content://" + app.getPackageName()
                + ".fileprovider/update/example.apk")));
        assertFalse(app.safeSelectedFile(android.net.Uri.parse("https://example.com")));
        assertFalse(app.safeSelectedFile(null));
    }

    @Test public void diagnosticsAskBeforeContactingService() {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Pribadi");
        tap("Simpan");
        tap("Cek IP");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("IP saja", dialog.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
        assertEquals("IP dan negara", dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getText().toString());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals("", store.load().get(0).lastIp);
        choose("Pribadi", 5);
        assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());
        ShadowAlertDialog.getLatestAlertDialog().dismiss();
    }

    @Test public void absentProbeCannotClaimWebRtcProtection() {
        app.showLeakResult(fixture(), null, "tidak tersedia", null, false);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        String report = ((TextView) dialog.findViewById(android.R.id.message)).getText().toString();
        assertTrue(report.contains("WebRTC belum diuji"));
        assertFalse(report.contains("WebRTC: diblokir"));
        assertFalse(report.contains("SYNTHETIC_PASSWORD"));
        assertFalse(report.contains("token-test.example"));
        dialog.dismiss();
    }

    @Test public void filePickerResultIsBoundToOriginalPage() {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Studio");
        tap("Simpan");
        tap("Buka Muse");
        get("Menu halaman");
        android.webkit.WebView web = org.robolectric.util.ReflectionHelpers.getField(app, "webView");
        // Simulasikan callback penghapusan cookie yang tidak tersedia di WebView tiruan.
        org.robolectric.util.ReflectionHelpers.setField(app, "routeReady", true);
        web.loadUrl("https://muse.ai/library/files");
        android.webkit.WebChromeClient.FileChooserParams params =
                new android.webkit.WebChromeClient.FileChooserParams() {
            public int getMode() { return MODE_OPEN; }
            public String[] getAcceptTypes() { return new String[]{"image/png"}; }
            public boolean isCaptureEnabled() { return false; }
            public CharSequence getTitle() { return null; }
            public String getFilenameHint() { return null; }
            public android.content.Intent createIntent() { return new android.content.Intent(); }
        };
        android.net.Uri file = android.net.Uri.parse("content://documents.example/image/17");
        for (boolean reload : new boolean[]{false, true}) {
            java.util.List<android.net.Uri[]> results = new java.util.ArrayList<>();
            assertTrue(shadowOf(web).getWebChromeClient().onShowFileChooser(web, results::add, params));
            int code = shadowOf(app).getNextStartedActivityForResult().requestCode;
            if (reload) shadowOf(web).getWebViewClient().onPageStarted(web, web.getUrl(), null);
            android.content.Intent result = new android.content.Intent().setData(file);
            app.onActivityResult(code, android.app.Activity.RESULT_OK, result);
            assertEquals(1, results.size());
            if (reload) assertNull(results.get(0));
            else assertArrayEquals(new android.net.Uri[]{file}, results.get(0));
        }
        tap("Kembali ke daftar akun");
    }

    private void createAccount(String name) {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText(name);
        tap("Simpan");
    }

    @Test public void favoritesAndSearch() {
        createAccount("Dapur");
        createAccount("Studio");
        choose("Studio",6);
        assertTrue(store.load().get(1).favorite);
        tap("Filter favorit");
        get("Studio");
        assertNull(find(root(),"Dapur"));
        tap("Filter favorit");
        get("Cari akun").setText("dAP");
        get("Dapur");
        assertNull(find(root(),"Studio"));
        get("Cari akun").setText("");
        get("Studio");
    }

    @Test public void largeListOnlyRendersVisibleCards() {
        tap("Impor proxy");
        StringBuilder proxies = new StringBuilder();
        for (int i=0; i<300; i++) proxies.append("p").append(i).append(".example:8080\n");
        get("user:pass@host:8080\nuser:pass@host:1080\nhttps://token.host:7149").setText(proxies);
        tap("Pratinjau");
        tap("Buat 300 Akun");
        get("Akun 1");
        android.widget.ListView list = org.robolectric.util.ReflectionHelpers.getField(app,"accountList");
        assertEquals(300,list.getCount());
        assertTrue(list.getChildCount() > 0 && list.getChildCount() < 10);
        System.out.println("API " + Build.VERSION.SDK_INT + " · kartu ditampilkan "
                + list.getChildCount() + "/" + list.getCount());
        get("Cari akun").setText("Akun 300");
        get("Akun 300");
        assertEquals(1,list.getCount());
        tap("Buka Muse");
        Account active = org.robolectric.util.ReflectionHelpers.getField(app,"activeAccount");
        assertEquals("Akun 300", active.name);
        tap("Kembali ke daftar akun");
    }

    @Config(qualifiers = "w360dp-h780dp-night-xhdpi")
    @Test public void nightList() throws Exception {
        createAccount("Studio");
        createAccount("Proyek pribadi");
        choose("Studio",6);
        assertTrue((Boolean) org.robolectric.util.ReflectionHelpers.getField(app,"dark"));
        get("Filter favorit");
        screenshot("night");
    }

    @Test public void switchClosesOldPage() {
        createAccount("Satu");
        createAccount("Dua");
        tap("Buka Muse");
        Object before = org.robolectric.util.ReflectionHelpers.getField(app,"webView");
        tap("Pindah akun");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("Dua",dialog.getListView().getAdapter().getItem(0));
        shadowOf(dialog).clickOnItem(0);
        get("Pindah akun");
        Account active = org.robolectric.util.ReflectionHelpers.getField(app,"activeAccount");
        assertEquals("Dua",active.name);
        assertNotSame(before,org.robolectric.util.ReflectionHelpers.getField(app,"webView"));
        tap("Kembali ke daftar akun");
    }

    @Test public void inviteRejectsUnrelatedHost() {
        createAccount("Studio");
        choose("Studio",7);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        EditText input = (EditText) find(dialog.getWindow().getDecorView(),"Tautan undangan Muse");
        assertNotNull(input);
        assertFalse(input.isSaveEnabled());
        assertNotEquals(0,dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        input.setText("https://other.example/entry#sample");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertNotNull(input.getError());
        assertTrue(dialog.isShowing());
        assertNull(org.robolectric.util.ReflectionHelpers.getField(app,"webView"));
        dialog.dismiss();
    }

    @Test public void downloadsOnlyInCurrentSession() {
        createAccount("Studio");
        tap("↓  Unduhan");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(find(dialog.getWindow().getDecorView(),"Belum ada unduhan di sesi ini."));
        dialog.dismiss();
    }

    @Test public void backupRoundTripAndWrongPassword() throws Exception {
        Account a = fixture();
        a.favorite = true;
        char[] password = "sample-only-123!".toCharArray();
        byte[] raw = AccountBackup.seal(java.util.Collections.singletonList(a), password);
        assertFalse(new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1).contains(a.password));
        java.util.List<Account> read = AccountBackup.read(new java.io.ByteArrayInputStream(raw),password);
        Account b = read.get(0);
        assertEquals(a.password,b.password);
        assertTrue(b.favorite);
        assertEquals("",b.lastIp);
        assertNotEquals(a.id,b.id);
        assertTrue(AccountBackup.additions(java.util.Collections.singletonList(a),read).isEmpty());
        assertEquals(1,AccountBackup.additions(java.util.Collections.emptyList(),read).size());
        assertThrows(java.security.GeneralSecurityException.class, () -> AccountBackup.read(
                new java.io.ByteArrayInputStream(raw),"wrong-sample-123".toCharArray()));
        raw[raw.length-1] ^= 1;
        assertThrows(java.security.GeneralSecurityException.class, () -> AccountBackup.read(
                new java.io.ByteArrayInputStream(raw),password));
        assertThrows(java.io.IOException.class, () -> AccountBackup.seal(read, "short".toCharArray()));
        assertThrows(java.io.IOException.class, () -> AccountBackup.read(
                new java.io.ByteArrayInputStream(new byte[0]),password));
    }

    @Test public void screenLockDefersAccountAccess() {
        android.content.SharedPreferences prefs = app.getSharedPreferences("privacy",0);
        prefs.edit().putBoolean("lock",true).commit();
        try {
            PrivacyGate gate = new PrivacyGate(app);
            assertTrue(gate.locked());
            boolean[] opened = {false};
            gate.whenOpen(() -> opened[0]=true);
            gate.result(android.app.Activity.RESULT_OK);
            assertFalse(opened[0]);
            assertTrue(gate.locked());
            assertNotEquals(0,app.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            gate.destroy();
        } finally { prefs.edit().clear().commit(); }
    }

    @Test public void choosesDocumentWithoutGrantingStoragePermission() {
        tap("Pulihkan cadangan");
        android.content.Intent intent = shadowOf(app).getNextStartedActivityForResult().intent;
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,intent.getAction());
        assertTrue(intent.hasCategory(android.content.Intent.CATEGORY_OPENABLE));
    }

    @Test public void downloadPanelCanCancelAndClear() {
        MainActivity.MediaStoreSink sink = app.new MediaStoreSink();
        sink.task.name = "sample.txt";
        app.history.add(sink);
        app.downloads();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        View panel = dialog.getWindow().getDecorView();
        assertNotNull(find(panel,"sample.txt"));
        find(panel,"Batalkan").performClick();
        assertTrue(sink.task.cancelled);
        sink.task.finish(false);
        assertEquals("Dibatalkan", sink.task.state);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(app.history.isEmpty());
    }

    @Test public void lockedLaunchKeepsAccountStoreClosed() {
        android.content.SharedPreferences prefs = app.getSharedPreferences("privacy",0);
        prefs.edit().putBoolean("lock",true).commit();
        try {
            org.robolectric.android.controller.ActivityController<TestActivity> second =
                    Robolectric.buildActivity(TestActivity.class).setup();
            assertNull(org.robolectric.util.ReflectionHelpers.getField(second.get(),"store"));
            PrivacyGate gate = org.robolectric.util.ReflectionHelpers.getField(second.get(),"gate");
            assertTrue(gate.locked());
            second.pause().stop().destroy();
        } finally {
            prefs.edit().clear().commit();
        }
    }

    @Test public void startupUsesBackgroundExecutor() throws Exception {
        org.robolectric.android.controller.ActivityController<MainActivity> controller =
                Robolectric.buildActivity(MainActivity.class).setup();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        boolean[] offUi = {false};
        controller.get().executeStore(() -> {
            offUi[0] = Looper.myLooper() != Looper.getMainLooper();
            latch.countDown();
        });
        assertTrue(latch.await(15,java.util.concurrent.TimeUnit.SECONDS));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(offUi[0]);
        assertNotNull(find(controller.get().findViewById(android.R.id.content),"＋ Tambah akun"));
        controller.pause().stop().destroy();
    }

    @Test public void hubOrganizesAndFiltersAccounts() throws Exception {
        createAccount("Pagi");
        createAccount("Sore");
        choose("Pagi",8);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        View view = dialog.getWindow().getDecorView();
        ((EditText) ((ViewGroup)find(view,"Grup").getParent()).getChildAt(1)).setText("Redaksi");
        ((EditText) ((ViewGroup)find(view,"Peran agen").getParent()).getChildAt(3)).setText("Editor");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        tap("Agent Hub");
        dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("Redaksi  ·  1",dialog.getListView().getAdapter().getItem(1));
        shadowOf(dialog).clickOnItem(1);
        get("Pagi");
        assertNull(find(root(),"Sore"));
        get("Redaksi · Editor");
        screenshot("hub");
        tap("Redaksi  ×");
        get("Sore");
        assertEquals("Editor",store.load().get(0).role);
    }

    @Test public void labelAndRoutePreviewDoNotSave() {
        tap("＋ Tambah akun");
        get("Misalnya, Studio").setText("Studio");
        get("user:pass@host:8080").setText("https://proxy.example:443");
        tap("Isi dari Tempelan");
        get("Misalnya, Jakarta").setText("Kantor");
        tap("Uji proxy");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("ipify",dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getText().toString());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertTrue(store.load().isEmpty());
        tap("Simpan");
        assertEquals("Kantor",store.load().get(0).proxyLabel);
    }

    @Test public void broadcastRequiresReviewAndStops() throws Exception {
        createAccount("Pagi");
        createAccount("Sore");
        tap("Broadcast");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        dialog = ShadowAlertDialog.getLatestAlertDialog();
        View content = dialog.getWindow().getDecorView();
        find(content,"Tulis prompt untuk agen").setText("Contoh draf");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertNull(org.robolectric.util.ReflectionHelpers.getField(app,"webView"));
        AlertDialog confirm = ShadowAlertDialog.getLatestAlertDialog();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        get("Isi draf");
        screenshot("queue");
        tap("Lanjut");
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        get("Isi draf");
        HubTools.Queue q = org.robolectric.util.ReflectionHelpers.getField(app,"broadcast");
        assertEquals("Sore",q.current().name);
        assertEquals(1,q.skipped);
        tap("Stop");
        assertTrue(q.stopped);
        assertNull(org.robolectric.util.ReflectionHelpers.getField(app,"broadcast"));
        assertFalse(org.robolectric.util.ReflectionHelpers.getField(app,"broadcastLog").toString()
                .contains("Contoh draf"));
        tap("Kembali ke daftar akun");
    }

    @Test public void encryptedPromptsAreIndependent() throws Exception {
        createAccount("Contoh");
        store.load();
        store.savePrompts(java.util.Arrays.asList("SAMPLE_PRIVATE_DRAFT","Contoh prompt"));
        assertFalse(prefs().getAll().toString().contains("SAMPLE_PRIVATE_DRAFT"));
        assertEquals(2,store.prompts().size());
        assertEquals("Contoh",store.load().get(0).name);
        prefs().edit().putString("prompt_gcm_v1",prefs().getString("akun_gcm_v1","")).commit();
        assertThrows(Exception.class,store::prompts);
        assertEquals(1,store.load().size());
    }

    @Test public void updateChecksPackageVersionAndSigner() throws Exception {
        String metadata = "{\"package\":\"id.lizaa.musemanager.preview\",\"versionCode\":19,"
                + "\"versionName\":\"3.15-preview\",\"size\":412344,\"sha256\":\""
                + "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\"}";
        PreviewUpdates.Entry entry = new PreviewUpdates.Entry(metadata);
        assertEquals("Muse-Uji-19.apk",entry.path());
        assertTrue(PreviewUpdates.eligible(app.getPackageName(),18,19,entry.version,entry));
        assertFalse(PreviewUpdates.eligible(app.getPackageName(),18,18,entry.version,null));
        assertFalse(PreviewUpdates.eligible(app.getPackageName(),18,17,entry.version,null));
        assertFalse(PreviewUpdates.eligible("id.lizaa.musemanager",18,19,entry.version,entry));
        assertFalse(PreviewUpdates.eligible(app.getPackageName(),18,20,entry.version,entry));
        assertFalse(PreviewUpdates.eligible(app.getPackageName(),18,19,"3.15",entry));
        assertThrows(Exception.class,() -> new PreviewUpdates.Entry(metadata.replace("412344","987654321")));
        assertThrows(Exception.class,() -> new PreviewUpdates.Entry(metadata.replace("preview","main")));
        android.content.pm.Signature[] own = {new android.content.pm.Signature(new byte[]{1,2,3})};
        android.content.pm.Signature[] unrelated = {new android.content.pm.Signature(new byte[]{1,2,4})};
        assertTrue(PreviewUpdates.matches(own,own));
        assertFalse(PreviewUpdates.matches(own,unrelated));
        assertFalse(PreviewUpdates.matches(own,null));
        assertThrows(java.io.IOException.class,() -> PreviewUpdates.copy(
                new java.io.ByteArrayInputStream(new byte[257]),new java.io.ByteArrayOutputStream(),256));
    }

    @Test public void localApkPickerIsExplicit() {
        tap("Info");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("Pilih APK",dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getText().toString());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        android.content.Intent intent = shadowOf(app).getNextStartedActivityForResult().intent;
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,intent.getAction());
        assertEquals("application/vnd.android.package-archive",intent.getType());
    }

    @Test public void updateFileInCacheUsesPrivateProvider() throws Exception {
        java.io.File dir = new java.io.File(app.getCacheDir(),"update");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        java.io.File file = java.io.File.createTempFile("preview-",".apk",dir);
        try {
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(new byte[]{97,98,99}); }
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                    PreviewUpdates.digest(file));
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(app,
                    app.getPackageName()+".fileprovider",file);
            assertEquals("content",uri.getScheme());
            assertEquals("/update/"+file.getName(),uri.getPath());
            assertFalse(app.safeSelectedFile(uri));
            PreviewUpdates.Entry wrong = new PreviewUpdates.Entry("{\"package\":\"id.lizaa.musemanager.preview\","
                    + "\"versionCode\":19,\"versionName\":\"3.15-preview\",\"size\":3,\"sha256\":\""
                    + "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\"}");
            assertThrows(java.io.IOException.class,() -> PreviewUpdates.verify(app,file,wrong));
        } finally { file.delete(); }
    }

    @Test public void mediaOnlyGrantsRecognizedRequests() {
        assertEquals(0,CaptureGate.permissions(new String[]{"unknown"}).length);
        assertEquals(0,CaptureGate.permissions(new String[]{
                android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE,"unknown"}).length);
        assertArrayEquals(new String[]{android.Manifest.permission.CAMERA,android.Manifest.permission.RECORD_AUDIO},
            CaptureGate.permissions(new String[]{android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                    android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE}));
        assertFalse(app.permitsCapture(null,0,"https://muse.ai/"));
    }

    @Test public void warmPagesEvictAndRelease() {
        WarmPages pages = new WarmPages();
        android.webkit.WebView[] views = new android.webkit.WebView[3];
        for (int i = 0; i < 3; i++) {
            views[i]=new android.webkit.WebView(app);
            views[i].loadUrl("https://muse.ai/chat");
            pages.keep("profile"+i, views[i]);
        }
        assertEquals(2,pages.size());
        assertNull(pages.take("profile0"));
        assertSame(views[1],pages.take("profile1"));
        assertEquals(1,pages.size());
        pages.clear();
        assertEquals(0,pages.size());
        views[1].destroy();
    }

    private void action(String menuName,int id) {
        tap(menuName);
        PopupMenu menu = ShadowPopupMenu.getLatestPopupMenu();
        android.view.MenuItem item=menu.getMenu().findItem(id);
        assertNotNull(item);
        assertTrue(shadowOf(menu).getOnMenuItemClickListener().onMenuItemClick(item));
        menu.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private MuseWebView openPage() {
        createAccount("Studio");
        tap("Buka Muse");
        get("Menu halaman");
        MuseWebView view = org.robolectric.util.ReflectionHelpers.getField(app,"webView");
        org.robolectric.util.ReflectionHelpers.setField(app,"routeReady",true);
        view.loadUrl("https://muse.ai/chat");
        return view;
    }

    @Test public void oneUploadActionUsesDirectPicker() {
        openPage();
        tap("Menu halaman");
        PopupMenu popup = ShadowPopupMenu.getLatestPopupMenu();
        android.view.Menu menu = popup.getMenu();
        int matches = 0;
        for (int n=0;n<menu.size();n++) {
            String label = menu.getItem(n).getTitle().toString();
            assertFalse(label.contains("cara lama"));
            if (label.contains("Upload")) matches++;
        }
        assertEquals(1,matches);
        assertTrue(shadowOf(popup).getOnMenuItemClickListener().onMenuItemClick(menu.findItem(4)));
        popup.dismiss();
        android.content.Intent intent = shadowOf(app).getNextStartedActivityForResult().intent;
        assertEquals(android.content.Intent.ACTION_CHOOSER,intent.getAction());
        tap("Kembali ke daftar akun");
    }

    @Test public void wideLayoutRevertsWithoutChangingProfile() {
        MuseWebView view = openPage();
        String mobile = view.getSettings().getUserAgentString();
        String profile = store.load().get(0).profileName();
        assertFalse(view.getSettings().getUseWideViewPort());
        action("Menu halaman",1);
        assertTrue(view.getSettings().getUseWideViewPort());
        assertTrue(view.getSettings().getLoadWithOverviewMode());
        assertTrue(view.getSettings().getUserAgentString().contains("X11"));
        assertTrue(store.load().get(0).desktopMode);
        assertTrue(MuseWebView.viewport(true).contains("width=1280"));
        assertFalse(MuseWebView.viewport(true).contains("width=device-width"));
        action("Menu halaman",1);
        assertFalse(view.getSettings().getUseWideViewPort());
        assertFalse(view.getSettings().getLoadWithOverviewMode());
        assertEquals(mobile,view.getSettings().getUserAgentString());
        assertFalse(store.load().get(0).desktopMode);
        assertEquals(profile,store.load().get(0).profileName());
        assertTrue(MuseWebView.viewport(false).contains("width=device-width"));
        tap("Kembali ke daftar akun");
    }

    @Test public void keyboardLockAndMouseAreIndependent() {
        MuseWebView view = openPage();
        for (boolean lock : new boolean[]{true,false,true,false}) {
            action("Menu halaman",7);
            assertEquals(lock,view.keyboardLocked());
            if (lock) {
                assertNull(view.onCreateInputConnection(new android.view.inputmethod.EditorInfo()));
                assertFalse(view.onCheckIsTextEditor());
            }
            for (boolean mouse : new boolean[]{true,false}) {
                action("Menu halaman",6);
                assertEquals(mouse,(boolean)org.robolectric.util.ReflectionHelpers.getField(app,"mouseMode"));
                assertEquals(lock,view.keyboardLocked());
                assertEquals(lock,store.load().get(0).keyboardLocked);
            }
        }
        tap("Kembali ke daftar akun");
    }

    private static void finger(MouseOverlay overlay, int action,float x,float y) {
        android.view.MotionEvent event=android.view.MotionEvent.obtain(100,120,action,x,y,0);
        try { assertTrue(overlay.onTouchEvent(event)); } finally { event.recycle(); }
    }

    @Test public void stripSendsWheelToCursorWithoutClick() {
        MuseWebView page = openPage();
        action("Menu halaman",6);
        MouseOverlay mouse=org.robolectric.util.ReflectionHelpers.getField(app,"mouseOverlay");
        float edge = mouse.getWidth()-3;
        assertTrue("overlay width "+edge,edge>100);
        assertTrue("overlay height "+mouse.getHeight(),mouse.getHeight()>500);
        // Robolectric's WebView provider skips setFrame. Supply the same bounds
        // as its MATCH_PARENT sibling, then verify before dispatching a gesture.
        if (page.getWidth()==0 || page.getHeight()==0) {
            page.setLeft(0);
            page.setTop(0);
            page.setRight(mouse.getWidth());
            page.setBottom(mouse.getHeight());
        }
        assertEquals(mouse.getWidth(),page.getWidth());
        assertEquals(mouse.getHeight(),page.getHeight());
        for (String flag : new String[]{"routeReady","mouseMode","foreground"})
            assertTrue(flag,(boolean)org.robolectric.util.ReflectionHelpers.getField(app,flag));
        final java.util.List<Float> events = new java.util.ArrayList<>();
        page.setOnGenericMotionListener((v,e) -> {
            assertEquals(android.view.MotionEvent.ACTION_SCROLL,e.getActionMasked());
            assertEquals(android.view.InputDevice.SOURCE_MOUSE,e.getSource());
            assertTrue(e.getX()>0 && e.getX()<edge-20);
            assertTrue(e.getY()>0 && e.getY()<page.getHeight());
            events.add(e.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL));
            return true;
        });
        page.setOnTouchListener((v,e) -> { throw new AssertionError("Klik dari strip"); });
        mouse.setScrollHint(false,0);
        finger(mouse,0,edge,420);
        assertTrue("touch starts inside strip",(boolean)org.robolectric.util.ReflectionHelpers.getField(mouse,"scrolling"));
        finger(mouse,2,edge,360);
        finger(mouse,2,edge,390);
        finger(mouse,1,edge,390);
        String js = shadowOf((android.webkit.WebView)page).getLastEvaluatedJavascript();
        assertEquals("native wheel listener, fallback called " + (js!=null && js.contains("wheel"))
                + " page enabled " + page.isEnabled(),2,events.size());
        assertTrue(events.get(0)<0 && events.get(1)>0);
        tap("Kembali ke daftar akun");
    }

    @Test public void displayPreferencesCancelAndSave() {
        action("Menu aplikasi",11);
        AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();
        View panel=dialog.getWindow().getDecorView();
        assertTrue(((CompoundButton)find(panel,"Ikuti sistem")).isChecked());
        find(panel,"Gelap").performClick();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        SharedPreferences opts=app.getSharedPreferences("options",0);
        assertEquals(0,opts.getInt("theme",0));
        action("Menu aplikasi",11);
        dialog=ShadowAlertDialog.getLatestAlertDialog();
        panel=dialog.getWindow().getDecorView();
        find(panel,"Hitam AMOLED").performClick();
        find(panel,"Ungu").performClick();
        find(panel,"Penanda saat scroll di tepi kanan").performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(3,opts.getInt("theme",0));
        assertEquals(2,opts.getInt("accent",0));
        assertFalse(opts.getBoolean("scrollHint",true));
    }

    @Test public void explicitThemeOverridesSystem() throws Exception {
        for (int mode : new int[]{3,1,2}) {
            app.getSharedPreferences("options",0).edit().putInt("theme",mode).putInt("accent",2).commit();
            org.robolectric.android.controller.ActivityController<TestActivity> controller =
                    Robolectric.buildActivity(TestActivity.class).setup();
            TestActivity copy = controller.get();
            assertEquals(mode!=1,(boolean)org.robolectric.util.ReflectionHelpers.getField(copy,"dark"));
            if (mode==3) assertEquals(0xFF000000,(int)org.robolectric.util.ReflectionHelpers.getField(copy,"BG"));
            assertEquals(mode==1 ? 0xFF7136BE : 0xFFCBADFF,(int)org.robolectric.util.ReflectionHelpers.getField(copy,"ACCENT"));
            controller.pause().stop().destroy();
        }
    }

    @Test public void amoledAccountList() throws Exception {
        app.getSharedPreferences("options",0).edit().putInt("theme",3).putInt("accent",1).commit();
        MainActivity first=app;
        org.robolectric.android.controller.ActivityController<TestActivity> c =
                Robolectric.buildActivity(TestActivity.class).setup();
        try {
            app=c.get();
            createAccount("Studio");
            createAccount("Riset");
            get("Agent Hub");
            screenshot("amoled");
        } finally { app=first; c.pause().stop().destroy(); }
    }
}
