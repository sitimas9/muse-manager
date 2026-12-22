# Muse Manager 3.15 Preview

Aplikasi Android untuk membuka [muse.ai](https://muse.ai) lewat WebView. Versi uji ini memakai source v3.11 dan bisa dipasang berdampingan dengan Muse Manager yang sudah ada.

| | Versi uji | Versi utama |
| --- | --- | --- |
| Nama di perangkat | Muse Manager Uji | Muse Manager |
| ID aplikasi | `id.lizaa.musemanager.preview` | `id.lizaa.musemanager` |
| Penandatanganan | Kunci lokal `preview.keystore` | Kunci rilis sebelumnya |
| Akun dan sesi | Mulai kosong | Tetap di aplikasi utama |

Versi uji tidak menyalin daftar akun, cookie, atau pengaturan aplikasi utama.
Jika versi uji 3.12, 3.12.1, atau 3.13 sudah terpasang, buka APK baru dengan kunci uji yang sama lalu pilih **Update** di Android. Biarkan aplikasi lama terpasang agar data versi uji tetap ada. Buat cadangan akun terlebih dahulu bila diperlukan.
Untuk menghapus versi uji, pilih **Muse Manager Uji** di pengaturan aplikasi Android.
File yang sudah disimpan di folder Downloads publik dapat tetap ada.

## Pembaruan mulai 3.14

- Buka **Info → Pilih APK** untuk memilih APK versi uji yang lebih baru dari penyimpanan. Ekstrak ZIP terlebih dahulu.
- **Info → Cek pembaruan** memeriksa `preview.json` di branch `preview-updates` pada [sitimas9/muse-manager](https://github.com/sitimas9/muse-manager). Fungsi unduhan memerlukan kanal yang sudah diterbitkan. Bila belum tersedia, gunakan file lokal. Pengecekan hanya berjalan saat diminta, melalui koneksi perangkat ke GitHub di luar pengaturan proxy akun.
- Aplikasi memeriksa ID paket, kenaikan kode versi, nama versi preview, dukungan Android serta kecocokan sertifikat. Untuk file dari GitHub, ukuran dan SHA-256 juga harus cocok. Kedua jalur dibatasi 32 MiB. Aplikasi memeriksa kembali file sebelum membukanya melalui pemasang Android.
- Android dapat meminta izin **Instal aplikasi yang tidak dikenal** untuk Muse Manager Uji. Periksa nama aplikasi dan setujui pemasangan. Izin bisa dicabut kembali. Tidak ada pemasangan otomatis saat membuka aplikasi.

## Fitur dan perbaikan 3.15

Jika sudah memakai 3.14 Preview, buka **Info → Cek pembaruan → Unduh**, lalu setujui pemasangan di Android.

- **Tampilan** ada di menu ⋮ di daftar akun. Pilih Ikuti sistem, Terang, Gelap atau Hitam AMOLED. Tersedia empat warna aksen. Simpan draf penting sebelum mengganti tema karena aplikasi akan membuka ulang daftar. Situs yang dibuka mengatur tampilannya sendiri.
- **Mouse** mengarahkan gerakan gulir ke posisi kursor. Letakkan kursor di panel yang ingin digulir, lalu usap tepi kanan atau gunakan dua jari. Penanda kecil hanya terlihat saat mengusap tepi kanan. Matikan penanda lewat **Tampilan** bila tidak dibutuhkan. Halaman dan sesi komputer jarak jauh masih bisa menangani gerakan secara berbeda.
- **Mode desktop** memakai lebar 1.280 piksel CSS di halaman Muse dan memuat ulang halaman. Mode seluler mengikuti lebar perangkat. Pengaturan disimpan per akun. Tampilan komputer jarak jauh di dalam Muse bisa memiliki resolusi sendiri.
- **Kunci keyboard** berlaku per akun. Mengaktifkan mouse tidak mengubah kunci atau memaksa keyboard menutup. Pilih **Tampilkan keyboard** untuk membuka kunci dan fokus ke kolom isian jika tersedia.
- **Upload file** di menu dan tombol ↑ membuka pemilih yang sama. Berkas dengan total lebih dari 60 MiB perlu dipilih ulang melalui pemilih halaman Muse.

## Fitur baru 3.14

- **Agent Hub** merangkum jumlah akun, favorit, proxy dan grup. Gunakan ⋮ di kartu → **Grup dan peran** untuk mengelompokkan akun atau memilih grup yang ada. Nama grup dan peran hanya label lokal. Pilih grup di Agent Hub untuk memfilter daftar. **Konek Muse** membuka undangan di akun yang dipilih.
- **Broadcast** membuat antrean lokal. Pilih grup dan penerima, tulis prompt, tinjau lalu mulai. Buka percakapan yang tepat di tiap akun, ketuk **Isi draf**, periksa isi, lalu **Kirim** dan konfirmasi. Bila editor atau tombol tidak bisa dikenali, lanjutkan langsung di halaman Muse. Periksa hasilnya sebelum **Lanjut → Sudah dikirim** atau **Lewati**. **Stop** menghentikan antrean dan membiarkan halaman sekarang terbuka. Draf yang sudah diisikan dapat tersimpan di Muse.
- **Template favorit** menyimpan hingga 30 prompt terenkripsi di perangkat. Batas satu prompt 8.000 karakter. Template tidak ikut cadangan akun. **Riwayat Broadcast** menyimpan hingga 20 ringkasan sesi tanpa isi prompt. Hitungan terkirim mengikuti konfirmasi pengguna, tanpa verifikasi penerimaan dari server.
- **Smart Background** opsional di menu ⋮ menyimpan hingga dua halaman selama lima menit agar perpindahan akun lebih cepat. Hanya halaman Muse berkoneksi langsung pada WebView dengan profil terpisah yang memenuhi syarat. Aplikasi menjeda WebView dan memblokir muatan jaringan baru pada halaman tersimpan. Halaman dapat ditutup saat memori menipis, memakai proxy, mengunci aplikasi atau membuka undangan, panggilan dan Broadcast. Simpan draf penting sebelum berpindah.
- **Proxy Manager** menampilkan akun, label koneksi dan hasil uji terakhir selama sesi. Pada formulir akun pilih **Uji proxy** sebelum menyimpan. Pilih ipify atau Country.is. Waktu respons di bawah satu detik berwarna hijau, satu hingga kurang dari tiga detik berwarna kuning, tiga detik atau lebih dan kegagalan berwarna merah. Waktu ini juga mencakup koneksi ke layanan tes.
- **Kamera dan mikrofon** memerlukan persetujuan saat diminta oleh halaman Muse yang aktif. Permintaan dari domain lain atau selama Broadcast ditolak. Untuk panggilan WebRTC, pilih ⋮ → **Mode panggilan** pada akun dengan koneksi langsung. Mengubah mode memuat ulang halaman. WebRTC bisa memperlihatkan IP perangkat. Halaman yang menggunakan media atau mode panggilan ditutup saat aplikasi masuk latar belakang. Ketersediaan panggilan bergantung pada Muse dan WebView.

## Fitur 3.13

- **Pindah akun** dengan mengetuk nama akun di toolbar Muse. Simpan draf dulu karena halaman sebelumnya bisa ditutup. Profil dan rute untuk akun tujuan disiapkan sebelum halaman dimuat.
- **Favorit dan pencarian** tersedia di daftar akun. Pilih ⋮ di kartu lalu **Jadikan favorit**. Filter bintang hanya menampilkan favorit. Pencarian mencakup nama akun, grup, peran, dan label proxy.
- **Cek IP** memperlihatkan hasil pemeriksaan terakhir selama sesi ini. Waktu dalam ms mencakup seluruh permintaan HTTPS ke layanan pilihan, termasuk koneksi proxy jika dipakai. Pemeriksaan hanya berjalan atas permintaan.
- **Konek Muse** ada di menu ⋮ aplikasi, kartu, dan halaman Muse. Pilih akun dan tempel tautan HTTPS lengkap dari muse.ai atau www.muse.ai dengan bagian #. Pastikan tautan berasal dari orang yang dikenal. Buka dan periksa identitas serta izin langsung di [Muse Network](https://muse.ai/blog/how-we-built-muse-network). Aplikasi hanya membuka undangan. Aplikasi tidak menyimpan tautan dalam daftar atau cadangan. Riwayat halaman WebView dan clipboard tetap perlu dijaga.
- **Kunci privasi** bisa diaktifkan di menu ⋮ aplikasi. Android memeriksa [biometrik atau kunci layar](https://developer.android.com/identity/sign-in/biometric-auth) saat mengaktifkan, menonaktifkan, membuka kembali aplikasi dan kembali dari latar belakang. Pada Android 8 gunakan kunci layar. Kunci ini membatasi akses tampilan. Matikan fitur ini sebelum menghapus kunci layar perangkat.
- **Cadangan terenkripsi** dibuat melalui menu ⋮ dengan kata sandi minimal 12 karakter. Pilih lokasi tepercaya di pemilih dokumen Android. Berkas .mmb mencakup pengaturan dan kredensial proxy. Cookie, sesi login, riwayat IP dan unduhan tidak ikut. Simpan kata sandi sendiri. Tidak tersedia pemulihan kata sandi.
- **Pulihkan cadangan** akan meminta konfirmasi jumlah akun. Kombinasi nama akun, jenis proxy, host, port dan nama pengguna yang sama dianggap duplikat. Profil baru selalu mendapat ID baru dan perlu login lagi. Batas berkas 8 MiB atau 5.000 akun. Format MMB1 menggunakan AES-256-GCM dan PBKDF2-HMAC-SHA256 dengan 600.000 iterasi serta salt acak per ekspor.
- **Unduhan** menampilkan progres, tombol batal, dan riwayat 20 unduhan dalam sesi ini. Hingga tiga transfer dapat berjalan bersamaan. Menutup panel membiarkan transfer berjalan. Menutup aplikasi atau membuat ulang Activity dapat menghentikan transfer. Unduhan blob membutuhkan halaman asal tetap terbuka. Membersihkan riwayat tidak menghapus file.
- **Tema gelap** secara default mengikuti sistem untuk antarmuka pengelola. Halaman Muse mengendalikan tampilannya sendiri.

Daftar mendaur ulang kartu yang terlihat. Pembacaan akun, enkripsi, dan penulisan diurutkan di latar belakang. Aplikasi menyiapkan mesin WebView setelah daftar tampil tanpa membuka situs. Upload melalui toolbar membaca satu potongan 256 KiB setiap kali. Jika total melebihi 60 MiB, gunakan pemilih file halaman.

## Perlindungan data dari 3.12.1

- Versi ini dapat memperbarui 3.12, 3.12.1, 3.13 atau 3.14 Preview bila ditandatangani dengan kunci uji yang sama. Daftar akun lama di penyimpanan versi uji dimigrasikan saat aplikasi dibuka. Jangan hapus data aplikasi bila kunci tidak tersedia.
- Daftar akun termasuk kata sandi proxy dienkripsi dengan AES-GCM. Kunci dibuat di [Android Keystore](https://developer.android.com/privacy-and-security/keystore). Jika data atau kunci tidak dapat dibaca, penyimpanan diblokir untuk mencegah penimpaan.
- Formulir akun dan impor mengaktifkan [FLAG_SECURE](https://developer.android.com/security/fraud-prevention/activities), menonaktifkan autofill formulir, dan meminta keyboard agar tidak mempelajari isian. Perilaku aktual bergantung pada Android dan keyboard.
- Pemilih file terikat pada halaman dan akun yang membukanya. Setelah navigasi, pilih ulang file di halaman tujuan. File tidak disuntikkan ulang secara otomatis.
- Cek IP dan Tes Kebocoran meminta pilihan layanan sebelum membuat koneksi. Panel membedakan status skrip di halaman dari hasil pengukuran jaringan.

## Perubahan

- Tampilan dengan avatar baru, tombol utama biru, dan kartu akun yang lebih ringkas.
- Formulir menampilkan kolom proxy manual saat jenis proxy dipilih. Mode desktop, keyboard, unduhan, dan privasi ada di **Pengaturan lanjutan**.
- Tombol Kembali di formulir dan impor membuka daftar akun. Setelah isi impor diubah, pengguna perlu memeriksa pratinjau baru sebelum membuat akun.
- Kartu akun menyembunyikan host yang mungkin berisi token. Mengganti konfigurasi proxy menghapus hasil cek IP lama.
- Toolbar WebView menyediakan tombol kembali, upload, muat ulang, dan menu ⋮ untuk beranda, Cek IP, mouse, keyboard, dan opsi lain.
- Pemilihan profil dan pengaturan koneksi selesai sebelum halaman dibuka. Pada WebView tanpa dukungan multiprofil, aplikasi menunggu penghapusan cookie sebelum memuat halaman baru.
- Unduhan mengambil cookie dari profil aktif. Cookie hanya disertakan pada URL HTTPS awal. Pengalihan tidak mewarisi cookie. Unduhan melalui HTTP diblokir dari WebView.
- Dukungan inset sistem untuk Android 8–10 dan penyesuaian toolbar untuk layar kecil.

## Cara mencoba

1. Instal **Muse-Manager-v3.15-preview.apk**. Pastikan aplikasi baru tampil sebagai **Muse Manager Uji**.
2. Ketuk **Tambah akun**, isi nama, lalu pilih koneksi langsung atau atur proxy. Gunakan data uji.
3. Jika menempel proxy, ketuk **Isi dari Tempelan**, periksa hasilnya, lalu simpan.
4. Untuk beberapa akun sekaligus, pilih **Impor proxy**. Tempel satu proxy per baris, ketuk **Pratinjau**, lalu tinjau duplikat dan kesalahan sebelum menyimpan.
5. Coba **Cek IP**, kemudian **Buka Muse**. Jika WebView tidak mendukung profil terpisah, pengguna mungkin perlu login lagi saat berganti akun.
6. Buka ⋮ di kartu akun untuk mengedit, menduplikasi, menghapus sesi, menjalankan tes kebocoran, atau menghapus akun. Menghapus akun dari daftar tidak otomatis menghapus profilnya. Hapus sesi terlebih dahulu bila perlu.

Format yang diterima mencakup `host:port`, `user:pass@host:port`, `host:port:user:pass`, dan URL dengan skema HTTP, HTTPS, atau SOCKS5. Contoh memakai data sintetis.

```text
http://proxy.example:8080
socks5://user:pass@server.example:1080
https://proxy.example:443
```

## Batasan dan privasi

- Enkripsi mencakup daftar akun lokal. Cookie WebView, clipboard, dan file unduhan berada di luar perlindungan ini. Gunakan data sintetis untuk pengujian.
- Aplikasi meminta izin internet, status jaringan dan penggunaan autentikasi biometrik. Kamera, mikrofon dan izin memasang pembaruan digunakan sesuai permintaan.
- Pilih **IP saja** untuk ipify atau **IP dan negara** untuk [Country.is](https://country.is/). Hanya layanan pilihan yang melihat IP koneksi akun. Keduanya memakai HTTPS dan tidak menerima cookie Muse. Proxy HTTP dan SOCKS5 biasa tidak mengenkripsi autentikasi antara perangkat dan server proxy.
- Jika memilih unduhan langsung, server tujuan dapat melihat alamat IP koneksi langsung. Unduhan file biasa dan file blob/data memakai jalur berbeda.
- Tes kebocoran dan pengaturan halaman tidak menjamin anonimitas. Dukungan fitur bergantung pada perangkat dan versi Android System WebView.
- Aplikasi ini merupakan pengelola WebView independen. Gunakan sesuai ketentuan layanan dan hak akses akun.

## Build dan pengujian

Gunakan Linux x86-64 dengan JDK 17, Bash, curl, unzip, zip, dan sha256sum.
Skrip mengunduh SDK Android 35, build-tools 35.0.0, dan AndroidX ke `tools/`.
Versi Android minimum adalah 8.0 (API 26), target Android 15 (API 35).

```bash
./build.sh
```

Skrip menjalankan tes Java dan simulasi jaringan dalam memori sebelum mengemas APK.
Build pertama membuat `preview.keystore`. Simpan kunci ini secara privat untuk memperbarui pemasangan versi uji yang sama. APK, kunci, dan dependensi tidak masuk Git.

Tes UI opsional memerlukan hasil build di atas. Saat pertama dijalankan, skrip mengunduh dependensi Robolectric dan memeriksa SHA-256 pada `test/ui/dependencies.lock`.

```bash
./test/ui/run.sh
```

Tes menjalankan Activity dengan simulasi API 26 dan 35 serta menyimpan screenshot di `build/ui/screens/`. WebView simulasi tidak melakukan login ke Muse. Tes enkripsi menjalankan AES-GCM dengan kunci sementara di JVM. Integrasi Android Keystore tetap perlu diperiksa pada perangkat.

Tes integrasi lokal membutuhkan izin membuka socket TCP di 127.0.0.1. Tes ini memakai server tiruan lokal.

```bash
./test/loopback.sh
```

Pengujian perangkat fisik masih diperlukan untuk login, sesi antarprofil, jaringan proxy asli, pemilih file sistem, transfer file ke dan dari Muse, perilaku keyboard, kamera, mikrofon dan instalasi pembaruan.
