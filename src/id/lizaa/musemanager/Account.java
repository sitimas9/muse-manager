package id.lizaa.musemanager;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/** Satu akun Muse + konfigurasi proxy-nya. Semua data diisi sendiri oleh pengguna. */
public class Account implements Cloneable {
    public String id;
    public String name;
    /** "none" | "http" | "https" | "socks5" */
    public String proxyType;
    public String host;
    public int port;
    public String username;
    public String password;
    /** Hasil Cek IP terakhir (v3.2): ditampilkan di kartu akun. */
    public String lastIp;
    public String lastCountry;
    public String lastCountryCode;
    public long lastIpAt;
    /** Mode desktop (v3.3): UA Chrome desktop, buat edit File sistem dll. */
    public boolean desktopMode;
    public boolean favorite;
    public String group = "", role = "", proxyLabel = "";
    /** Download selalu lewat proxy (v3.4): lewati dialog pilihan rute. */
    public boolean downloadAlwaysProxy;
    /** Kunci keyboard (v3.7): IME tidak pernah muncul di WebView akun ini. */
    public boolean keyboardLocked;
    /** Samakan zona waktu & bahasa halaman dengan negara proxy (v3.11). */
    public boolean syncTzLang;
    /** Override manual zona waktu (kosong = ikut negara proxy). */
    public String manualTimezone;
    /** Override manual bahasa halaman (kosong = ikut negara proxy). */
    public String manualLocale;

    public Account() {
        this.id = UUID.randomUUID().toString();
        this.name = "";
        this.proxyType = "none";
        this.host = "";
        this.port = 0;
        this.username = "";
        this.password = "";
        this.lastIp = "";
        this.lastCountry = "";
        this.lastCountryCode = "";
        this.lastIpAt = 0;
        this.desktopMode = false;
        this.downloadAlwaysProxy = false;
        this.keyboardLocked = false;
        this.syncTzLang = false;
        this.manualTimezone = "";
        this.manualLocale = "";
    }

    public boolean hasProxy() {
        return !"none".equals(proxyType) && host != null && !host.trim().isEmpty() && port > 0 && port <= 65535;
    }

    // Bidang akun hanya String dan primitif. Salin sebelum mengantrekan penulisan.
    Account copy() {
        try { return (Account) super.clone(); }
        catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
    }

    boolean sameRoute(Account other) {
        return proxyType.equals(other.proxyType) && host.equals(other.host) && port == other.port
                && username.equals(other.username) && password.equals(other.password);
    }

    void clearLastIp() {
        lastIp = lastCountry = lastCountryCode = "";
        lastIpAt = 0;
    }

    public boolean hasAuth() {
        return username != null && !username.isEmpty();
    }

    /** Nama profil WebView: stabil per akun, hanya karakter aman. */
    public String profileName() {
        return "akun_" + id.replaceAll("[^A-Za-z0-9]", "");
    }

    public String proxySummary() {
        if (!hasProxy()) return "Tanpa proxy (koneksi langsung)";
        return proxyType.toUpperCase(java.util.Locale.ROOT) + " • port " + port + (hasAuth() ? " (pakai username/password)" : "");
    }

    /** Ringkasan IP terakhir buat kartu akun, kosong bila belum pernah cek. */
    public String lastIpSummary() {
        if (lastIp == null || lastIp.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(lastIp);
        if (lastCountry != null && !lastCountry.isEmpty()) {
            sb.append(" • ").append(lastCountry);
            if (lastCountryCode != null && !lastCountryCode.isEmpty()) {
                sb.append(" (").append(lastCountryCode).append(")");
            }
        }
        return sb.toString();
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("proxyType", proxyType);
        o.put("host", host);
        o.put("port", port);
        o.put("username", username);
        o.put("password", password);
        o.put("lastIp", lastIp == null ? "" : lastIp);
        o.put("lastCountry", lastCountry == null ? "" : lastCountry);
        o.put("lastCountryCode", lastCountryCode == null ? "" : lastCountryCode);
        o.put("lastIpAt", lastIpAt);
        o.put("desktopMode", desktopMode);
        o.put("favorite", favorite);
        o.put("group", group);
        o.put("role", role);
        o.put("proxyLabel", proxyLabel);
        o.put("downloadAlwaysProxy", downloadAlwaysProxy);
        o.put("keyboardLocked", keyboardLocked);
        o.put("syncTzLang", syncTzLang);
        o.put("manualTimezone", manualTimezone == null ? "" : manualTimezone);
        o.put("manualLocale", manualLocale == null ? "" : manualLocale);
        return o;
    }

    public static Account fromJson(JSONObject o) {
        Account a = new Account();
        a.id = o.optString("id", a.id);
        a.name = o.optString("name", "");
        a.proxyType = o.optString("proxyType", "none");
        a.host = o.optString("host", "");
        a.port = o.optInt("port", 0);
        a.username = o.optString("username", "");
        a.password = o.optString("password", "");
        a.lastIp = o.optString("lastIp", "");
        a.lastCountry = o.optString("lastCountry", "");
        a.lastCountryCode = o.optString("lastCountryCode", "");
        a.lastIpAt = o.optLong("lastIpAt", 0);
        a.desktopMode = o.optBoolean("desktopMode", false);
        a.favorite = o.optBoolean("favorite", false);
        a.group = o.optString("group", "");
        a.role = o.optString("role", "");
        a.proxyLabel = o.optString("proxyLabel", "");
        a.downloadAlwaysProxy = o.optBoolean("downloadAlwaysProxy", false);
        a.keyboardLocked = o.optBoolean("keyboardLocked", false);
        a.syncTzLang = o.optBoolean("syncTzLang", false);
        a.manualTimezone = o.optString("manualTimezone", "");
        a.manualLocale = o.optString("manualLocale", "");
        return a;
    }
}
