package id.lizaa.musemanager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLSocket;

/** Cek IP menggunakan satu layanan HTTPS pilihan pengguna, selalu melalui rute akun. */
public class IpChecker {
    private static final int TIMEOUT_MS = 10000; // v3.2: lebih ketat, gagal lebih cepat

    public static class Result {
        public String ip;
        /** Nama negara, null bila lookup negara gagal. */
        public String country;
        public String countryCode;
        /** Alasan lookup negara gagal (Bahasa Indonesia), null bila sukses. */
        public String countryError;
        /** Lama total cek (IP + negara) dalam milidetik (v3.2). */
        public long elapsedMs;
    }

    static Result check(Account a, boolean includeCountry) throws Exception {
        long started = System.nanoTime();
        Result r;
        if (includeCountry) {
            r = parseCountryResponse(httpsGet(a, "api.country.is", "/"));
        } else {
            r = new Result();
            r.ip = checkExitIp(a);
            r.countryError = "tidak diminta";
        }
        r.elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        return r;
    }

    public static String checkExitIp(Account a) throws Exception {
        return parseIp(httpsGet(a, "api.ipify.org", "/?format=json"));
    }

    static Result parseCountryResponse(String body) throws IOException {
        Result r = new Result();
        r.ip = parseIp(body);
        String code = jsonString(body, "country");
        if (code != null && code.matches("[A-Z]{2}")) {
            r.countryCode = code;
            r.country = new java.util.Locale("", code).getDisplayCountry(new java.util.Locale("id"));
        } else {
            r.countryError = "negara tidak tersedia";
        }
        return r;
    }

    /** GET https://host/path lewat proxy akun; balasan body saja. */
    private static String httpsGet(Account a, String host, String path) throws Exception {
        try (Socket tunnel = ProxyTunnel.open(a, host, 443, TIMEOUT_MS);
             SSLSocket tls = ProxyTunnel.wrapTls(tunnel, host, 443, TIMEOUT_MS)) {
            writeGet(tls.getOutputStream(), host, path);
            return readHttpResponse(tls.getInputStream(), host);
        }
    }

    static void writeGet(OutputStream out, String host, String path) throws IOException {
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "User-Agent: MuseManager/3.12.1\r\n"
                + "Accept: application/json\r\n"
                + "Connection: close\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    // ---------------------------------------------------------------- respons HTTP

    static String readHttpResponse(InputStream in, String host) throws IOException {
        byte[] headBytes = ProxyTunnel.readHead(in);
        if (headBytes == null) throw new IOException("Tidak ada balasan dari " + host);
        String head = new String(headBytes, StandardCharsets.ISO_8859_1);
        String status = head.split("\r\n")[0];
        if (!ProxyTunnel.okStatus(status)) {
            throw new IOException(host + " membalas: " + status);
        }
        String lower = head.toLowerCase(java.util.Locale.ROOT);
        byte[] body;
        if (lower.contains("transfer-encoding: chunked")) {
            body = readChunked(in);
        } else {
            int len = -1;
            for (String line : head.split("\r\n")) {
                if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                    try { len = Integer.parseInt(line.substring(15).trim()); } catch (NumberFormatException ignored) {}
                }
            }
            if (len > 65536) throw new IOException("Balasan terlalu besar");
            body = len >= 0 ? ProxyTunnel.readExact(in, len) : readToEnd(in);
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = ProxyTunnel.readLine(in);
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
            int size;
            try {
                size = Integer.parseInt(sizeLine.trim(), 16);
            } catch (NumberFormatException e) {
                throw new IOException("Balasan chunked tidak valid");
            }
            if (size < 0 || size > 65536 - body.size()) throw new IOException("Ukuran potongan tidak valid");
            if (size == 0) {
                // trailer sampai baris kosong
                while (!ProxyTunnel.readLine(in).isEmpty()) { /* buang */ }
                break;
            }
            byte[] chunk = ProxyTunnel.readExact(in, size);
            body.write(chunk, 0, chunk.length);
            ProxyTunnel.readLine(in); // CRLF setelah chunk
        }
        return body.toByteArray();
    }

    private static byte[] readToEnd(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[16384];
        int n;
        while ((n = in.read(tmp)) != -1) {
            buf.write(tmp, 0, n);
            if (buf.size() > 65536) throw new IOException("Balasan terlalu besar");
        }
        return buf.toByteArray();
    }

    private static String parseIp(String body) throws IOException {
        String ip = jsonString(body, "ip");
        if (ip == null || ip.length() > 45 || !ip.matches("[0-9a-fA-F:.]+")) {
            throw new IOException("Balasan IP tidak valid");
        }
        if (ip.contains(":")) {
            // Tanda titik dua memastikan input berupa alamat numerik, tanpa lookup DNS.
            java.net.InetAddress.getByName(ip);
        } else {
            String[] octets = ip.split("[.]", -1);
            if (octets.length != 4) throw new IOException("Alamat IPv4 tidak valid");
            for (String octet : octets) {
                if (!octet.matches("[0-9]{1,3}") || Integer.parseInt(octet) > 255) {
                    throw new IOException("Alamat IPv4 tidak valid");
                }
            }
        }
        return ip;
    }

    /** Ambil nilai string JSON sederhana: "key":"nilai" (tanpa escape rumit). */
    static String jsonString(String body, String key) {
        if (body == null) return null;
        int i = body.indexOf("\"" + key + "\"");
        if (i < 0) return null;
        int colon = body.indexOf(':', i + key.length() + 2);
        if (colon < 0) return null;
        int q1 = body.indexOf('"', colon + 1);
        if (q1 < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int j = q1 + 1; j < body.length(); j++) {
            char c = body.charAt(j);
            if (c == '\\' && j + 1 < body.length()) {
                sb.append(body.charAt(++j));
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return null;
    }

}
