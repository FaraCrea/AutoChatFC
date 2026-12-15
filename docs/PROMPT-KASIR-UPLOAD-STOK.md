# Prompt untuk sesi kasir_app_v2 — Upload stok & harga ke GitHub untuk AutoChat FC

> Salin seluruh isi file ini ke sesi Claude yang dibuka di `D:\Claude\Kasir\kasir_app_v2`.
> Kontrak lengkap (format, aturan kode, enkripsi, vektor uji): `D:\Claude\AutoRespon\docs\KONTRAK-STOK-AUTOCHATFC.md`
> dan `D:\Claude\AutoRespon\docs\vektor-tes-ACF1.txt`. **Baca kontrak itu dulu — bila ada yang
> bertentangan dengan prompt ini, kontrak yang menang.**

## Aturan kerja
- Kerjakan HANYA di `D:\Claude\Kasir\kasir_app_v2`. Baca `CLAUDE.md` project ini dulu. Jangan sentuh project lain.
- Fitur ini **additive**: jangan ubah alur sinkron Firestore, penjualan, stok, atau skema DB yang sudah ada.
- Jangan pakai/ubah Firestore untuk fitur ini. Jalurnya: kasir → GitHub (repo publik) → AutoChat FC membaca URL raw tanpa token.
- Setelah selesai: audit 2x sesuai kebiasaan project, `flutter analyze` + tes yang ada tetap hijau, build.
  **JANGAN publish rilis sebelum user konfirmasi.**

## Tujuan
AutoChat FC (auto-balas chat Marketplace memakai AI) perlu tahu **ketersediaan (ready/kosong), harga jual,
dan kode produk** dari kasir. Kasir mengunggah snapshot JSON per cabang ke repo GitHub publik. Judul iklan
Marketplace diberi **kode produk (= barcode di kasir, mis. `K102`, `R401`)** di belakangnya, dan AutoChat FC
mencocokkan kode itu PERSIS untuk menemukan produknya. Modal (hargaBeli) dan angka stok TIDAK PERNAH ikut.

## Yang dibuat

### 1. Service unggah
Mis. `lib/core/stock_export/stock_export_service.dart`.
- Pakai klien/pola GitHub yang SUDAH ada: `lib/core/photo/github_photo_backup_service.dart` dan token di
  `lib/core/photo/github_local_settings.dart`. Jangan buat penyimpanan token baru.
- Tulis lewat GitHub Contents API: GET sha file (bila ada) → PUT base64.
- Susun data dari produk + varian lokal, memakai logika yang sama dengan penyusunan `ProductCatalogEntry`
  di `lib/core/sync/branch_sync_service.dart` (produk bervarian = 1 baris PER VARIAN; harga varian =
  `hargaJualOverride ?? hargaJual` induk).

### 2. Isi file (ringkas — rincian di kontrak)
```json
{"version":1,"updatedAt":"2026-10-19T10:30:00+07:00","branch":"Sleman",
 "items":[{"kode":"K102","nama":"Kursi Hidrolik","varian":"Hitam","harga":450000,"ready":true}]}
```
- `kode` = **barcode produk** apa adanya (null bila kosong). Semua varian satu produk membawa kode SAMA.
- `harga` = harga jual. `ready` = boolean (`stok > 0`; produk tanpa pelacakan stok = `true`; produk
  bervarian: dari stok VARIAN, bukan stok induk yang selalu 0).
- **DILARANG** ada: `hargaBeli`/modal, `minStok`, foto, data pelanggan, angka stok, atau barcode di field lain.
- Satu file per cabang (`branch` = nama cabang device ini).

### 3. Pengaturan di kasir
Bagian baru di layar Pengaturan, "Stok untuk AutoChat FC":
- Repo tujuan (`owner/repo`, publik, KHUSUS data stok — bukan repo rilis/backup).
- Nama file: acak panjang (`stok-` + 24 karakter acak), dibuat SEKALI dan disimpan; jangan nama yang mudah
  ditebak. Tampilkan **URL raw lengkap** (`https://raw.githubusercontent.com/<owner>/<repo>/main/<file>`)
  + tombol **Salin** (user menempelkannya ke AutoChat FC).
- Passphrase enkripsi (opsional). Kosong = JSON polos. Terisi = enkripsi sesuai kontrak bagian 3.
- Tombol **"Upload sekarang"** + status "Terakhir diunggah HH:mm, N produk" atau pesan error yang jelas.
- Toggle **"Upload otomatis"**: unggah saat data produk/stok berubah, dengan **jeda minimal 10 menit**
  antar upload (kumpulkan perubahan; JANGAN 1 commit per transaksi). Lewati bila isi (signature) sama dengan
  upload terakhir — pola `_lastCatalogSignature` di `branch_sync_service.dart` sudah ada.
- Upload otomatis hanya jalan bila toggle ON, token ada, dan online. Gagal/offline = diam, coba lagi nanti;
  tidak boleh mengganggu kasir/penjualan (timeout ketat seperti upload katalog yang sudah ada).

### 4. Enkripsi (opsional, tahap 2 boleh)
`ACF1.` + base64( salt16 ‖ iv12 ‖ ciphertext+tag ); PBKDF2WithHmacSHA256 150000 iterasi 256 bit;
AES-256-GCM tag 128 bit tanpa AAD. Salt/iv acak baru tiap enkripsi. Butuh paket AES-GCM + PBKDF2 di Dart
(mis. `cryptography`) — tambah dependensi hanya bila bagian ini dikerjakan. **Wajib lulus vektor uji**:
dekripsi `D:\Claude\AutoRespon\docs\vektor-tes-ACF1.txt` dengan passphrase `tes-passphrase-123` harus
menghasilkan JSON dengan 1 item `K102`; lalu enkripsi sendiri dan pastikan formatnya sama.
Versi polos (tanpa enkripsi) harus sudah jalan penuh lebih dulu.

## Kriteria selesai (acceptance)
1. Upload manual berhasil; file muncul di repo; `curl <url raw>` dari luar (tanpa token) bisa membacanya.
2. Hasil file lolos kontrak: grep file hasil → tidak ada `hargaBeli`, modal, `minStok`, `stok` angka, foto.
3. Produk bervarian = baris per varian dengan `kode` sama; barcode kosong → `kode` null.
4. Toggle otomatis: banyak transaksi dalam 10 menit = 1 upload, bukan banyak commit.
5. Fitur lain tidak berubah perilakunya; `flutter analyze` + tes yang ada hijau; ada tes untuk penyusun
   isi file (varian, ready, kode, tanpa modal).
6. Laporan akhir ke user: apa yang dibuat, URL raw yang harus ditempel di AutoChat FC, dan apa yang belum
   diverifikasi. Tunggu konfirmasi user sebelum publish.
