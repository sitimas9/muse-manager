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
        check(!first.request().contains("Cookie:"), "cookie dilarang untuk HTTP");
        check(Downloader.allowCookie(URI.create("https://file.example/path"), URI.create("https://file.example/path"), 0), "cookie ke URL HTTPS awal");
        check(!Downloader.allowCookie(URI.create("https://file.example/path"), URI.create("https://file.example/other"), 1), "path redirect tanpa cookie");
        check(!Downloader.allowCookie(URI.create("https://file.example/path"), URI.create("https://file.example/path"), 2), "kembali setelah redirect");
        try {
            Downloader.resolveRedirect(URI.create("https://file.example"), "http://file.example/f");
            throw new AssertionError("redirect turun ke HTTP");
        } catch (IOException expected) {
            check(true, "tolak downgrade");
        }
        try {
            Downloader.parseHttpUri("https://test:sample@file.example/x");
            throw new AssertionError("userinfo diterima");
        } catch (IOException expected) {
            check(!expected.getMessage().contains("sample"), "jangan kutip kredensial");
        }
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

        MemorySocket country = new MemorySocket("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n");
        a.name = "SYNTHETIC_NAME";
        try {
            IpChecker.check(a, true);
            throw new AssertionError("penolakan tidak ditangani");
        } catch (IOException expected) {
            check(country.request().startsWith("CONNECT api.country.is:443 "), "cek negara memakai HTTPS");
            check(!country.request().contains(a.name) && !country.request().contains("Cookie:"), "tanpa data akun");
        }
        IpChecker.Result geo = IpChecker.parseCountryResponse("{\"ip\":\"192.0.2.9\",\"country\":\"ID\"}");
        check("ID".equals(geo.countryCode) && "192.0.2.9".equals(geo.ip), "IP dan negara satu respons");
        check(IpChecker.parseCountryResponse("{\"ip\":\"2001:db8::1\"}").countryCode == null,
                "IP tetap tersedia meskipun negara kosong");
        try {
            IpChecker.parseCountryResponse("{\"ip\":\"INVALID_VALUE\"}");
            throw new AssertionError("IP tidak valid diterima");
        } catch (IOException expected) {
            check(!expected.getMessage().contains("INVALID_VALUE"), "jangan tampilkan nilai tak valid");
        }
        // Periksa byte permintaan yang akan ditulis di dalam TLS.
        for (String host : new String[]{"api.ipify.org", "api.country.is"}) {
            ByteArrayOutputStream wire = new ByteArrayOutputStream();
            String path = host.equals("api.ipify.org") ? "/?format=json" : "/";
            IpChecker.writeGet(wire, host, path);
            String request = wire.toString(StandardCharsets.ISO_8859_1);
            check(request.startsWith("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\n"),
                    "tujuan cek IP");
            check(!request.contains("Cookie:") && !request.contains("Authorization:")
                    && !request.contains(a.name) && request.endsWith("\r\n\r\n"),
                    "tanpa autentikasi atau nama akun ke layanan IP");
        }
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        URI target = URI.create("https://file.example/path");
        Downloader.writeRequest(wire, target, target.getHost(), 443, true, "id=test", null);
        String downloadRequest = wire.toString(StandardCharsets.ISO_8859_1);
        check(downloadRequest.contains("\r\nCookie: id=test\r\n")
                && !downloadRequest.contains("Proxy-Authorization:"), "header HTTPS awal");
        for (String invalid : new String[]{"id=test\r", "id=test\n"}) {
            wire.reset();
            try {
                Downloader.writeRequest(wire, target, target.getHost(), 443, true, invalid, null);
                throw new AssertionError("header tidak valid diterima");
            } catch (IOException expected) {
                check(wire.size() == 0 && !expected.getMessage().contains("id=test"),
                        "tolak header tanpa membocorkan isi");
            }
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
        check(AccountTools.isInvitation("https://muse.ai/invite#example"), "tautan undangan");
        check(AccountTools.isInvitation("https://www.muse.ai/#example"), "tautan www");
        for (String invalid : new String[]{null,"","https://muse.ai/invite","http://muse.ai/#abc",
                "https://muse.ai.invalid/#abc","https://u@muse.ai/#abc","https://muse.ai:9999/#abc",
                "file:///muse.ai#abc","https://muse.ai/#","https://other.example/?url=muse.ai#abc"})
            check(!AccountTools.isInvitation(invalid), "abaikan tautan tidak sesuai");

        Account a1 = new Account(), a2 = new Account(), a3 = new Account();
        a1.name = "Senja"; a2.name = "Pagi"; a3.name = "Malam";
        a3.favorite = true;
        java.util.List<Account> list = java.util.Arrays.asList(a1,a2,a3);
        check(AccountTools.visible(list,"",false).equals(java.util.Arrays.asList(a3,a1,a2)), "urutan favorit");
        check(AccountTools.visible(list," PAgi ",false).get(0)==a2, "cari nama akun");
        check(AccountTools.visible(list,"a",true).size()==1, "filter favorit");
        check(AccountTools.visible(list,"SENJA",true).isEmpty(), "filter gabungan");
        Account copy = a3.copy();
        copy.favorite = false;
        check(a3.favorite && copy.id.equals(a3.id), "snapshot independen");

        DownloadTask cancelled = new DownloadTask("contoh");
        check(cancelled.cancel(), "batal sebelum koneksi");
        try {
            Downloader.download(a,url,null,null,null,new Sink(),cancelled);
            throw new AssertionError("unduhan tetap jalan");
        } catch (InterruptedIOException expected) {
            check(responses.isEmpty(), "tanpa koneksi ketika dibatalkan");
        }
        DownloadTask committing = new DownloadTask("tes");
        committing.committing();
        check(!committing.cancel(), "jaga file saat dipublikasikan");
        committing.finish(true);
        check(committing.finished && committing.state.equals("Selesai"), "status selesai");

        a.proxyType = "http";
        a.port = 8888;
        new MemorySocket(ok + "HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\nabcdef");
        Sink interrupted = new Sink();
        try {
            Downloader.download(a,url,null,null,null,interrupted, (done,total) -> {
                throw new InterruptedIOException();
            });
            throw new AssertionError("unduhan tidak berhenti");
        } catch (InterruptedIOException expected) {
            check(interrupted.aborted && !interrupted.committed, "bersihkan file parsial");
        }
        byte[] input = new byte[2 * UploadInjector.CHUNK_BYTES + 7];
        new java.util.Random(42).nextBytes(input);
        ByteArrayInputStream shortReads = new ByteArrayInputStream(input) {
            @Override public synchronized int read(byte[] b,int off,int len) {
                return super.read(b,off,Math.min(len,1000));
            }
        };
        ByteArrayOutputStream assembled = new ByteArrayOutputStream();
        byte[] buffer = new byte[UploadInjector.CHUNK_BYTES];
        int count = 0, length;
        while ((length = UploadInjector.readPart(shortReads,buffer)) > 0) {
            assembled.write(buffer,0,length);
            count++;
        }
        check(count == 3 && java.util.Arrays.equals(input,assembled.toByteArray()), "potongan pendek");
        check(UploadInjector.readPart(shortReads,buffer)==0, "akhir stream");
        Account agent1 = new Account(), agent2 = new Account();
        agent1.name="Riset"; agent1.role="Peneliti"; agent1.group="Redaksi";
        agent1.proxyLabel="Jakarta"; agent2.name="Editor";
        java.util.List<Account> agents = java.util.Arrays.asList(agent1,agent2);
        check(HubTools.groups(agents).equals(java.util.Collections.singletonList("Redaksi")),"kelompok");
        java.util.Map<String,Integer> sizes = HubTools.groupSizes(java.util.Arrays.asList(agent1,agent2,agent1));
        check(sizes.get("Redaksi")==2 && sizes.get("")==1,"jumlah anggota per grup");
        check(HubTools.members(agents,"Redaksi").get(0)==agent1,"anggota grup");
        check(HubTools.members(agents,"").get(0)==agent2,"tanpa grup");
        check(AccountTools.visible(agents,"jakarta",false).size()==1,"filter label");
        check(AccountTools.visible(agents,"peneliti",false).size()==1,"filter peran");
        check(AccountTools.visible(agents,"redaksi",false).size()==1,"filter grup");
        HubTools.Queue pending = new HubTools.Queue(java.util.Arrays.asList(agent1,agent2,agent1),"contoh");
        check(pending.targets.size()==2,"tanpa duplikat");
        check(!pending.advance(agent2,true) && pending.current()==agent1,"abaikan hasil akun lain");
        check(pending.advance(agent1,true) && pending.sent==1,"satu terkirim");
        check(!pending.advance(agent1,true) && pending.current()==agent2,"hasil berulang diabaikan");
        check(pending.advance(agent2,false) && pending.skipped==1 && pending.current()==null,"lewati");
        pending = new HubTools.Queue(agents,"contoh");
        pending.stopped=true;
        check(pending.current()==null && !pending.advance(agent1,true),"berhenti");
        check(!HubTools.draft("contoh").contains(".click()"),"isi draf tidak mengirim");
        check(HubTools.sameMuse("https://muse.ai/chat","https://muse.ai:443/"),"asal sesuai");
        for (String other : new String[]{"http://muse.ai","https://muse.ai.example.com","file:///sample",
                "https://www.muse.ai","https://x@muse.ai","https://muse.ai:8443",null}) {
            check(!HubTools.sameMuse("https://muse.ai/chat",other),"tolak asal lain");
        }
        String home = "https://muse.ai/chat";
        check(HubTools.canKeep(agent1,true,true,false,home),"cache langsung");
        check(!HubTools.canKeep(agent1,false,true,false,home),"tanpa profil");
        check(!HubTools.canKeep(agent1,true,false,false,home),"belum siap");
        check(!HubTools.canKeep(agent1,true,true,true,home),"halaman privat");
        check(!HubTools.canKeep(agent1,true,true,false,home+"#example"),"fragmen privat");
        agent1.proxyType="https"; agent1.host="server.example"; agent1.port=443;
        check(!HubTools.canKeep(agent1,true,true,false,home),"tanpa cache untuk proxy");
        check(HubTools.problem(new IOException("407 sample")).startsWith("Autentikasi"),"kode autentikasi");
        check(!HubTools.problem(new UnknownHostException("server.example")).contains("server.example"),"tanpa host");
        check(HubTools.problem(new java.net.SocketTimeoutException()).contains("habis"),"waktu tunggu");
        check(responses.isEmpty(), "semua respons telah digunakan");
        System.out.println("OfflineNetworkTest: " + passed + " lolos, 0 gagal");
    }
}
