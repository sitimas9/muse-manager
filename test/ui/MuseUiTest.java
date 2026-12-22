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
        assertEquals("Cek rilis", dialog.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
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
}
