package id.lizaa.musemanager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Format MMB1. Parameter tetap per versi dan autentikasi sebelum membaca JSON. */
final class AccountBackup {
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final int MAGIC = 0x4d4d4231;
    private static final int HEADER = 4 + 16 + 12;

    private static Cipher cipher(int mode, char[] pass, byte[] header) throws Exception {
        byte[] salt = Arrays.copyOfRange(header, 4, 20);
        PBEKeySpec spec = new PBEKeySpec(pass, salt, 600000, 256);
        byte[] key = null;
        try {
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, header, 20, 12));
            cipher.updateAAD(header);
            return cipher;
        } finally {
            spec.clearPassword();
            if (key != null) Arrays.fill(key, (byte) 0);
        }
    }

    static byte[] seal(List<Account> accounts, char[] pass) throws Exception {
        if (pass.length < 12 || accounts.isEmpty() || accounts.size() > 5000) throw new IOException();
        JSONArray rows = new JSONArray();
        for (Account a : accounts) {
            JSONObject row = a.toJson();
            for (String key : new String[]{"id","lastIp","lastIpAt","lastCountry","lastCountryCode"})
                row.remove(key);
            rows.put(row);
        }
        byte[] body = rows.toString().getBytes(StandardCharsets.UTF_8);
        try {
            if (body.length > LIMIT - HEADER - 16) throw new IOException();
            byte[] header = new byte[HEADER];
            new SecureRandom().nextBytes(header);
            ByteBuffer.wrap(header).putInt(MAGIC);
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, pass, header).doFinal(body);
            return ByteBuffer.allocate(HEADER + encrypted.length).put(header).put(encrypted).array();
        } finally { Arrays.fill(body, (byte) 0); }
    }

    static List<Account> read(InputStream input, char[] pass) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = input.read(buf)) != -1) {
            if (data.size() + n > LIMIT) throw new IOException();
            data.write(buf, 0, n);
        }
        byte[] raw = data.toByteArray();
        if (raw.length < HEADER + 16 || ByteBuffer.wrap(raw).getInt() != MAGIC) throw new IOException();
        byte[] body = cipher(Cipher.DECRYPT_MODE, pass, Arrays.copyOf(raw, HEADER))
                .doFinal(raw, HEADER, raw.length - HEADER);
        try {
            JSONArray rows = new JSONArray(new String(body, StandardCharsets.UTF_8));
            if (rows.length() == 0 || rows.length() > 5000) throw new IOException();
            List<Account> result = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                Account a = Account.fromJson(row);
                String type = row.getString("proxyType");
                if (a.name.trim().isEmpty() || !Arrays.asList("none","http","https","socks5").contains(type)
                        || (!"none".equals(type) && !a.hasProxy())) throw new IOException();
                a.id = UUID.randomUUID().toString();
                a.clearLastIp();
                result.add(a);
            }
            return result;
        } finally { Arrays.fill(body, (byte) 0); }
    }

    static List<Account> additions(List<Account> existing, List<Account> candidates) {
        HashSet<String> seen = new HashSet<>();
        for (Account a : existing) seen.add(identity(a));
        List<Account> result = new ArrayList<>();
        for (Account a : candidates) if (seen.add(identity(a))) result.add(a);
        return result;
    }

    private static String identity(Account a) {
        return new JSONArray(Arrays.asList(a.name, a.proxyType, a.host, a.port, a.username)).toString();
    }
}
