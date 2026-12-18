# Muse Manager — buatan sendiri (v3)

Aplikasi Android untuk mengelola banyak akun muse.ai dalam satu tempat:
sesi WebView terpisah per akun, proxy (HTTP/HTTPS/SOCKS5, boleh pakai
username/password) terpisah per akun.

Dibangun dari nol 18 Des 2026 atas persetujuan user ("APK WebView buatan
kita, source dipegang kita") untuk ngetes akses video Muse pakai akun
buangan lewat proxy. Tidak memakai kode dari aplikasi pihak ketiga mana pun.

## Fitur

- Daftar akun: tambah / edit / hapus. Isi: nama, jenis proxy
  (tanpa proxy / HTTP / HTTPS / SOCKS5), host, port, username, password.
  Tidak ada akun/kredensial bawaan — semua diisi sendiri oleh pengguna.
- **Tempel proxy**: di form akun ada kolom tempel satu baris + tombol
  "Isi dari Tempelan". Format yang diterima: `user:pass@host:port`,
  `scheme://user:pass@host:port`, `scheme://host:port` (termasuk proxy
  HTTPS token-di-hostname model URnetwork, tanpa username/password),
  `host:port:user:pass`, dan `host:port`. Username/password di-URL-decode.
  Tanpa skema, jenis ditebak dari port (1080 → SOCKS5;
  8080/3128/8888 → HTTP; port lain → HTTP) — tebakan ditampilkan di
  form dan bisa diubah manual sebelum Simpan. Tempelan dibersihkan
  dari layar setelah terisi dan tidak pernah di-log.
- Proxy HTTPS: tanpa username/password langsung jadi aturan `https://`
  di ProxyController; yang ber-auth lewat jembatan lokal dengan TLS ke
  upstream (verifikasi hostname) + Proxy-Authorization.
- Tap "Buka Muse": proxy akun dipasang dulu (ProxyController), baru
  https://muse.ai dimuat di WebView.
- Proxy ber-auth: WebView diarahkan ke jembatan proxy lokal
  (127.0.0.1 port acak, `LocalProxyBridge`) yang meneruskan ke upstream
  HTTP/HTTPS/SOCKS5 sambil menyisipkan kredensial, karena ProxyController
  Android tidak mendukung username/password.
- Fail-closed: kalau proxy gagal / WebView tidak mendukung proxy
  override, halaman tidak dimuat dan error ditampilkan. Tidak pernah
  diam-diam pindah ke koneksi langsung.
- Sesi terpisah: WebView multi-profile per akun bila didukung perangkat.
  Bila tidak didukung, ada peringatan terlihat dan cookie/storage
  dibersihkan tiap ganti akun (login ulang tiap pindah).
- Bar atas: nama akun, status proxy/URL, tombol Cek IP, Reload, Home,
  kembali ke daftar akun. Tombol Back mengikuti riwayat WebView.
- **Impor Proxy Massal** (v3): tempel banyak baris proxy sekaligus,
  pratinjau jumlah valid/duplikat/error per baris (isi baris tidak
  dikutip, password tidak ditampilkan), lalu tiap baris valid jadi satu
  akun bernama Akun 1, Akun 2, … lanjut dari nomor terbesar yang ada.
  Duplikat persis (host:port + username sama) dilewati.
- **Duplikat akun** (v3): salin pengaturan proxy ke akun baru dengan
  sesi login baru. **Hapus Sesi** (v3): hapus cookie/storage profil
  akun itu saja (multi-profile); bila perangkat tidak mendukung
  multi-profile, ada peringatan dan semua sesi terhapus.
- Upload file di chat muse.ai (v3): pemilih file sistem, termasuk
  pilih banyak file bila diminta halaman.
- Download dari WebView (v3): disimpan ke folder Downloads publik via
  DownloadManager (cookie + User-Agent ikut dikirim), toast saat mulai/
  selesai/gagal. Tanpa izin penyimpanan tambahan.
- Cek IP + negara (v3): mengambil https://api.ipify.org?format=json
  lalu negara dari ip-api.com, keduanya lewat proxy akun yang sama
  (HTTP CONNECT / TLS+CONNECT untuk HTTPS / handshake SOCKS5, semuanya
  manual supaya auth pasti jalan). Hasilnya gaya
  "IP: 1.2.3.4 • Negara: United States (US)". Pakai ini sebelum login
  buat memastikan proxy hidup dan IP-nya benar. Lookup negara gagal
  tidak menggagalkan cek IP.
- **Update in-app** (v3): tombol "Cek Update" di daftar akun + cek
  otomatis diam-diam maksimal sekali sehari saat aplikasi dibuka.
  Sumbernya GitHub Releases repo resmi
  `sitimas9/muse-manager` (lihat bagian GitHub & update).
- Rotasi layar tidak menghilangkan WebView (configChanges ditangani).
- Edge-to-edge (targetSdk 35): padding inset status bar/navigation bar
  diterapkan di semua layar, toolbar WebView dua baris dengan tombol
  min. 48dp supaya tidak tertutup jam/baterai dan lega ditap.

## Yang TIDAK ada

- Izin cuma tiga: `INTERNET`, `ACCESS_NETWORK_STATE`, dan
  `REQUEST_INSTALL_PACKAGES` (khusus fitur update in-app; Android tetap
  mewajibkan pengguna menyalakan "Izinkan dari sumber ini" manual).
- Tanpa telemetri, tanpa analytics, tanpa iklan, tanpa JS bridge.
- Endpoint eksternal cuma muse.ai, api.ipify.org + ip-api.com
  (cek IP/negara), dan api.github.com (cek update).
- Tanpa auto-approve, tanpa computer-use, tanpa sync ke server mana pun.

## Catatan keamanan

- Data akun termasuk password proxy tersimpan **plaintext** di
  SharedPreferences (sandbox aplikasi). Aplikasi lain tidak bisa
  membacanya di HP tanpa root, tapi tidak terenkripsi. Jangan root HP
  sembarangan, jangan bagikan file backup aplikasi.
- APK ditandatangani kunci debug lokal (`debug.keystore`, di workspace
  ini saja, jangan dipublikasikan). Update berikutnya harus pakai kunci
  yang sama supaya bisa menimpa versi lama.
- Login multi-akun + proxy bisa saja melanggar Ketentuan Layanan
  muse.ai. Risiko akun ditanggung pengguna. Tes pertama wajib akun
  buangan, jangan akun utama.

## Build

Prasyarat: JDK 17, curl, unzip, zip. Lalu:

```bash
./build.sh
```

Pipeline manual (tanpa Gradle): aapt2 → javac → d8 → zipalign → apksigner.
Semua unduhan dipin versinya ke folder `tools/`:

| Komponen | Versi |
| --- | --- |
| Android platform | android-35 (`platform-35_r02.zip`) |
| Android build-tools | 35.0.0 (`build-tools_r35_linux.zip`) |
| androidx.webkit | 1.12.1 |
| androidx.core (dependensi webkit) | 1.1.0 |
| androidx.annotation | 1.8.1 |
| androidx.annotation-experimental | 1.4.1 |

Package `id.lizaa.musemanager`, version 3.1 (versionCode 4),
minSdk 26, targetSdk 35. Hasil: `muse-manager-ours-v3.apk`.
Build menjalankan tes parser proxy + impor massal + perbandingan versi
dulu (`test/…/ProxyParserTest.java`, semua kredensial sintetis);
build berhenti bila ada tes gagal.

### Build dari source (buat yang clone repo ini)

`./build.sh` cukup: JDK 17 + curl/unzip/zip, sisanya diunduh versi
terpin ke `tools/` (folder itu di-gitignore, tidak ikut repo).
`debug.keystore` juga di-gitignore dan **tidak pernah dipublikasikan**:
bila belum ada, build.sh membuat keystore debug baru di mesin kamu.
Konsekuensinya, APK hasil build sendiri ditandatangani kunci kamu
sendiri — Android hanya mengizinkan install menimpa (update) bila
kuncinya sama, jadi APK build-sendiri tidak bisa menimpa APK rilis
resmi dan sebaliknya; uninstall dulu bila pindah jalur.

## GitHub & update

Source + APK rilis resmi: https://github.com/sitimas9/muse-manager
(rilis di tab Releases, tag gaya `v3.1`, aset `.apk`).

Fitur update in-app mengecek
`https://api.github.com/repos/sitimas9/muse-manager/releases/latest`
secara **langsung** (tidak lewat proxy akun) dan tidak mengirim data
akun/proxy apa pun. Bila `tag_name` lebih baru dari versi terpasang,
muncul dialog berisi cuplikan catatan rilis; "Download & Install"
mengunduh aset `.apk` ke cache aplikasi (ukuran diverifikasi bila
GitHub menyediakannya), lalu membuka installer paket Android lewat
FileProvider. Izin `REQUEST_INSTALL_PACKAGES` dipakai di sini;
pengguna tetap harus menyalakan "Izinkan dari sumber ini" manual di
pengaturan Android, aplikasi memandu ke sana bila belum. Cek otomatis
jalan diam-diam maksimal sekali sehari dan gagal diam-diam bila
offline — tidak ada nagging.

## Cara tes di HP

1. Install `muse-manager-ours-v3.apk` (izinkan install dari sumber ini;
   menimpa versi sebelumnya, data akun lama tetap).
2. Buka aplikasi → **+ Tambah Akun** → nama mis. "Buangan 1" →
   tempel satu baris proxy kamu di kolom **Tempel proxy** →
   **Isi dari Tempelan** → periksa jenis/host/port hasil isian
   (tanpa skema: port 1080 terbaca SOCKS5, 8080 terbaca HTTP;
   URL `https://…:7149` terbaca HTTPS tanpa username/password) → Simpan.
3. Di kartu akun, tap **Cek IP**. Pastikan hasilnya gaya
   "IP: … • Negara: United States (US)" sesuai negara proxy, bukan
   Indonesia. Kalau gagal, perbaiki proxy dulu, jangan lanjut login.
4. Tap **Buka Muse** → tunggu muse.ai termuat → login pakai **akun
   buangan** (bukan akun utama).
5. Prompt bahasa Inggris, minta video pendek, mis.:
   "Generate a 5-second video of a cat waving at the camera."
6. Catat hasil/error persisnya. Kalau berhasil, tes klaim permanen:
   buat akun kedua tanpa proxy (atau edit akun yang sama jadi tanpa
   proxy), login akun buangan yang sama, minta video lagi.

## Belum teruji (butuh HP asli)

- Login muse.ai beneran di WebView ini.
- Dukungan multi-profile di Android System WebView HP pengguna.
- Proxy ber-auth lewat WebView (jembatan lokal) di jaringan nyata.
  Logika jembatannya terkompilasi dan direview, tapi relay jaringan
  tidak bisa dites di VM pembangunan (koneksi TCP lokal dibatasi).
- Aturan proxy `https://` di ProxyController WebView (proxy HTTPS
  tanpa auth model URnetwork) — dukungan skemanya tergantung versi
  Android System WebView di HP.
- Terowongan URnetwork dan auth SOCKS5 lewat jembatan di jaringan nyata.
- v3 di HP asli: impor massal, negara di Cek IP (ip-api lewat proxy),
  upload file, download ke folder Downloads, duplikat/hapus sesi, dan
  alur update in-app (repo GitHub harus sudah ada rilis lebih baru
  dari 3.1 buat ngetes dialog download/install-nya).
