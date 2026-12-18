package id.lizaa.musemanager;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/**
 * Penyimpanan akun di SharedPreferences lokal.
 * CATATAN: data (termasuk password proxy) tersimpan plaintext di sandbox aplikasi.
 * Aman dari aplikasi lain di HP tanpa root, tapi tidak terenkripsi.
 */
public class AccountStore {
    private static final String PREFS = "akun";
    private static final String KEY = "daftar_akun_json";

    private final SharedPreferences prefs;

    public AccountStore(Context ctx) {
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Account> load() {
        List<Account> out = new ArrayList<>();
        String raw = prefs.getString(KEY, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                out.add(Account.fromJson(arr.getJSONObject(i)));
            }
        } catch (JSONException e) {
            // Data rusak: mulai dari kosong daripada crash.
        }
        return out;
    }

    public void save(List<Account> accounts) {
        JSONArray arr = new JSONArray();
        try {
            for (Account a : accounts) arr.put(a.toJson());
        } catch (JSONException ignored) {
        }
        prefs.edit().putString(KEY, arr.toString()).apply();
    }
}
