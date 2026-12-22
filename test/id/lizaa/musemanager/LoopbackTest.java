package id.lizaa.musemanager;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Uji integrasi dengan server tiruan lokal. Semua alamat tujuan .example dan data sintetis. */
public final class LoopbackTest {
    interface Peer { void reply(Socket peer) throws Exception; }
    interface Client { void run(int port) throws Exception; }

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    private static void simulate(String name, Peer peer, Client client) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(5000);
            FutureTask<Void> mock = new FutureTask<>(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5000);
                    peer.reply(socket);
                }
                return null;
            });
            new Thread(mock, "server-lokal").start();
            // Pertahankan kedua penyebab bila server dan klien gagal bersamaan.
            try {
                client.run(server.getLocalPort());
            } catch (Exception | AssertionError failure) {
                try { mock.get(6, TimeUnit.SECONDS); }
                catch (Exception other) { failure.addSuppressed(other); }
                throw failure;
            }
            mock.get(6, TimeUnit.SECONDS);
            System.out.println("OK  " + name);
        }
    }

    private static String header(Socket s) throws Exception {
        return new String(ProxyTunnel.readHead(s.getInputStream()), StandardCharsets.US_ASCII);
    }

    private static void write(Socket s, String msg) throws Exception {
        s.getOutputStream().write(msg.getBytes(StandardCharsets.US_ASCII));
    }

    private static Account proxy(int port) {
        Account a = new Account();
        a.host = "127.0.0.1";
        a.port = port;
        a.proxyType = "http";
        return a;
    }

    private static class Sink implements Downloader.Sink {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        boolean committed, aborted;
        public OutputStream open(String name, String type, long length) { return data; }
        public void commit() { committed = true; }
        public void abort() { aborted = true; }
    }

    public static void main(String[] args) throws Exception {
        simulate("HTTP CONNECT + transfer chunked", server -> {
            check(header(server).startsWith("CONNECT file.example:80 "), "tujuan");
            write(server, "HTTP/1.1 200 OK\r\n\r\n");
            check(header(server).startsWith("GET /x.txt "), "GET");
            write(server, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                    + "3\r\nabc\r\n2\r\nde\r\n0\r\n\r\n");
        }, port -> {
            Sink sink = new Sink();
            Downloader.download(proxy(port), "http://file.example/x.txt", null, null, null, sink, null);
            check(sink.data.toString("UTF-8").equals("abcde") && sink.committed && !sink.aborted, "berkas");
        });
        simulate("SOCKS5 + balasan data", server -> {
            DataInputStream in = new DataInputStream(server.getInputStream());
            check(in.readUnsignedByte() == 5 && in.readUnsignedShort() == 256, "greeting");
            server.getOutputStream().write(new byte[]{5, 0});
            check(in.readInt() == 0x05010003, "domain");
            check(new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.US_ASCII)
                    .equals("file.example") && in.readUnsignedShort() == 443, "tujuan SOCKS5");
            server.getOutputStream().write(new byte[]{5,0,0,1,127,0,0,1,0,80,42});
        }, port -> {
            Account a = proxy(port);
            a.proxyType = "socks5";
            try (Socket s = ProxyTunnel.open(a, "file.example", 443, 4000)) {
                check(s.getInputStream().read() == 42, "byte pertama harus utuh");
            }
        });
        simulate("Cek IP berhenti kalau proxy menolak", server -> {
            check(header(server).startsWith("CONNECT api.ipify.org:443 "), "tujuan cek IP");
            write(server, "HTTP/1.1 407 Proxy Authentication Required\r\n\r\n");
        }, port -> {
            try {
                IpChecker.checkExitIp(proxy(port));
                throw new AssertionError("penolakan diabaikan");
            } catch (IOException e) {
                check(e.getMessage().contains("407"), "status ditolak");
            }
        });
        simulate("Jembatan lokal menampilkan 502 bila gagal", server -> {
            header(server);
            write(server, "HTTP/1.1 503 Unavailable\r\n\r\n");
        }, port -> {
            LocalProxyBridge bridge = new LocalProxyBridge("http", "127.0.0.1", port, "", "");
            try (Socket browser = new Socket("127.0.0.1", bridge.start())) {
                browser.setSoTimeout(5000);
                write(browser, "CONNECT file.example:443 HTTP/1.1\r\nHost: file.example\r\n\r\n");
                check(header(browser).startsWith("HTTP/1.1 502"), "status jembatan");
            } finally {
                bridge.stop();
            }
            check(!bridge.isRunning(), "jembatan berhenti");
        });
        simulate("Unduhan terputus dibatalkan", server -> {
            header(server);
            write(server, "HTTP/1.1 200 OK\r\nContent-Length: 20\r\n\r\nabc");
        }, port -> {
            Sink sink = new Sink();
            try {
                Downloader.download(new Account(), "http://127.0.0.1:" + port + "/x",
                        null, null, null, sink, null);
                throw new AssertionError("berkas tidak utuh diterima");
            } catch (IOException expected) {
                check(sink.aborted && !sink.committed, "berkas parsial harus dibatalkan");
            }
        });
    }
}
