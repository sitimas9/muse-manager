# Muse Manager 3.12.1 Preview

Aplikasi Android untuk membuka [muse.ai](https://muse.ai) lewat WebView. Versi uji ini memakai source v3.11 dan bisa dipasang berdampingan dengan Muse Manager yang sudah ada.

| | Versi uji | Versi utama |
| --- | --- | --- |
| Nama di perangkat | Muse Manager Uji | Muse Manager |
| ID aplikasi | `id.lizaa.musemanager.preview` | `id.lizaa.musemanager` |
| Penandatanganan | Kunci lokal `preview.keystore` | Kunci rilis sebelumnya |
| Akun dan sesi | Mulai kosong | Tetap di aplikasi utama |

Versi uji tidak menyalin daftar akun, cookie, atau pengaturan aplikasi utama.
Cek rilis di menu **Info** hanya menampilkan informasi versi dari GitHub.
Pemeriksaan otomatis dan instalasi pembaruan utama dinonaktifkan untuk versi uji.
Untuk menghapus versi uji, pilih **Muse Manager Uji** di pengaturan aplikasi Android.
File yang sudah disimpan di folder Downloads publik dapat tetap ada.

## Patch privasi 3.12.1

- Versi ini dapat memperbarui 3.12 Preview bila ditandatangani dengan kunci uji yang sama. Daftar akun lama di penyimpanan versi uji dimigrasikan saat aplikasi dibuka. Jangan hapus data aplikasi bila kunci tidak tersedia.
- Daftar akun termasuk kata sandi proxy dienkripsi dengan AES-GCM. Kunci dibuat di [Android Keystore](https://developer.android.com/privacy-and-security/keystore). Jika data atau kunci tidak dapat dibaca, penyimpanan diblokir untuk mencegah penimpaan.
- Formulir akun dan impor mengaktifkan [FLAG_SECURE](https://developer.android.com/security/fraud-prevention/activities), menonaktifkan autofill formulir, dan meminta keyboard agar tidak mempelajari isian. Perilaku aktual bergantung pada Android dan keyboard.
- Pemilih file terikat pada halaman dan akun yang membukanya. Setelah navigasi, pilih ulang file di halaman tujuan. File tidak disuntikkan ulang secara otomatis.
- Cek IP dan Tes Kebocoran meminta pilihan layanan sebelum membuat koneksi. Panel membedakan status skrip di halaman dari hasil pengukuran jaringan.

## Perubahan

- Tampilan terang dengan avatar baru, tombol utama biru, dan kartu akun yang lebih ringkas.
- Formulir menampilkan kolom proxy manual saat jenis proxy dipilih. Mode desktop, keyboard, unduhan, dan privasi ada di **Pengaturan lanjutan**.
- Tombol Kembali di formulir dan impor membuka daftar akun. Setelah isi impor diubah, pengguna perlu memeriksa pratinjau baru sebelum membuat akun.
- Kartu akun menyembunyikan host yang mungkin berisi token. Mengganti konfigurasi proxy menghapus hasil cek IP lama.
- Toolbar WebView menyediakan tombol kembali, upload, muat ulang, dan menu ⋮ untuk beranda, Cek IP, mouse, keyboard, dan opsi lain.
- Pemilihan profil dan pengaturan koneksi selesai sebelum halaman dibuka. Pada WebView tanpa dukungan multiprofil, aplikasi menunggu penghapusan cookie sebelum memuat halaman baru.
- Unduhan mengambil cookie dari profil aktif. Cookie hanya disertakan pada URL HTTPS awal. Pengalihan tidak mewarisi cookie. Unduhan melalui HTTP diblokir dari WebView.
- Dukungan inset sistem untuk Android 8–10 dan penyesuaian toolbar untuk layar kecil.

## Cara mencoba

1. Instal **Muse-Manager-v3.12.1-preview.apk**. Pastikan aplikasi baru tampil sebagai **Muse Manager Uji**.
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
- Aplikasi meminta izin internet dan status jaringan. Tidak ada izin memasang APK di versi uji.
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

Pengujian perangkat fisik masih diperlukan untuk login, sesi antarprofil, jaringan proxy asli, pemilih file sistem, transfer file ke dan dari Muse, serta perilaku keyboard.
