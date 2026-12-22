package id.lizaa.musemanager;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Parser tempelan proxy: mengubah satu baris teks proxy menjadi
 * jenis/host/port/username/password.
 *
 * Format yang diterima:
 *   user:pass@host:port
 *   scheme://user:pass@host:port   (scheme: http, https, socks5, socks)
 *   scheme://host:port             (termasuk token di hostname, mis. URnetwork)
 *   host:port:user:pass
 *   host:port
 *   [ipv6]:port  dan  user:pass@[ipv6]:port
 *
 * Tanpa skema, jenis ditebak dari port: 1080 -> SOCKS5,
 * 8080/3128/8888 -> HTTP, port lain -> HTTP. Tebakan selalu
 * ditampilkan ke pengguna dan bisa diubah manual.
 *
 * Kelas ini murni Java (tanpa Android) supaya bisa dites di desktop.
 * Tempelan asli tidak pernah di-log di mana pun.
 */
public class ProxyParser {

    public static class Result {
        public String type;      // "http" | "https" | "socks5"
        public String host;
        public int port;
        public String username;  // "" bila tidak ada
        public String password;  // "" bila tidak ada
        /** Penjelasan Bahasa Indonesia: dari mana jenisnya ditentukan. */
        public String note;

        public boolean hasAuth() {
            return username != null && !username.isEmpty();
        }

        /** Ringkasan aman ditampilkan (tanpa password). */
        public String summary() {
            return type.toUpperCase(java.util.Locale.ROOT) + " • port " + port
                    + (hasAuth() ? " (pakai username/password)" : " (tanpa username/password)");
        }
    }

    public static Result parse(String raw) {
        if (raw == null) throw new IllegalArgumentException("Tempelan kosong.");
        String s = raw.trim();
        if (s.isEmpty()) throw new IllegalArgumentException("Tempelan kosong.");
        if (s.indexOf(' ') >= 0 || s.indexOf('\t') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Tempelan mengandung spasi/baris baru. Tempel satu proxy saja, satu baris.");
        }

        String scheme = null;
        String rest = s;
        int schemeEnd = s.indexOf("://");
        if (schemeEnd >= 0) {
            scheme = s.substring(0, schemeEnd).toLowerCase(java.util.Locale.ROOT);
            rest = s.substring(schemeEnd + 3);
            if (scheme.equals("socks")) scheme = "socks5";
            if (!scheme.equals("http") && !scheme.equals("https") && !scheme.equals("socks5")) {
                throw new IllegalArgumentException("Skema tidak didukung. Pakai http, https, atau socks5.");
            }
            if (rest.isEmpty()) throw new IllegalArgumentException("Setelah skema kosong, host proxy tidak ada.");
        }

        // Buang path/query di belakang authority (mis. https://host:port/).
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        int q = rest.indexOf('?');
        if (q >= 0) rest = rest.substring(0, q);
        if (rest.isEmpty()) throw new IllegalArgumentException("Host proxy tidak ada.");

        String username = "";
        String password = "";
        String hostPort = rest;

        int at = rest.lastIndexOf('@');
        if (at >= 0) {
            String userinfo = rest.substring(0, at);
            hostPort = rest.substring(at + 1);
            if (userinfo.isEmpty()) throw new IllegalArgumentException("Ada tanda @ tapi username kosong.");
            int colon = userinfo.indexOf(':');
            if (colon >= 0) {
                username = percentDecode(userinfo.substring(0, colon));
                password = percentDecode(userinfo.substring(colon + 1));
            } else {
                username = percentDecode(userinfo);
            }
            if (username.isEmpty()) throw new IllegalArgumentException("Username kosong.");
        }

        String host;
        int port = -1;

        if (hostPort.startsWith("[")) {
            // IPv6 literal: [alamat]:port
            int end = hostPort.indexOf(']');
            if (end < 0) throw new IllegalArgumentException("Alamat IPv6 tidak ditutup kurung siku ].");
            host = hostPort.substring(1, end);
            String tail = hostPort.substring(end + 1);
            if (tail.startsWith(":") && tail.length() > 1) {
                port = parsePort(tail.substring(1));
            } else if (!tail.isEmpty()) {
                throw new IllegalArgumentException("Format setelah alamat IPv6 tidak dikenali.");
            }
        } else {
            String[] parts = hostPort.split(":", -1);
            if (parts.length == 1) {
                host = parts[0];
            } else if (parts.length == 2) {
                host = parts[0];
                port = parsePort(parts[1]);
            } else if (parts.length == 4 && at < 0 && scheme == null && isNumeric(parts[1])) {
                // host:port:user:pass
                host = parts[0];
                port = parsePort(parts[1]);
                username = percentDecode(parts[2]);
                password = percentDecode(parts[3]);
                if (username.isEmpty()) throw new IllegalArgumentException("Username kosong pada format host:port:user:pass.");
            } else {
                throw new IllegalArgumentException("Format tidak dikenali. Contoh yang benar: "
                        + "user:pass@host:8080, https://host:7149, host:8080:user:pass, atau host:8080.");
            }
        }

        host = host.trim();
        if (host.isEmpty()) throw new IllegalArgumentException("Host proxy kosong.");
        if (host.indexOf('@') >= 0) throw new IllegalArgumentException("Host mengandung @, format tempelan mungkin terbalik.");

        Result r = new Result();
        r.host = host;
        r.username = username;
        r.password = password;

        if (port < 0) {
            if (scheme == null) {
                throw new IllegalArgumentException("Port tidak ada. Tulis host:port, mis. host:8080.");
            }
            port = scheme.equals("https") ? 443 : scheme.equals("socks5") ? 1080 : 80;
            r.note = "Port tidak ditulis, dipakai port bawaan " + port + " untuk " + scheme.toUpperCase(java.util.Locale.ROOT) + ".";
        }
        r.port = port;

        if (scheme != null) {
            r.type = scheme;
            if (r.note == null) r.note = "Jenis " + scheme.toUpperCase(java.util.Locale.ROOT) + " dari skema tempelan.";
        } else {
            r.type = inferType(port);
            r.note = "Tidak ada skema, jenis ditebak " + r.type.toUpperCase(java.util.Locale.ROOT) + " dari port " + port
                    + ". Kalau salah, ubah manual di pilihan Jenis proxy sebelum Simpan.";
        }
        return r;
    }

    static String inferType(int port) {
        if (port == 1080) return "socks5";
        return "http"; // 8080/3128/8888 dan port lain: HTTP sebagai tebakan awal
    }

    private static int parsePort(String s) {
        if (s == null || s.isEmpty() || !isNumeric(s)) {
            throw new IllegalArgumentException("Port harus berupa angka.");
        }
        int p;
        try {
            p = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Port bukan angka yang valid.");
        }
        if (p < 1 || p > 65535) throw new IllegalArgumentException("Port di luar rentang 1-65535.");
        return p;
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** Decode %XX saja; '+' dibiarkan apa adanya (password proxy sering mengandung +). */
    static String percentDecode(String s) {
        if (s.indexOf('%') < 0) return s;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) + lo);
                    i += 2;
                    continue;
                }
            }
            int codePoint = s.codePointAt(i);
            byte[] b = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
            i += Character.charCount(codePoint) - 1;
            bytes.write(b, 0, b.length);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}
