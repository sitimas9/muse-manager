package id.lizaa.musemanager;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Jembatan proxy lokal (127.0.0.1, port acak).
 *
 * Kenapa perlu: ProxyController Android WebView tidak mendukung proxy
 * ber-username/password. Jadi WebView diarahkan ke jembatan lokal ini,
 * dan jembatan yang meneruskan ke proxy upstream (HTTP, HTTPS, atau
 * SOCKS5) sambil menyisipkan kredensial. Upstream HTTPS berarti koneksi
 * ke proxy-nya sendiri dibungkus TLS dengan verifikasi hostname.
 *
 * Fail-closed: kalau upstream gagal dihubungi / menolak, klien menerima
 * 502 dan koneksi ditutup. Tidak pernah ada jalur koneksi langsung.
 *
 * Kelas ini murni java.net (tanpa Android) supaya bisa dites di desktop.
 */
public class LocalProxyBridge {
    private final String upstreamType; // "http" | "https" | "socks5"
    private final String upstreamHost;
    private final int upstreamPort;
    private final String username;
    private final String password;

    // v3.6: terowongan menganggur ditutup paksa. Koneksi basi yang
    // menggantung (proxy lambat/mati diam-diam) bikin JS halaman ikut
    // macet; user lapor pemilih file baru instan setelah aplikasi
    // ditutup-dibuka. Reaper menutup koneksi tanpa aktivitas >90 detik.
    static final long IDLE_TIMEOUT_MS = 90000;
    private final Map<Socket, Long> lastActivity = new ConcurrentHashMap<>();

    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;

    static boolean isIdle(long lastActivityMs, long nowMs) {
        return nowMs - lastActivityMs > IDLE_TIMEOUT_MS;
    }

    private void touch(Socket s) {
        if (s != null) lastActivity.put(s, System.currentTimeMillis());
    }

    public LocalProxyBridge(String upstreamType, String upstreamHost, int upstreamPort,
                            String username, String password) {
        this.upstreamType = upstreamType;
        this.upstreamHost = upstreamHost;
        this.upstreamPort = upstreamPort;
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
    }

    /** Mulai mendengarkan di 127.0.0.1 port acak. Mengembalikan port lokal. */
    public synchronized int start() throws IOException {
        if (running) return server.getLocalPort();
        server = new ServerSocket();
        server.bind(new InetSocketAddress("127.0.0.1", 0));
        pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "proxy-bridge");
            t.setDaemon(true);
            return t;
        });
        running = true;
        ServerSocket listener = server;
        ExecutorService workers = pool;
        Thread accept = new Thread(() -> acceptLoop(listener, workers), "proxy-bridge-accept");
        accept.setDaemon(true);
        accept.start();
        Thread reaper = new Thread(this::reapLoop, "proxy-bridge-reaper");
        reaper.setDaemon(true);
        reaper.start();
        return server.getLocalPort();
    }

    public synchronized void stop() {
        running = false;
        if (server != null) {
            try { server.close(); } catch (IOException ignored) {}
            server = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
        for (Socket s : lastActivity.keySet()) closeQuiet(s);
        lastActivity.clear();
    }

    /** Tutup koneksi yang menganggur >90 detik (kedua arah diam). */
    private void reapLoop() {
        while (running) {
            try { Thread.sleep(15000); } catch (InterruptedException e) { return; }
            long now = System.currentTimeMillis();
            for (Map.Entry<Socket, Long> e : lastActivity.entrySet()) {
                if (isIdle(e.getValue(), now)) {
                    lastActivity.remove(e.getKey());
                    closeQuiet(e.getKey());
                }
            }
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void acceptLoop(ServerSocket listener, ExecutorService workers) {
        while (running && !listener.isClosed()) {
            try {
                Socket client = listener.accept();
                try {
                    workers.execute(() -> handle(client));
                } catch (java.util.concurrent.RejectedExecutionException stopped) {
                    closeQuiet(client);
                }
            } catch (IOException e) {
                if (running) {
                    // Terus coba terima koneksi berikutnya.
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                }
            }
        }
    }

    private void handle(Socket client) {
        Socket upstream = null;
        touch(client);
        try {
            client.setSoTimeout(30000);
            client.setTcpNoDelay(true); // v3.2: kurangi latency paket kecil
            try { client.setReceiveBufferSize(262144); } catch (Exception ignored) {}
            try { client.setSendBufferSize(262144); } catch (Exception ignored) {}
            BufferedInputStream cin = new BufferedInputStream(client.getInputStream(), 65536);
            OutputStream cout = client.getOutputStream();
            byte[] head = readHead(cin);
            if (head == null) return;
            String headText = new String(head, StandardCharsets.ISO_8859_1);
            String[] lines = headText.split("\r\n");
            if (lines.length == 0) return;
            String[] parts = lines[0].split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String target = parts[1];

            if ("CONNECT".equalsIgnoreCase(method)) {
                upstream = connectUpstream(target);
                touch(upstream);
                cout.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                cout.flush();
                relay(client, cin, upstream);
            } else {
                // Permintaan HTTP biasa (absolute-form dari WebView).
                upstream = forwardHttp(method, target, head, cin);
                touch(upstream);
                relay(client, cin, upstream);
            }
        } catch (Exception e) {
            try {
                String msg = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\n\r\n"
                        + "Proxy gagal: " + e.getMessage();
                client.getOutputStream().write(msg.getBytes(StandardCharsets.ISO_8859_1));
                client.getOutputStream().flush();
            } catch (Exception ignored) {
            }
        } finally {
            lastActivity.remove(client);
            if (upstream != null) lastActivity.remove(upstream);
            closeQuiet(client);
            closeQuiet(upstream);
        }
    }

    /** Baca header sampai CRLFCRLF. Mengembalikan byte header termasuk pemisah akhir. */
    private byte[] readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int matched = 0;
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > 65536) throw new IOException("Header terlalu besar");
            if (b == "\r\n\r\n".charAt(matched)) {
                matched++;
                if (matched == 4) return buf.toByteArray();
            } else {
                matched = (b == '\r') ? 1 : 0;
            }
        }
        return buf.size() == 0 ? null : buf.toByteArray();
    }

    /** Buka terowongan ke target host:port lewat upstream. */
    private Socket connectUpstream(String target) throws IOException {
        String[] hp = splitHostPort(target, 443);
        if ("socks5".equals(upstreamType)) {
            return socks5Connect(hp[0], Integer.parseInt(hp[1]));
        }
        Socket s = dialUpstream();
        StringBuilder req = new StringBuilder();
        req.append("CONNECT ").append(target).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(target).append("\r\n");
        if (!username.isEmpty()) {
            req.append("Proxy-Authorization: Basic ").append(basicAuth()).append("\r\n");
        }
        req.append("Proxy-Connection: keep-alive\r\n\r\n");
        s.getOutputStream().write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
        s.getOutputStream().flush();
        // Baca dari stream mentah (tanpa BufferedInputStream) supaya byte TLS
        // setelah header CONNECT tidak ikut ter-buffer dan hilang.
        byte[] respHead = readHead(s.getInputStream());
        String status = respHead == null ? "" : new String(respHead, StandardCharsets.ISO_8859_1).split("\r\n")[0];
        if (!ProxyTunnel.okStatus(status)) {
            closeQuiet(s);
            throw new IOException("Upstream menolak CONNECT: " + status);
        }
        return s;
    }

    /** Teruskan permintaan HTTP biasa. Mengembalikan socket upstream yang siap di-relay. */
    private Socket forwardHttp(String method, String target, byte[] head, InputStream cin) throws IOException {
        if ("socks5".equals(upstreamType)) {
            // target absolute-form http://host[:port]/path -> ubah ke origin-form.
            String hostPort = target;
            String path = "/";
            String rest = target.replaceFirst("(?i)^https?://", "");
            int slash = rest.indexOf('/');
            if (slash >= 0) {
                hostPort = rest.substring(0, slash);
                path = rest.substring(slash);
            } else {
                hostPort = rest;
            }
            String[] hp = splitHostPort(hostPort, 80);
            Socket s = socks5Connect(hp[0], Integer.parseInt(hp[1]));
            String headText = new String(head, StandardCharsets.ISO_8859_1);
            String[] lines = headText.split("\r\n", 2);
            String newHead = method + " " + path + " HTTP/1.1\r\n" + (lines.length > 1 ? lines[1] : "\r\n");
            s.getOutputStream().write(newHead.getBytes(StandardCharsets.ISO_8859_1));
            s.getOutputStream().flush();
            return s;
        }
        // Upstream HTTP: kirim permintaan apa adanya + Proxy-Authorization.
        Socket s = dialUpstream();
        String headText = new String(head, StandardCharsets.ISO_8859_1);
        if (!username.isEmpty() && !headText.toLowerCase().contains("proxy-authorization:")) {
            headText = headText.replaceFirst("\r\n", "\r\nProxy-Authorization: Basic " + basicAuth() + "\r\n");
        }
        s.getOutputStream().write(headText.getBytes(StandardCharsets.ISO_8859_1));
        s.getOutputStream().flush();
        return s;
    }

    private Socket dialUpstream() throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(upstreamHost, upstreamPort), 12000);
        s.setSoTimeout(45000); // v3.6: keepalive lebih pendek
        s.setTcpNoDelay(true);
        try { s.setKeepAlive(true); } catch (Exception ignored) {}
        try { s.setReceiveBufferSize(262144); } catch (Exception ignored) {}
        try { s.setSendBufferSize(262144); } catch (Exception ignored) {}
        if ("https".equals(upstreamType)) {
            // TLS ke proxy upstream, hostname diverifikasi terhadap host proxy.
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket tls = (SSLSocket) factory.createSocket(s, upstreamHost, upstreamPort, true);
            SSLParameters params = tls.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(params);
            tls.setSoTimeout(45000);
            tls.startHandshake();
            return tls;
        }
        return s;
    }

    private Socket socks5Connect(String host, int port) throws IOException {
        Socket s = dialUpstream();
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        boolean auth = !username.isEmpty();
        if (auth) {
            out.write(new byte[]{0x05, 0x02, 0x00, 0x02});
        } else {
            out.write(new byte[]{0x05, 0x01, 0x00});
        }
        out.flush();
        byte[] greeting = readExact(in, 2);
        if (greeting[0] != 0x05) throw new IOException("SOCKS5: balasan greeting tidak valid");
        if (greeting[1] == 0x02) {
            byte[] u = username.getBytes(StandardCharsets.UTF_8);
            byte[] p = password.getBytes(StandardCharsets.UTF_8);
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
    }

    private byte[] readExact(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new IOException("Koneksi upstream putus");
            off += r;
        }
        return buf;
    }

    private String basicAuth() {
        return Base64.getEncoder().encodeToString(
                (username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private String[] splitHostPort(String hostPort, int defaultPort) {
        String hp = hostPort.trim();
        if (hp.startsWith("[")) { // IPv6 literal
            int end = hp.indexOf(']');
            String host = hp.substring(1, end);
            int port = defaultPort;
            if (hp.length() > end + 2 && hp.charAt(end + 1) == ':') {
                port = Integer.parseInt(hp.substring(end + 2));
            }
            return new String[]{host, String.valueOf(port)};
        }
        int colon = hp.lastIndexOf(':');
        if (colon > 0) {
            return new String[]{hp.substring(0, colon), hp.substring(colon + 1)};
        }
        return new String[]{hp, String.valueOf(defaultPort)};
    }

    private void relay(Socket client, InputStream cin, Socket upstream) throws IOException {
        // Fase relay: timeout baca dimatikan, reaper idle 90 detik yang
        // menjaga (aktivitas salah satu arah menyentuh kedua socket,
        // jadi upload lambat tidak ikut terbunuh).
        try { client.setSoTimeout(0); } catch (Exception ignored) {}
        try { upstream.setSoTimeout(0); } catch (Exception ignored) {}
        touch(client);
        touch(upstream);
        InputStream uin = upstream.getInputStream();
        OutputStream cout = client.getOutputStream();
        OutputStream uout = upstream.getOutputStream();
        Thread t = new Thread(() -> {
            try {
                copy(cin, uout, client, upstream);
            } catch (IOException ignored) {
            } finally {
                try { upstream.shutdownOutput(); } catch (Exception ignored) {}
            }
        }, "proxy-bridge-up");
        t.setDaemon(true);
        t.start();
        copy(uin, cout, upstream, client);
        try { client.shutdownOutput(); } catch (Exception ignored) {}
    }

    private void copy(InputStream in, OutputStream out, Socket from, Socket to)
            throws IOException {
        byte[] buf = new byte[65536]; // v3.2: buffer relay lebih besar
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            out.flush();
            touch(from);
            touch(to);
        }
    }

    private void closeQuiet(Socket s) {
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }
}
