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
 * Terowongan TCP ke host:port lewat proxy akun (atau langsung bila akun
 * tanpa proxy). Dipakai bersama oleh IpChecker dan Downloader supaya
 * perilaku auth/fail-closed-nya identik:
 * - HTTP : socket ke proxy, CONNECT tujuan (+Proxy-Authorization)
 * - HTTPS: TLS ke proxy (verifikasi hostname), lalu CONNECT yang sama
 * - SOCKS5: handshake SOCKS5 (auth username/password bila ada)
 *
 * Fail-closed: bila proxy terkonfigurasi tapi terowongan gagal, exception
 * dilempar — pemanggil TIDAK boleh jatuh ke koneksi langsung.
 * Panggil dari background thread.
 */
final class ProxyTunnel {
    private ProxyTunnel() {}

    /** Buka terowongan TCP ke host:port lewat proxy akun (atau langsung). */
    static Socket open(Account a, String host, int port, int timeoutMs) throws Exception {
        return open(a, host, port, timeoutMs, true);
    }

    /**
     * Sama seperti open(), tapi useProxy=false memaksa koneksi langsung
     * (pilihan sadar pengguna per download, v3.4). Proxy terkonfigurasi +
     * useProxy=true tetap fail-closed.
     */
    static Socket open(Account a, String host, int port, int timeoutMs,
                       boolean useProxy) throws Exception {
        if (useProxy && !"none".equals(a.proxyType) && !a.hasProxy()) {
            throw new IOException("Konfigurasi proxy tidak lengkap");
        }
        if (!useProxy || !a.hasProxy()) {
            return dialPlain(host, port, timeoutMs);
        } else if ("socks5".equals(a.proxyType)) {
            return socks5Tunnel(a, host, port, timeoutMs);
        } else {
            Socket proxySocket = dialPlain(a.host, a.port, timeoutMs);
            try {
                if ("https".equals(a.proxyType)) {
                    proxySocket = wrapTls(proxySocket, a.host, a.port, timeoutMs);
                }
                return httpConnect(proxySocket, a, host, port);
            } catch (Exception e) {
                closeQuiet(proxySocket);
                throw e;
            }
        }
    }

    private static Socket httpConnect(Socket proxySocket, Account a, String host, int port)
            throws IOException {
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
        if (!okStatus(status)) {
            closeQuiet(proxySocket);
            throw new IOException("Proxy menolak CONNECT: " + (status.isEmpty() ? "(tidak ada balasan)" : status));
        }
        return proxySocket;
    }

    private static Socket socks5Tunnel(Account a, String host, int port, int timeoutMs)
            throws IOException {
        Socket s = dialPlain(a.host, a.port, timeoutMs);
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

    static boolean okStatus(String line) {
        String[] fields = line.split(" +", 3);
        return fields.length > 1 && fields[0].startsWith("HTTP/") && fields[1].equals("200");
    }

    static Socket dialPlain(String host, int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), timeoutMs);
        s.setSoTimeout(timeoutMs);
        s.setTcpNoDelay(true);
        return s;
    }

    /** Bungkus socket yang sudah terhubung dengan TLS + verifikasi hostname. */
    static SSLSocket wrapTls(Socket socket, String host, int port, int timeoutMs) throws IOException {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(socket, host, port, true);
        SSLParameters params = tls.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(params);
        tls.setSoTimeout(timeoutMs);
        tls.startHandshake();
        return tls;
    }

    /** Baca header HTTP sampai CRLFCRLF, byte-per-byte (tanpa over-buffer). */
    static byte[] readHead(InputStream in) throws IOException {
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
        if (buf.size() > 0) throw new IOException("Header balasan terputus");
        return null;
    }

    static byte[] readExact(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new IOException("Koneksi putus di tengah jalan");
            off += r;
        }
        return buf;
    }

    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 8192) throw new IOException("Baris balasan terlalu panjang");
        }
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    static void closeQuiet(Socket s) {
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }
}
