package id.lizaa.musemanager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLSocket;

/**
 * Cek IP keluar + negara lewat proxy akun (atau langsung bila tanpa proxy).
 * Endpoint eksternal: https://api.ipify.org?format=json (IP), lalu
 * http://ip-api.com/json/<ip> (negara) — keduanya lewat terowongan
 * proxy yang sama, fail-closed: tidak pernah diam-diam langsung.
 *
 * Terowongan proxy-nya dari ProxyTunnel (dipakai bersama Downloader).
 *
 * Panggil dari background thread.
 */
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

    /**
     * IP keluar + negara. Kegagalan lookup negara TIDAK menggagalkan
     * cek IP: negara dikembalikan null + countryError terisi.
     */
    public static Result checkExitIpAndCountry(Account a) throws Exception {
        long started = System.nanoTime();
        Result r = new Result();
        r.ip = checkExitIp(a);
        try {
            String[] c = checkCountry(a, r.ip);
            r.country = c[0];
            r.countryCode = c[1];
        } catch (Exception e) {
            r.countryError = e.getMessage();
        }
        r.elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        return r;
    }

    public static String checkExitIp(Account a) throws Exception {
        String body = httpsGet(a, "api.ipify.org", "/?format=json");
        return parseIp(body);
    }

    /** @return {negara, kodeNegara} dari ip-api.com lewat proxy yang sama. */
    private static String[] checkCountry(Account a, String ip) throws Exception {
        // ip-api gratis hanya HTTP; tetap lewat terowongan proxy akun
        // (CONNECT ip-api.com:80), tidak pernah koneksi langsung diam-diam.
        String path = "/json/" + ip + "?fields=status,message,country,countryCode";
        String body = httpGet(a, "ip-api.com", 80, path);
        String status = jsonString(body, "status");
        if (!"success".equals(status)) {
            String msg = jsonString(body, "message");
            throw new IOException("ip-api menolak: " + (msg == null ? status : msg));
        }
        String country = jsonString(body, "country");
        if (country == null) throw new IOException("ip-api tidak mengembalikan negara");
        return new String[]{country, jsonString(body, "countryCode")};
    }

    /** GET https://host/path lewat proxy akun; balasan body saja. */
    private static String httpsGet(Account a, String host, String path) throws Exception {
        try (Socket tunnel = ProxyTunnel.open(a, host, 443, TIMEOUT_MS);
             SSLSocket tls = ProxyTunnel.wrapTls(tunnel, host, 443, TIMEOUT_MS)) {
            writeGet(tls.getOutputStream(), host, path);
            return readHttpResponse(tls.getInputStream(), host);
        }
    }

    /** GET http://host:port/path lewat proxy akun; balasan body saja. */
    private static String httpGet(Account a, String host, int port, String path) throws Exception {
        Socket tunnel = ProxyTunnel.open(a, host, port, TIMEOUT_MS);
        try {
            writeGet(tunnel.getOutputStream(), host, path);
            return readHttpResponse(tunnel.getInputStream(), host);
        } finally {
            ProxyTunnel.closeQuiet(tunnel);
        }
    }

    private static void writeGet(OutputStream out, String host, String path) throws IOException {
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "User-Agent: MuseManagerOurs/3.4\r\n"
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

    private static String parseIp(String body) {
        String ip = jsonString(body, "ip");
        return ip != null ? ip : body.trim();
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
