package id.lizaa.musemanager;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONArray;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Seluruh daftar akun dienkripsi. Tidak ada jalur simpan plaintext. */
public final class AccountStore {
    private static final String LEGACY = "daftar_akun_json";
    private static final String CIPHERTEXT = "akun_gcm_v1";
    private static final String ALIAS = "muse.account-store.v1";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    interface Keys {
        SecretKey get(boolean create) throws Exception;
    }

    private final SharedPreferences prefs;
    private final Keys keys;
    private boolean readable;

    public AccountStore(Context ctx) {
        this(ctx, AccountStore::deviceKey);
    }

    AccountStore(Context ctx, Keys keys) {
        this.prefs = ctx.getSharedPreferences("akun", Context.MODE_PRIVATE);
        this.keys = keys;
    }

    private static synchronized SecretKey deviceKey(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey key = (SecretKey) ks.getKey(ALIAS, null);
        if (key != null) return key;
        if (!create) throw new GeneralSecurityException("Kunci akun tidak tersedia");
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    private static final String PROMPTS = "prompt_gcm_v1";

    private String decrypt(String encoded, boolean prompts) throws Exception {
        byte[] record = Base64.getDecoder().decode(encoded);
        if (record.length < IV_BYTES + TAG_BITS / 8) throw new GeneralSecurityException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, keys.get(false),
                new GCMParameterSpec(TAG_BITS, record, 0, IV_BYTES));
        if (prompts) cipher.updateAAD(PROMPTS.getBytes(StandardCharsets.UTF_8));
        byte[] json = cipher.doFinal(record, IV_BYTES, record.length - IV_BYTES);
        return new String(json, StandardCharsets.UTF_8);
    }

    private String encrypt(String json, boolean prompts) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, keys.get(!prefs.contains(CIPHERTEXT) && !prefs.contains(PROMPTS)));
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != IV_BYTES) throw new GeneralSecurityException();
        if (prompts) cipher.updateAAD(PROMPTS.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
        byte[] record = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
        return Base64.getEncoder().encodeToString(record);
    }

    List<String> prompts() throws Exception {
        if (!readable) throw new java.io.IOException();
        List<String> result = new ArrayList<>();
        if (!prefs.contains(PROMPTS)) return result;
        JSONArray arr = new JSONArray(decrypt(prefs.getString(PROMPTS,""),true));
        for (int i=0; i<arr.length(); i++) result.add(arr.getString(i));
        return result;
    }

    void savePrompts(List<String> prompts) throws Exception {
        if (!readable || !prefs.edit().putString(PROMPTS,
                encrypt(new JSONArray(prompts).toString(),true)).commit()) throw new java.io.IOException();
    }

    private void write(String json) throws Exception {
        // Migrasi dan penghapusan data lama berada di satu transaksi preferensi.
        boolean saved = prefs.edit().putString(CIPHERTEXT, encrypt(json,false))
                .remove(LEGACY).commit();
        if (!saved) throw new java.io.IOException("Gagal menyimpan akun");
    }

    public List<Account> load() {
        readable = false;
        try {
            boolean encrypted = prefs.contains(CIPHERTEXT);
            String json = encrypted ? decrypt(prefs.getString(CIPHERTEXT, ""),false)
                    : prefs.getString(LEGACY, "[]");
            JSONArray arr = new JSONArray(json);
            List<Account> accounts = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                accounts.add(Account.fromJson(arr.getJSONObject(i)));
            }
            if (prefs.contains(LEGACY)) {
                if (encrypted) {
                    if (!prefs.edit().remove(LEGACY).commit()) throw new java.io.IOException();
                } else {
                    write(json);
                }
            }
            readable = true;
            return accounts;
        } catch (Exception e) {
            // Jangan kembalikan daftar kosong bila data rusak atau kunci hilang.
            throw new IllegalStateException("Penyimpanan akun tidak dapat dibuka");
        }
    }

    public boolean save(List<Account> accounts) {
        if (!readable) return false;
        try {
            JSONArray arr = new JSONArray();
            for (Account a : accounts) arr.put(a.toJson());
            write(arr.toString());
            return true;
        } catch (Exception e) {
            readable = false;
            return false;
        }
    }
}
