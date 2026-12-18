package id.lizaa.musemanager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Cek IP keluar + negara lewat proxy akun (atau langsung bila tanpa proxy).
 * Endpoint eksternal: https://api.ipify.org?format=json (IP), lalu
 * http://ip-api.com/json/<ip> (negara) — keduanya lewat terowongan
 * proxy yang sama, fail-closed: tidak pernah diam-diam langsung.
 *
 * Semua jenis proxy ditangani manual supaya auth-nya pasti jalan:
 * - HTTP : socket ke proxy, CONNECT tujuan (+Proxy-Authorization)
 * - HTTPS: TLS ke proxy (verifikasi hostname), lalu CONNECT yang sama
 * - SOCKS5: handshake SOCKS5 (auth username/password bila ada)
 *
 * Panggil dari background thread.
 */
public class IpChecker {
    private static final int TIMEOUT_MS = 15000;

    public static class Result {
        public String ip;
        /** Nama negara, null bila lookup negara gagal. */
        public String country;
        public String countryCode;
        /** Alasan lookup negara gagal (Bahasa Indonesia), null bila sukses. */
        public String countryError;
    }

    /**
     * IP keluar + negara. Kegagalan lookup negara TIDAK menggagalkan
     * cek IP: negara dikembalikan null + countryError terisi.
     */
    public static Result checkExitIpAndCountry(Account a) throws Exception {
        Result r = new Result();
        r.ip = checkExitIp(a);
        try {
            String[] c = checkCountry(a, r.ip);
            r.country = c[0];
            r.countryCode = c[1];
        } catch (Exception e) {
            r.countryError = e.getMessage();
        }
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
        Socket tunnel = openTunnel(a, host, 443);
        SSLSocket tls = wrapTls(tunnel, host, 443);
        try {
            writeGet(tls.getOutputStream(), host, path);
            return readHttpResponse(tls.getInputStream(), host);
        } finally {
            closeQuiet(tls);
        }
    }

    /** GET http://host:port/path lewat proxy akun; balasan body saja. */
    private static String httpGet(Account a, String host, int port, String path) throws Exception {
        Socket tunnel = openTunnel(a, host, port);
        try {
            writeGet(tunnel.getOutputStream(), host, path);
            return readHttpResponse(tunnel.getInputStream(), host);
        } finally {
            closeQuiet(tunnel);
        }
    }

    private static void writeGet(OutputStream out, String host, String path) throws IOException {
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "User-Agent: MuseManagerOurs/3.1\r\n"
                + "Accept: application/json\r\n"
                + "Connection: close\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    /** Buka terowongan TCP ke host:port lewat proxy akun (atau langsung). */
    private static Socket openTunnel(Account a, String host, int port) throws Exception {
        if (!a.hasProxy()) {
            return dialPlain(host, port);
        } else if ("socks5".equals(a.proxyType)) {
            return socks5Tunnel(a, host, port);
        } else {
            Socket proxySocket = dialPlain(a.host, a.port);
            try {
                if ("https".equals(a.proxyType)) {
                    proxySocket = wrapTls(proxySocket, a.host, a.port);
                }
                return httpConnect(proxySocket, a, host, port);
            } catch (Exception e) {
                closeQuiet(proxySocket);
                throw e;
            }
        }
    }

    // ---------------------------------------------------------------- terowongan

    private static Socket httpConnect(Socket proxySocket, Account a, String host, int port) throws IOException {
        String target = host + ":" + port;
        StringBuilder req = new StringBuilder();
        req.append("CONNECT ").append(target).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(target).append("\r\n");
        if (a.hasAuth()) {
            String basic = Base64.getEncoder().encodeToString(
                    (a.username + ":" + a.password).getBytes(StandardCharsets.UTF_8));
            req.append("Proxy-Authorization: Basic ").append(basic).append("\r\n");
        }
        req.append("Proxy-Connection: keep-alive\r\n\r\n");
        OutputStream out = proxySocket.getOutputStream();
        out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
        // Baca byte-per-byte dari stream mentah supaya tidak ada byte TLS
        // yang ikut ter-buffer setelah header CONNECT.
        byte[] head = readHead(proxySocket.getInputStream());
        String status = head == null ? "" : new String(head, StandardCharsets.ISO_8859_1).split("\r\n")[0];
        if (!status.contains(" 200")) {
            closeQuiet(proxySocket);
            throw new IOException("Proxy menolak CONNECT: " + (status.isEmpty() ? "(tidak ada balasan)" : status));
        }
        return proxySocket;
    }

    private static Socket socks5Tunnel(Account a, String host, int port) throws IOException {
        Socket s = dialPlain(a.host, a.port);
        try {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            boolean auth = a.hasAuth();
            out.write(auth ? new byte[]{0x05, 0x02, 0x00, 0x02} : new byte[]{0x05, 0x01, 0x00});
            out.flush();
            byte[] greeting = readExact(in, 2);
            if (greeting[0] != 0x05) throw new IOException("SOCKS5: balasan greeting tidak valid");
            if (greeting[1] == 0x02) {
                byte[] u = a.username.getBytes(StandardCharsets.UTF_8);
                byte[] p = a.password.getBytes(StandardCharsets.UTF_8);
                if (u.length > 255 || p.length > 255) throw new IOException("SOCKS5: username/password terlalu panjang");
                ByteArrayOutputStream req = new ByteArrayOutputStream();
                req.write(0x01);
                req.write(u.length);
                req.write(u);
                req.write(p.length);
                req.write(p);
                out.write(req.toByteArray());
                out.flush();
                byte[] authResp = readExact(in, 2);
                if (authResp[1] != 0x00) throw new IOException("SOCKS5: username/password ditolak");
            } else if (greeting[1] != 0x00) {
                throw new IOException("SOCKS5: metode auth tidak didukung server (" + (greeting[1] & 0xFF) + ")");
            }
            byte[] hostBytes = host.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream req = new ByteArrayOutputStream();
            req.write(0x05);
            req.write(0x01); // CONNECT
            req.write(0x00);
            req.write(0x03); // domain
            req.write(hostBytes.length);
            req.write(hostBytes);
            req.write((port >> 8) & 0xFF);
            req.write(port & 0xFF);
            out.write(req.toByteArray());
            out.flush();
            byte[] resp = readExact(in, 4);
            if (resp[1] != 0x00) throw new IOException("SOCKS5: CONNECT gagal, kode " + (resp[1] & 0xFF));
            int atyp = resp[3] & 0xFF;
            if (atyp == 0x01) readExact(in, 4);
            else if (atyp == 0x03) readExact(in, readExact(in, 1)[0] & 0xFF);
            else if (atyp == 0x04) readExact(in, 16);
            readExact(in, 2); // port
            return s;
        } catch (IOException e) {
            closeQuiet(s);
            throw e;
        }
    }

    // ---------------------------------------------------------------- util socket

    private static Socket dialPlain(String host, int port) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), TIMEOUT_MS);
        s.setSoTimeout(TIMEOUT_MS);
        s.setTcpNoDelay(true);
        return s;
    }

    /** Bungkus socket yang sudah terhubung dengan TLS + verifikasi hostname. */
    private static SSLSocket wrapTls(Socket socket, String host, int port) throws IOException {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(socket, host, port, true);
        SSLParameters params = tls.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(params);
        tls.setSoTimeout(TIMEOUT_MS);
        tls.startHandshake();
        return tls;
    }

    private static byte[] readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int matched = 0;
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > 65536) throw new IOException("Header balasan terlalu besar");
            if (b == "\r\n\r\n".charAt(matched)) {
                matched++;
                if (matched == 4) return buf.toByteArray();
            } else {
                matched = (b == '\r') ? 1 : 0;
            }
        }
        return buf.size() == 0 ? null : buf.toByteArray();
    }

    private static byte[] readExact(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new IOException("Koneksi putus di tengah jalan");
            off += r;
        }
        return buf;
    }

    // ---------------------------------------------------------------- respons HTTP

    private static String readHttpResponse(InputStream in, String host) throws IOException {
        byte[] headBytes = readHead(in);
        if (headBytes == null) throw new IOException("Tidak ada balasan dari " + host);
        String head = new String(headBytes, StandardCharsets.ISO_8859_1);
        String status = head.split("\r\n")[0];
        if (!status.contains(" 200")) {
            throw new IOException(host + " membalas: " + status);
        }
        String lower = head.toLowerCase();
        byte[] body;
        if (lower.contains("transfer-encoding: chunked")) {
            body = readChunked(in);
        } else {
            int len = -1;
            for (String line : head.split("\r\n")) {
                if (line.toLowerCase().startsWith("content-length:")) {
                    try { len = Integer.parseInt(line.substring(15).trim()); } catch (NumberFormatException ignored) {}
                }
            }
            body = len >= 0 ? readExact(in, len) : readToEnd(in);
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
            int size;
            try {
                size = Integer.parseInt(sizeLine.trim(), 16);
            } catch (NumberFormatException e) {
                throw new IOException("Balasan chunked tidak valid");
            }
            if (size == 0) {
                // trailer sampai baris kosong
                while (!readLine(in).isEmpty()) { /* buang */ }
                break;
            }
            byte[] chunk = readExact(in, size);
            body.write(chunk, 0, chunk.length);
            readLine(in); // CRLF setelah chunk
        }
        return body.toByteArray();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 8192) throw new IOException("Baris balasan terlalu panjang");
        }
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readToEnd(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        int n;
        while ((n = in.read(tmp)) != -1) {
            buf.write(tmp, 0, n);
            if (buf.size() > 65536) break;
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

    private static void closeQuiet(Socket s) {
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }
}
