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

        // --- perbandingan versi update (v3) ---
        check(UpdateChecker.compareVersions("3.1", "3.0") > 0, "3.1 > 3.0");
        check(UpdateChecker.compareVersions("v3.0", "3.0") == 0, "v3.0 == 3.0");
        check(UpdateChecker.compareVersions("3.10", "3.2") > 0, "3.10 > 3.2");
        check(UpdateChecker.compareVersions("2.9", "3.0") < 0, "2.9 < 3.0");
        check(UpdateChecker.compareVersions("4", "3.9.9") > 0, "4 > 3.9.9");

        System.out.println("ProxyParserTest: " + passed + " lolos, " + failed + " gagal");
        if (failed > 0) System.exit(1);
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
