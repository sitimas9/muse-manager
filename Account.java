package id.lizaa.musemanager;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/** Satu akun Muse + konfigurasi proxy-nya. Semua data diisi sendiri oleh pengguna. */
public class Account {
    public String id;
    public String name;
    /** "none" | "http" | "https" | "socks5" */
    public String proxyType;
    public String host;
    public int port;
    public String username;
    public String password;

    public Account() {
        this.id = UUID.randomUUID().toString();
        this.name = "";
        this.proxyType = "none";
        this.host = "";
        this.port = 0;
        this.username = "";
        this.password = "";
    }

    public boolean hasProxy() {
        return !"none".equals(proxyType) && host != null && !host.trim().isEmpty() && port > 0;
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
        return proxyType.toUpperCase() + " " + host + ":" + port + (hasAuth() ? " (pakai username/password)" : "");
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
        return a;
    }
}
