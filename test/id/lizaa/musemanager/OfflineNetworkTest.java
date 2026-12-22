package id.lizaa.musemanager;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/** JVM khusus tes. Semua socket memakai buffer, tanpa DNS eksternal atau jaringan. */
@SuppressWarnings({"deprecation", "removal"})
public final class OfflineNetworkTest {
    private static final Deque<MemorySocket> responses = new ArrayDeque<>();
    private static int passed;

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        passed++;
    }

    private static class MemorySocket extends SocketImpl {
        final ByteArrayInputStream in;
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        MemorySocket(String response) {
            in = new ByteArrayInputStream(response.getBytes(StandardCharsets.ISO_8859_1));
            responses.add(this);
        }

        String request() { return out.toString(StandardCharsets.ISO_8859_1); }
        protected void connect(SocketAddress target, int timeout) {
            if (!((InetSocketAddress)target).getAddress().isLoopbackAddress()) {
                throw new AssertionError("Alamat simulasi harus lokal");
            }
        }
        protected void create(boolean stream) {}
        protected void close() {}
        protected void connect(String host, int port) { throw new AssertionError(); }
        protected void connect(InetAddress host, int port) { throw new AssertionError(); }
        protected void bind(InetAddress host, int port) { throw new AssertionError(); }
        protected void listen(int backlog) { throw new AssertionError(); }
        protected void accept(SocketImpl socket) { throw new AssertionError(); }
        protected InputStream getInputStream() { return in; }
        protected OutputStream getOutputStream() { return out; }
        protected int available() { return in.available(); }
        protected void sendUrgentData(int data) { throw new AssertionError(); }
        public void setOption(int key, Object value) {}
        public Object getOption(int key) { return null; }
    }

    private static class Sink implements Downloader.Sink {
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        boolean committed, aborted;
        public OutputStream open(String name, String type, long length) { return data; }
        public void commit() throws IOException { committed = true; }
        public void abort() { aborted = true; }
    }

    public static void main(String[] args) throws Exception {
        Socket.setSocketImplFactory(responses::removeFirst);
        Account a = new Account();
        a.host = "127.0.0.1";
        a.port = 8888;
        a.proxyType = "http";
        String ok = "HTTP/1.1 200 OK\r\n\r\n";
        MemorySocket first = new MemorySocket(ok + "HTTP/1.1 302 Found\r\n"
                + "Location: http://cdn.example/data\r\n\r\n");
        MemorySocket last = new MemorySocket(ok + "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "3\r\nabc\r\n2\r\nde\r\n0\r\n\r\n");
        Sink sink = new Sink();
        String url = "http://file.example/test";
        Downloader.download(a, url, "id=test", null, null, sink, null);
        check(first.request().startsWith("CONNECT file.example:80 "), "tujuan HTTP");
        check(first.request().contains("Cookie: id=test"), "cookie untuk asal");
        check(last.request().startsWith("CONNECT cdn.example:80 "), "redirect");
        check(!last.request().contains("Cookie:"), "cookie dilepas saat host ganti");
        check(sink.committed && !sink.aborted && "abcde".equals(sink.data.toString("UTF-8")), "chunked");
        check(Downloader.shouldStripCookie(URI.create("https://file.example"),
                URI.create("http://file.example")), "hapus cookie saat turun ke HTTP");
        check(Downloader.shouldStripCookie(URI.create(url), URI.create("http://file.example:90")), "port lain");

        new MemorySocket(ok + "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nabc");
        Sink incomplete = new Sink();
        try {
            Downloader.download(a, url, null, null, null, incomplete, null);
            throw new AssertionError("berkas terputus diterima");
        } catch (IOException expected) {
            check(incomplete.aborted && !incomplete.committed, "unduhan terputus");
        }

        new MemorySocket(ok + "HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nabc");
        Sink storageFull = new Sink() {
            public void commit() throws IOException { throw new IOException("penuh"); }
        };
        try {
            Downloader.download(a, url, null, null, null, storageFull, null);
            throw new AssertionError("penyimpanan gagal dianggap berhasil");
        } catch (IOException expected) {
            check(storageFull.aborted && !storageFull.committed, "penyimpanan gagal");
        }

        MemorySocket reject = new MemorySocket("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n");
        try {
            IpChecker.checkExitIp(a);
            throw new AssertionError("proxy menolak tetapi cek IP berlanjut");
        } catch (IOException expected) {
            check(expected.getMessage().contains("407"), "status 407");
            check(reject.request().startsWith("CONNECT api.ipify.org:443 "), "tujuan IP");
        }

        a.proxyType = "socks5";
        MemorySocket socks = new MemorySocket("\005\000\005\000\000\001\177\000\000\001\000\120*");
        try (Socket tunnel = ProxyTunnel.open(a, "file.example", 443, 1000)) {
            check(tunnel.getInputStream().read() == 42, "byte pertama setelah SOCKS5");
            check(socks.request().contains("file.example"), "tujuan SOCKS5");
        }
        a.port = 0;
        try {
            ProxyTunnel.open(a, "127.0.0.1", 80, 1000);
            throw new AssertionError("rute tidak lengkap");
        } catch (IOException expected) {
            check(expected.getMessage().contains("proxy"), "konfigurasi tidak lengkap");
        }
        check(!ProxyTunnel.okStatus("HTTP/1.1 407 error 200"), "status ambigu");
        check(!ProxyTunnel.okStatus("HTTP/1.1 2000 error"), "status tidak valid");
        String sample = "HTTP/1.1 200 OK\r\nContent-Length: 19\r\n\r\n{\"ip\":\"192.0.2.11\"}";
        String json = IpChecker.readHttpResponse(
                new ByteArrayInputStream(sample.getBytes(StandardCharsets.UTF_8)), "ip.example");
        check("192.0.2.11".equals(IpChecker.jsonString(json, "ip")), "baca IP dari JSON");
        try {
            String huge = "HTTP/1.1 200 OK\r\nContent-Length: 70000\r\n\r\n";
            IpChecker.readHttpResponse(new ByteArrayInputStream(huge.getBytes(StandardCharsets.UTF_8)), "ip.example");
            throw new AssertionError("respons terlalu besar diterima");
        } catch (IOException expected) {
            check(expected.getMessage().contains("terlalu besar"), "batas respons cek IP");
        }
        check(responses.isEmpty(), "semua respons telah digunakan");
        System.out.println("OfflineNetworkTest: " + passed + " lolos, 0 gagal");
    }
}
