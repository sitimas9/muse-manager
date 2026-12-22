package id.lizaa.musemanager;

/**
 * Tes parser tempelan proxy. Semua kredensial di sini SINTETIS.
 * Jalankan: javac + java (lihat build.sh), keluar non-zero bila ada gagal.
 */
public class ProxyParserTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        // --- bentuk gateway tanpa skema: port menentukan jenis ---
        expect("userSintetis:passSintetis@gateway.contoh.net:1080",
                "socks5", "gateway.contoh.net", 1080, "userSintetis", "passSintetis");
        expect("userSintetis:passSintetis@gateway.contoh.net:8080",
                "http", "gateway.contoh.net", 8080, "userSintetis", "passSintetis");

        // --- HTTPS token di hostname, tanpa username/password (bentuk URnetwork) ---
        expect("https://tokenSintetisPanjang123.sub.contoh-1.bringyour.example:7149",
                "https", "tokenSintetisPanjang123.sub.contoh-1.bringyour.example", 7149, "", "");

        // --- skema eksplisit ---
        expect("http://userSintetis:passSintetis@proxy.contoh.net:3128",
                "http", "proxy.contoh.net", 3128, "userSintetis", "passSintetis");
        expect("socks5://userSintetis:passSintetis@proxy.contoh.net:1080",
                "socks5", "proxy.contoh.net", 1080, "userSintetis", "passSintetis");
        expect("socks://proxy.contoh.net:1080",
                "socks5", "proxy.contoh.net", 1080, "", "");
        expect("https://userSintetis:passSintetis@proxy.contoh.net:8443",
                "https", "proxy.contoh.net", 8443, "userSintetis", "passSintetis");
        expect("https://proxy.contoh.net",
                "https", "proxy.contoh.net", 443, "", "");
        expect("https://proxy.contoh.net:7149/",
                "https", "proxy.contoh.net", 7149, "", "");

        // --- host:port:user:pass dan host:port ---
        expect("proxy.contoh.net:8080:userSintetis:passSintetis",
                "http", "proxy.contoh.net", 8080, "userSintetis", "passSintetis");
        expect("proxy.contoh.net:1080",
                "socks5", "proxy.contoh.net", 1080, "", "");
        expect("proxy.contoh.net:8888",
                "http", "proxy.contoh.net", 8888, "", "");
        expect("proxy.contoh.net:9999",
                "http", "proxy.contoh.net", 9999, "", "");

        // --- URL-decode kredensial, '+' tetap literal ---
        expect("http://user%40contoh:p%40ss%3Aword@proxy.contoh.net:8080",
                "http", "proxy.contoh.net", 8080, "user@contoh", "p@ss:word");
        expect("userSintetis:pass+plus@gateway.contoh.net:8080",
                "http", "gateway.contoh.net", 8080, "userSintetis", "pass+plus");

        // --- IPv6 ---
        expect("[2001:db8::1]:8080", "http", "2001:db8::1", 8080, "", "");
        expect("userSintetis:passSintetis@[2001:db8::1]:1080",
                "socks5", "2001:db8::1", 1080, "userSintetis", "passSintetis");

        // --- spasi di ujung dibuang ---
        expect("  proxy.contoh.net:8080  ", "http", "proxy.contoh.net", 8080, "", "");

        // --- error ---
        expectError("");
        expectError("   ");
        expectError("bukan proxy sama sekali");
        expectError("ftp://proxy.contoh.net:21");
        expectError("proxy.contoh.net");
        expectError("proxy.contoh.net:bukanangka");
        expectError("proxy.contoh.net:0");
        expectError("proxy.contoh.net:70000");
        expectError(":passSintetis@proxy.contoh.net:8080");
        expectError("userSintetis:passSintetis@:8080");
        expectError("http://");
        expectError("a:b:c:d:e");

        // --- impor massal (v3) ---
        batchTests();
        expect("u:🔵%40abc@host.example:1234", "http", "host.example", 1234, "u", "🔵@abc");
        expectError("dua\rbaris:80");
        expectError("host:9999999999999999999");
        for (String input : new String[]{"RAHASIA", "server:RAHASIA", "[::1]RAHASIA",
                "RAHASIA://host:80", "host:RAHASIA@server:RAHASIA"}) {
            BatchImport.BatchResult result = BatchImport.parseBatch(input, null);
            check(result.errors.size() == 1 && !result.errors.toString().contains("RAHASIA"),
                    "pesan galat tidak mengutip tempelan");
        }
        check(!ProxyParser.parse("https://RAHASIA.example:443").summary().contains("RAHASIA"),
                "ringkasan tidak memuat token host");
        check(UploadFinder.isMuseUrl("https://muse.ai/"), "origin utama");
        check(UploadFinder.isMuseUrl("https://Chat.MUSE.ai:443/chat"), "subdomain https");
        for (String bad : new String[]{null, "http://muse.ai", "https://muse.ai.example",
                "https://other.example/muse.ai", "https://other.example/?next=muse.ai",
                "https://muse.ai@other.example", "https://muse.ai:8443", "bukan url"}) {
            check(!UploadFinder.isMuseUrl(bad), "tolak origin lain");
        }
        Account route = new Account();
        route.lastIp = "192.0.2.1";
        route.lastCountryCode = "ID";
        route.lastIpAt = 100;
        route.clearLastIp();
        check(route.lastIpSummary().isEmpty() && route.lastCountryCode.isEmpty()
                && route.lastIpAt == 0, "IP lama dibersihkan saat proxy berubah");

        // --- perbandingan versi update (v3) ---
        check(UpdateChecker.compareVersions("3.1", "3.0") > 0, "3.1 > 3.0");
        check(UpdateChecker.compareVersions("v3.0", "3.0") == 0, "v3.0 == 3.0");
        check(UpdateChecker.compareVersions("3.10", "3.2") > 0, "3.10 > 3.2");
        check(UpdateChecker.compareVersions("2.9", "3.0") < 0, "2.9 < 3.0");
        check(UpdateChecker.compareVersions("4", "3.9.9") > 0, "4 > 3.9.9");
        check(UpdateChecker.compareVersions("3.2", "3.1") > 0, "3.2 > 3.1");
        check(UpdateChecker.compareVersions("3.3", "3.2") > 0, "3.3 > 3.2");
        check(UpdateChecker.compareVersions("3.4", "3.3") > 0, "3.4 > 3.3");

        // --- keputusan rute download (v3.4) ---
        check(Downloader.decideRoute(true, false) == Downloader.Route.ASK,
                "berproxy + tanya tiap download = ASK");
        check(Downloader.decideRoute(true, true) == Downloader.Route.PROXY,
                "berproxy + selalu proxy = PROXY");
        check(Downloader.decideRoute(false, false) == Downloader.Route.DIRECT,
                "tanpa proxy = DIRECT");
        check(Downloader.decideRoute(false, true) == Downloader.Route.DIRECT,
                "tanpa proxy + selalu proxy tetap DIRECT");

        // --- ringkasan IP terakhir di kartu akun (v3.2) ---
        Account acc = new Account();
        check(acc.lastIpSummary().isEmpty(), "IP terakhir kosong sebelum cek");
        acc.lastIp = "203.0.113.7";
        acc.lastCountry = "United States";
        acc.lastCountryCode = "US";
        check("203.0.113.7 • United States (US)".equals(acc.lastIpSummary()),
                "ringkasan IP terakhir lengkap");
        acc.lastCountry = "";
        acc.lastCountryCode = "";
        check("203.0.113.7".equals(acc.lastIpSummary()),
                "ringkasan IP terakhir tanpa negara");

        downloaderTests();

        // --- pencari upload File sistem (v3.5) ---
        check(UpdateChecker.compareVersions("3.5", "3.4") > 0, "3.5 > 3.4");
        check(UploadFinder.isLibraryFilesUrl("https://muse.ai/library/files"),
                "url library files");
        check(!UploadFinder.isLibraryFilesUrl("https://muse.ai/chat"),
                "url chat bukan library");
        check(!UploadFinder.isLibraryFilesUrl(null), "url null aman");
        check(UploadFinder.shouldHintDesktop(
                "https://muse.ai/library/files", false, false), "hint mobile");
        check(!UploadFinder.shouldHintDesktop(
                "https://muse.ai/library/files", true, false), "tanpa hint desktop");
        check(!UploadFinder.shouldHintDesktop(
                "https://muse.ai/library/files", false, true), "hint sekali saja");
        check(UploadFinder.labelScore("Upload file") > UploadFinder.labelScore("file"),
                "skor upload > file");
        check(UploadFinder.labelScore("Unggah") >= 4, "skor unggah");
        check(UploadFinder.labelScore(null) == 0, "skor null 0");
        check(UploadFinder.JS.contains("input[type=file]"), "JS cari input file");
        check(UploadFinder.JS.contains("return 'none'"), "JS status none");

        // --- upload instan + halaman basi (v3.6) ---
        check(UpdateChecker.compareVersions("3.6", "3.5") > 0, "3.6 > 3.5");
        check(UploadInjector.chunkCount(0) == 0, "chunk 0 byte");
        check(UploadInjector.chunkCount(1) == 1, "chunk 1 byte");
        check(UploadInjector.chunkCount(UploadInjector.CHUNK_BYTES) == 1,
                "chunk pas 256KB");
        check(UploadInjector.chunkCount(UploadInjector.CHUNK_BYTES + 1) == 2,
                "chunk 256KB+1");
        check(UploadInjector.chunkLength(UploadInjector.CHUNK_BYTES + 10, 0)
                == UploadInjector.CHUNK_BYTES, "panjang chunk pertama");
        check(UploadInjector.chunkLength(UploadInjector.CHUNK_BYTES + 10, 1) == 10,
                "panjang chunk terakhir");
        check(UploadInjector.chunkLength(100, 5) == 0, "chunk di luar jangkauan");
        check(!UploadInjector.shouldUseLegacy(UploadInjector.MAX_INJECT_BYTES),
                "60MB pas masih jalur cepat");
        check(UploadInjector.shouldUseLegacy(UploadInjector.MAX_INJECT_BYTES + 1),
                ">60MB cara lama");
        long now = 1700000000000L;
        check(!UploadInjector.isStalePage(now - 9 * 60000, now), "9 menit belum basi");
        check(UploadInjector.isStalePage(now - 11 * 60000, now), "11 menit basi");
        check(!UploadInjector.isStalePage(0, now), "belum navigasi tidak basi");
        check("a\\'b".equals(UploadInjector.jsEscape("a'b")), "escape petik");
        check("a\\\\b".equals(UploadInjector.jsEscape("a\\b")), "escape backslash");
        check(UploadInjector.jsEscape("x</script>").contains("\\u003c"),
                "escape <");
        check(UploadInjector.JS_FIND_INPUT.contains("__mmUpInput"),
                "JS cari input simpan referensi");
        check(UploadInjector.JS_FINISH.contains("DataTransfer"),
                "JS rakit DataTransfer");
        check(UploadInjector.JS_FINISH.contains("dispatchEvent"),
                "JS tembak event change");
        check(!LocalProxyBridge.isIdle(now - 60000, now), "bridge 60dtk belum idle");
        check(LocalProxyBridge.isIdle(now - 120000, now), "bridge 120dtk idle");

        // --- mouse virtual + versi (v3.7) ---
        check(UpdateChecker.compareVersions("3.7", "3.6") > 0, "3.7 > 3.6");
        float[] pos = VirtualMouse.moveCursor(100, 100, 10, -20, 400, 800);
        check(pos[0] == 115f && pos[1] == 70f, "kursor gerak 1,5x jari");
        pos = VirtualMouse.moveCursor(395, 5, 100, -100, 400, 800);
        check(pos[0] == 399f && pos[1] == 0f, "kursor diklem tepi layar");
        pos = VirtualMouse.moveCursor(0, 0, -50, -50, 400, 800);
        check(pos[0] == 0f && pos[1] == 0f, "kursor diklem pojok kiri atas");
        check(VirtualMouse.classify(120, 5) == VirtualMouse.Gesture.TAP,
                "tap cepat = klik");
        check(VirtualMouse.classify(120, 80) == VirtualMouse.Gesture.DRAG,
                "geser jauh = drag bukan klik");
        check(VirtualMouse.classify(900, 5) == VirtualMouse.Gesture.LONG_PRESS,
                "tahan lama = long click");
        check(VirtualMouse.classify(900, 80) == VirtualMouse.Gesture.DRAG,
                "tahan + geser jauh tetap drag");
        check(VirtualMouse.classify(420, 5) == VirtualMouse.Gesture.NONE,
                "tahan tanggung bukan klik");
        check(VirtualMouse.inScrollStrip(390, 400, 28), "strip kanan = scroll");
        check(!VirtualMouse.inScrollStrip(300, 400, 28), "tengah bukan strip");
        check(VirtualMouse.clampZoomFactor(5f) == 2f, "zoom diklem 2x");
        check(VirtualMouse.clampZoomFactor(0.1f) == 0.5f, "zoom diklem 0,5x");
        check(VirtualMouse.clampZoomFactor(Float.NaN) == 1f, "zoom NaN aman");
        check(VirtualMouse.cursorIdle(1000, 3999) == false, "kursor belum idle");
        check(VirtualMouse.cursorIdle(1000, 4000), "kursor idle 3 detik");
        Account kb = new Account();
        check(!kb.keyboardLocked, "kunci keyboard default mati");

        // --- penjaga keyboard permisif (v3.8) ---
        check(UpdateChecker.compareVersions("3.8", "3.7") > 0, "3.8 > 3.7");
        // Blur hanya autofocus awal sebelum gestur, atau kunci nyala.
        check(KeyboardGuard.shouldBlurFocus(false, 500, false),
                "autofocus 0,5dtk tanpa gestur di-blur");
        check(KeyboardGuard.shouldBlurFocus(false, 1999, false),
                "autofocus di bawah 2dtk di-blur");
        check(!KeyboardGuard.shouldBlurFocus(false, 2000, false),
                "fokus setelah 2dtk tidak di-blur");
        check(!KeyboardGuard.shouldBlurFocus(false, 100, true),
                "setelah gestur pengguna tidak pernah blur");
        check(!KeyboardGuard.shouldBlurFocus(false, 60000, true),
                "fokus lama setelah gestur aman");
        check(KeyboardGuard.shouldBlurFocus(true, 60000, true),
                "kunci nyala selalu blur");
        check(!KeyboardGuard.shouldBlurFocus(false, -1, false),
                "waktu negatif tidak blur");
        // Tap luar hanya menutup bila IME tampil + fokus tidak baru.
        check(KeyboardGuard.shouldHideOnTapOutside(false, false, true, 5000),
                "tap luar + IME tampil + fokus lama = tutup");
        check(!KeyboardGuard.shouldHideOnTapOutside(false, true, true, 5000),
                "tap kolom ketik tidak menutup");
        check(!KeyboardGuard.shouldHideOnTapOutside(false, false, false, 5000),
                "IME tidak tampil tidak usah tutup");
        check(!KeyboardGuard.shouldHideOnTapOutside(false, false, true, 500),
                "fokus editable baru <1dtk tidak diganggu");
        check(KeyboardGuard.shouldHideOnTapOutside(false, false, true, -1),
                "belum pernah fokus editable boleh tutup");
        check(KeyboardGuard.shouldHideOnTapOutside(true, true, false, 0),
                "kunci nyala selalu tutup");
        // Selector luas + JS penjaga/paksa/probe.
        check(KeyboardGuard.EDITABLE_SELECTOR.contains("[role=textbox]"),
                "selector mencakup role=textbox");
        check(KeyboardGuard.EDITABLE_SELECTOR.contains("[contenteditable]"),
                "selector mencakup contenteditable");
        check(KeyboardGuard.guardJs(false).contains("__mmGestured"),
                "JS penjaga catat gestur");
        check(KeyboardGuard.guardJs(true).contains("__mmKbLock=true"),
                "JS penjaga flag kunci");
        check(KeyboardGuard.forceFocusJs().contains("return 'ok'"),
                "JS paksa fokus balik ok");
        check(KeyboardGuard.tapProbeJs(10, 20, 400, 800)
                        .contains("elementFromPoint"),
                "JS probe titik tap");

        // --- download blob/data (v3.9) ---
        check(UpdateChecker.compareVersions("3.9", "3.8") > 0, "3.9 > 3.8");
        check(BlobDownloader.isBlobUrl("blob:https://muse.ai/abc-123"),
                "blob: terdeteksi");
        check(BlobDownloader.isBlobUrl("BLOB:https://muse.ai/abc"),
                "blob: kapital terdeteksi");
        check(!BlobDownloader.isBlobUrl("https://muse.ai/blob:x"),
                "https bukan blob");
        check(BlobDownloader.isDataUrl("data:text/plain,halo"), "data: terdeteksi");
        check(!BlobDownloader.isDataUrl(null), "null bukan data");
        // Potongan tarik 256KB.
        check(BlobDownloader.chunkCount(0) == 0, "blob 0 byte 0 potongan");
        check(BlobDownloader.chunkCount(BlobDownloader.CHUNK_BYTES) == 1,
                "blob pas 1 potongan");
        check(BlobDownloader.chunkCount(BlobDownloader.CHUNK_BYTES + 1) == 2,
                "blob lebih 1 byte 2 potongan");
        check(BlobDownloader.chunkOffset(2) == 2L * BlobDownloader.CHUNK_BYTES,
                "offset potongan ke-2");
        check(BlobDownloader.chunkLength(BlobDownloader.CHUNK_BYTES + 5, 1) == 5,
                "potongan terakhir pendek");
        check(BlobDownloader.chunkLength(100, 3) == 0, "potongan lewat akhir 0");
        check(BlobDownloader.exceedsCap(BlobDownloader.MAX_BYTES + 1),
                "lewat 200MB ditolak");
        check(!BlobDownloader.exceedsCap(BlobDownloader.MAX_BYTES),
                "pas 200MB boleh");
        // Nama file blob: saran halaman > disposition > fallback mime.
        check("video saya.mp4".equals(BlobDownloader.fileNameFor(
                null, "video saya.mp4", "video/mp4")), "nama blob dari saran halaman");
        check("laporan.pdf".equals(BlobDownloader.fileNameFor(
                "attachment; filename=\"laporan.pdf\"", "", "application/pdf")),
                "nama blob dari disposition");
        check("unduhan.mp4".equals(BlobDownloader.fileNameFor(null, null, "video/mp4")),
                "nama blob fallback mime, bukan UUID");
        check("jahat.mp4".equals(BlobDownloader.fileNameFor(
                null, "../../jahat.mp4", "video/mp4")), "nama saran tersanitasi");
        // Kupas hasil evaluateJavascript.
        check("ready:5".equals(BlobDownloader.unquoteJsResult("\"ready:5\"")),
                "unquote hasil JS");
        check(BlobDownloader.unquoteJsResult("null") == null, "unquote null JS");
        check(BlobDownloader.unquoteJsResult(null) == null, "unquote null native");
        // JS blob: fetch + buffer + cleanup.
        check(BlobDownloader.jsStart("blob:https://muse.ai/abc")
                        .contains("fetch('blob:https://muse.ai/abc')"),
                "JS blob fetch url-nya");
        check(BlobDownloader.jsStart("blob:x';alert(1);//")
                        .contains("\\'"), "JS blob url ter-escape");
        check(BlobDownloader.JS_STATUS.contains("__mmDl"), "JS status buffer");
        check(BlobDownloader.jsChunk(0, 10).contains("subarray(0,10)"),
                "JS potongan subarray");
        check(BlobDownloader.JS_CLEANUP.contains("delete window.__mmDl"),
                "JS cleanup buffer");
        // Parse data URL.
        try {
            BlobDownloader.DataUrl d1 = BlobDownloader.parseDataUrl(
                    "data:text/plain;base64,aGFsbw==");
            check("text/plain".equals(d1.mime)
                    && "halo".equals(new String(d1.bytes, "UTF-8")),
                    "data base64 terparse");
            BlobDownloader.DataUrl d2 = BlobDownloader.parseDataUrl(
                    "data:,halo%20dunia");
            check("text/plain".equals(d2.mime)
                    && "halo dunia".equals(new String(d2.bytes, "UTF-8")),
                    "data percent + mime default");
            BlobDownloader.DataUrl d3 = BlobDownloader.parseDataUrl(
                    "data:image/png;base64,iVBORw==");
            check("image/png".equals(d3.mime) && d3.bytes.length == 4,
                    "data png base64");
            BlobDownloader.DataUrl d4 = BlobDownloader.parseDataUrl(
                    "data:application/octet-stream,%00%FF%41");
            check(d4.bytes.length == 3 && d4.bytes[0] == 0
                    && (d4.bytes[1] & 0xFF) == 0xFF && d4.bytes[2] == 'A',
                    "data biner percent utuh");
        } catch (Exception e) {
            check(false, "data url exception: " + e.getMessage());
        }
        try {
            BlobDownloader.parseDataUrl("data:text/plain;base64,!!bukan-base64!!");
            check(false, "data base64 rusak harus error");
        } catch (Exception e) {
            check(true, "data base64 rusak error");
        }
        try {
            BlobDownloader.parseDataUrl("data:tanpa-koma");
            check(false, "data tanpa koma harus error");
        } catch (Exception e) {
            check(true, "data tanpa koma error");
        }

        // --- dialog selesai + Buka file: pemilihan MIME (v3.10) ---
        check(UpdateChecker.compareVersions("3.10", "3.9") > 0, "3.10 > 3.9");
        // Ekstensi dikenal menang atas label server yang generik/salah.
        check("image/png".equals(Downloader.mimeForOpen(
                "gambar.png", "application/octet-stream")),
                "mime buka: png octet-stream jadi image/png");
        check("image/png".equals(Downloader.mimeForOpen(
                "gambar.png", "text/html")),
                "mime buka: png salah label html tetap image/png");
        check("image/jpeg".equals(Downloader.mimeForOpen("FOTO.JPG", null)),
                "mime buka: JPG kapital");
        check("video/mp4".equals(Downloader.mimeForOpen("video hasil.mp4", null)),
                "mime buka: mp4");
        check("application/pdf".equals(Downloader.mimeForOpen("laporan.pdf", null)),
                "mime buka: pdf");
        check("text/plain".equals(Downloader.mimeForOpen("catatan.md", null)),
                "mime buka: md dibuka sebagai teks");
        check("application/json".equals(Downloader.mimeForOpen(
                "data.json", "text/plain")),
                "mime buka: json ekstensi menang");
        check("application/vnd.android.package-archive".equals(
                Downloader.mimeForOpen("app.apk", null)), "mime buka: apk");
        check("image/png".equals(Downloader.mimeForOpen(
                "gambar (1).png", null)),
                "mime buka: nama bentrok MediaStore tetap png");
        // Ekstensi tidak dikenal: mime spesifik dari server/halaman dipakai.
        check("image/png".equals(Downloader.mimeForOpen("unduhan", "image/png")),
                "mime buka: tanpa ekstensi pakai mime halaman");
        check("video/mp4".equals(Downloader.mimeForOpen("file.bin", "video/mp4")),
                "mime buka: bin pakai mime server");
        check("image/png".equals(Downloader.mimeForOpen(
                "unduhan", "IMAGE/PNG; charset=binary")),
                "mime buka: mime dinormalisasi");
        // Tidak ada petunjuk berguna: fallback */* (pilihan aplikasi).
        check("*/*".equals(Downloader.mimeForOpen("file.xyz", null)),
                "mime buka: ekstensi asing fallback */*");
        check("*/*".equals(Downloader.mimeForOpen(
                "file.xyz", "application/octet-stream")),
                "mime buka: octet-stream fallback */*");
        check("*/*".equals(Downloader.mimeForOpen("unduhan", "bukanmime")),
                "mime buka: mime rusak fallback */*");
        check("*/*".equals(Downloader.mimeForOpen(null, null)),
                "mime buka: null aman fallback */*");
        check("*/*".equals(Downloader.mimeForOpen(".png", null)),
                "mime buka: titik depan bukan ekstensi");

        // --- tes kebocoran + zona/bahasa ikut proxy (v3.11) ---
        check(UpdateChecker.compareVersions("3.11", "3.10") > 0, "3.11 > 3.10");
        LeakGuard.Profile us = LeakGuard.forCountry("US");
        check(us != null && "America/New_York".equals(us.timezone)
                && "en-US".equals(us.locale), "profil US");
        LeakGuard.Profile sg = LeakGuard.forCountry("sg");
        check(sg != null && "Asia/Singapore".equals(sg.timezone)
                && "en-SG".equals(sg.locale), "profil SG huruf kecil");
        check("Europe/Berlin".equals(LeakGuard.forCountry("DE").timezone), "profil DE");
        check("Asia/Jakarta".equals(LeakGuard.forCountry("ID").timezone), "profil ID");
        check(LeakGuard.forCountry("XX") == null, "negara asing null");
        check(LeakGuard.forCountry(null) == null, "negara null aman");
        check(LeakGuard.forCountry("") == null, "negara kosong null");
        // manual menang atas negara
        LeakGuard.Profile man = LeakGuard.resolve("America/Chicago", "", "US");
        check("America/Chicago".equals(man.timezone) && "en-US".equals(man.locale)
                && "manual".equals(man.source), "manual tz menang, locale ikut negara");
        LeakGuard.Profile man2 = LeakGuard.resolve("", "id-ID", "US");
        check("America/New_York".equals(man2.timezone) && "id-ID".equals(man2.locale),
                "manual locale menang, tz ikut negara");
        check(LeakGuard.resolve("", "", "XX") == null, "resolve tanpa data null");
        check(LeakGuard.resolve("bukan zona!", "!!", "SG").timezone
                .equals("Asia/Singapore"), "manual rusak jatuh ke negara");
        check(LeakGuard.cleanTimezone("America/New_York") != null, "tz valid");
        check(LeakGuard.cleanTimezone("a';alert(1);//") == null, "tz injeksi ditolak");
        check(LeakGuard.cleanLocale("en_US").equals("en-US"), "locale underscore");
        check(LeakGuard.cleanLocale("x") == null, "locale kependekan ditolak");
        String spoof = LeakGuard.spoofJs(us);
        check(spoof.contains("America/New_York") && spoof.contains("en-US")
                && spoof.contains("Intl.DateTimeFormat")
                && spoof.contains("navigator,'language'")
                && spoof.contains("getTimezoneOffset"), "spoof JS lengkap");
        check(LeakGuard.spoofJs(null).isEmpty(), "spoof null kosong");
        check(LeakGuard.BLOCK_JS.contains("geolocation")
                && LeakGuard.BLOCK_JS.contains("RTCPeerConnection")
                && LeakGuard.BLOCK_JS.contains("PERMISSION_DENIED"),
                "block JS GPS+WebRTC");
        check(LeakGuard.PROBE_JS.contains("resolvedOptions")
                && LeakGuard.PROBE_JS.contains("navigator.language"), "probe JS");
        check(LeakGuard.aligned(us, "America/New_York", "en-US"), "selaras persis");
        check(LeakGuard.aligned(us, "America/New_York", "en"), "selaras awalan bahasa");
        check(!LeakGuard.aligned(us, "Asia/Jakarta", "en-US"), "tz beda tidak selaras");
        check(!LeakGuard.aligned(us, "America/New_York", "id-ID"), "bahasa beda tidak selaras");
        check(!LeakGuard.aligned(null, "America/New_York", "en-US"), "tanpa target tidak selaras");
        Account acc2 = new Account();
        check(!acc2.syncTzLang && acc2.manualTimezone.isEmpty()
                && acc2.manualLocale.isEmpty(), "default sync mati akun baru");

        System.out.println("ProxyParserTest: " + passed + " lolos, " + failed + " gagal");
        if (failed > 0) System.exit(1);
    }


    /** v3.3: cookie redirect + sanitasi nama file unduhan. */
    private static void downloaderTests() {
        // Cookie hanya ke host asal.
        check(!Downloader.shouldStripCookie("muse.ai", "muse.ai"),
                "cookie host sama dipertahankan");
        check(!Downloader.shouldStripCookie("MUSE.ai", "muse.ai"),
                "cookie host sama beda kapital dipertahankan");
        check(Downloader.shouldStripCookie("muse.ai", "cdn.contoh.net"),
                "cookie host beda dibuang");
        check(Downloader.shouldStripCookie("muse.ai", "sub.muse.ai"),
                "cookie subdomain dibuang");
        check(Downloader.shouldStripCookie(null, "muse.ai"),
                "cookie asal null dibuang");

        // Redirect relatif + absolut.
        try {
            check("https://muse.ai/files/abc?x=1".equals(Downloader.resolveRedirect(
                    Downloader.parseHttpUri("https://muse.ai/library/files"),
                    "/files/abc?x=1").toString()), "redirect relatif root");
            check("https://cdn.contoh.net/f.zip".equals(Downloader.resolveRedirect(
                    Downloader.parseHttpUri("https://muse.ai/dl"),
                    "https://cdn.contoh.net/f.zip").toString()), "redirect absolut beda host");
            check("https://muse.ai/library/lain.md".equals(Downloader.resolveRedirect(
                    Downloader.parseHttpUri("https://muse.ai/library/files"),
                    "lain.md").toString()), "redirect relatif sibling");
        } catch (Exception e) {
            check(false, "redirect exception: " + e.getMessage());
        }

        // Nama file: Content-Disposition menang, lalu URL, lalu mime.
        check("laporan.pdf".equals(Downloader.fileNameFrom(
                "attachment; filename=\"laporan.pdf\"",
                "https://muse.ai/dl/xyz", "application/pdf")), "nama dari disposition");
        check("catatan akhir.md".equals(Downloader.fileNameFrom(
                "attachment; filename*=UTF-8''catatan%20akhir.md",
                "https://muse.ai/dl/xyz", null)), "nama dari filename* RFC5987");
        check("video hasil.mp4".equals(Downloader.fileNameFrom(null,
                "https://muse.ai/files/video%20hasil.mp4?token=abc", "video/mp4")),
                "nama dari URL ter-decode");
        check("unduhan.pdf".equals(Downloader.fileNameFrom(null,
                "https://muse.ai/dl/", "application/pdf")), "nama fallback mime");

        // Sanitasi: path traversal, karakter terlarang, titik depan, panjang.
        check("passwd".equals(Downloader.sanitizeFileName("../../etc/passwd")),
                "sanitasi traversal unix");
        check("jahat.exe".equals(Downloader.sanitizeFileName("..\\..\\jahat.exe")),
                "sanitasi traversal windows");
        check("a_b_c.txt".equals(Downloader.sanitizeFileName("a<b>c.txt")),
                "sanitasi karakter terlarang");
        check("tersembunyi".equals(Downloader.sanitizeFileName("...tersembunyi")),
                "sanitasi titik depan");
        check("unduhan".equals(Downloader.sanitizeFileName("///")),
                "sanitasi kosong jadi unduhan");
        String longName = Downloader.sanitizeFileName(
                "x".repeat(200) + ".md");
        check(longName.length() == 120 && longName.endsWith(".md"),
                "sanitasi panjang maks 120 + ekstensi utuh");
    }

    private static void check(boolean cond, String label) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.out.println("GAGAL: " + label);
        }
    }

    private static void batchTests() {
        java.util.Set<String> existing = new java.util.HashSet<>();
        existing.add(BatchImport.dedupeKey("gateway.contoh.net", 8080, "userSintetis"));

        String text = String.join("\n",
                "userSintetis:passSintetis@gateway.contoh.net:8080",   // duplikat akun lama
                "userSintetis:passSintetis@gateway.contoh.net:1080",   // valid socks5
                "",                                                      // kosong
                "https://tokenSintetis.sub.bringyour.example:7149",     // valid https
                "baris rusak total",                                     // error baris 5
                "userSintetis:passSintetis@gateway.contoh.net:1080",   // duplikat sesama batch
                "proxy.contoh.net:3128:userLain:passLain",              // valid http
                "   ");                                                  // kosong
        BatchImport.BatchResult r = BatchImport.parseBatch(text, existing);
        check(r.valid.size() == 3, "batch valid=3, dapat " + r.valid.size());
        check(r.duplicates == 2, "batch duplikat=2, dapat " + r.duplicates);
        check(r.blankLines == 2, "batch kosong=2, dapat " + r.blankLines);
        check(r.errors.size() == 1 && r.errors.get(0).startsWith("Baris 5:"),
                "batch error baris 5: " + r.errors);
        check(!r.errors.toString().contains("passSintetis"),
                "error batch tidak mengutip password");
        if (r.valid.size() == 3) {
            check("socks5".equals(r.valid.get(0).type), "batch[0] socks5");
            check("https".equals(r.valid.get(1).type), "batch[1] https");
            check("http".equals(r.valid.get(2).type)
                    && "userLain".equals(r.valid.get(2).username), "batch[2] http userLain");
        }

        // teks kosong / null aman
        check(BatchImport.parseBatch("", null).valid.isEmpty(), "batch kosong");
        check(BatchImport.parseBatch(null, null).valid.isEmpty(), "batch null");

        // penomoran akun otomatis lanjut dari yang terbesar
        check(BatchImport.nextAccountNumber(java.util.Arrays.asList("tes")) == 1,
                "nomor mulai 1");
        check(BatchImport.nextAccountNumber(
                java.util.Arrays.asList("tes", "Akun 1", "Akun 3", "Akun salinan")) == 4,
                "nomor lanjut 4");
        check(BatchImport.nextAccountNumber(null) == 1, "nomor null -> 1");
    }

    private static void expect(String input, String type, String host, int port,
                               String user, String pass) {
        try {
            ProxyParser.Result r = ProxyParser.parse(input);
            boolean ok = r.type.equals(type) && r.host.equals(host) && r.port == port
                    && r.username.equals(user) && r.password.equals(pass)
                    && r.note != null && !r.note.isEmpty();
            if (ok) {
                passed++;
            } else {
                failed++;
                System.out.println("GAGAL parse: " + input + " -> " + r.summary()
                        + " user=" + r.username);
            }
        } catch (Exception e) {
            failed++;
            System.out.println("GAGAL parse (exception): " + input + " -> " + e.getMessage());
        }
    }

    private static void expectError(String input) {
        try {
            ProxyParser.Result r = ProxyParser.parse(input);
            failed++;
            System.out.println("GAGAL error-case: \"" + input + "\" malah terparse jadi " + r.summary());
        } catch (IllegalArgumentException e) {
            passed++;
        }
    }
}
