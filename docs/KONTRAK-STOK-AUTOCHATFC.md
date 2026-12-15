# Kontrak data Kasir ↔ AutoChat FC (stok, harga, kode produk)

Dokumen ini adalah acuan TUNGGAL agar app Kasir (`kasir_app_v2`) dan AutoChat FC (`D:\Claude\AutoRespon`)
cocok satu sama lain. Pelengkap: `PROMPT-KASIR-UPLOAD-STOK.md` (tugas untuk sesi kasir).
Kalau ada yang bertentangan, dokumen INI yang menang.

## 1. Gambaran alur (end-to-end)

```
KASIR (HP/PC toko)                  GITHUB (repo publik)               AUTOCHAT FC (HP admin)
 produk + varian + stok  ──upload──▶  stok-<acak>.json  ◀──baca (tanpa token)──  saat ada chat masuk
 (tombol manual / toggle                (opsional terenkripsi)
  otomatis, jeda ≥10 mnt)
```

Saat pelanggan mengirim chat ke iklan Marketplace:

1. Messenger memunculkan notifikasi. AutoChat FC membaca **judul notifikasi** (memuat judul iklan, mis.
   `Muhammad Iqbal to Muhammad · Kursi Hidrolik Kerja Minimalis K102`) dan **teks pesan**.
2. Rule yang sudah ada dicek DULU. Kalau ada rule yang cocok, rule yang menjawab (AI tidak dipakai).
3. Kalau tidak ada rule cocok (dan AI aktif untuk platform itu), AutoChat FC mengunduh file stok
   (disimpan di memori 5 menit), lalu **mencari kode produk di judul iklan**.
4. Produk yang kodenya cocok dikirim ke Gemini (nama, varian, harga, ready/kosong + info singkat),
   bersama data toko dari form. Gemini menulis jawaban pendek; AutoChat FC mengirimnya sebagai balasan.
5. Kalau AI tidak tahu / datanya tidak ada → balasan teks tetap: "nanti dibantu cek admin via WA".

Judul iklan Marketplace **diberi kode produk di belakangnya** (contoh `K102`, `R401`). Kode = barcode
produk di kasir.

## 2. Yang HARUS dilakukan kasir

Mengunggah satu file JSON per cabang ke repo GitHub publik khusus data stok, memakai klien GitHub yang
sudah ada di kasir (Contents API: GET sha lalu PUT). Nama file acak panjang (mis. `stok-` + 24 karakter
acak, dibuat sekali & disimpan). URL yang dipakai AutoChat FC:
`https://raw.githubusercontent.com/<owner>/<repo>/main/<nama-file>`.

### 2.1 Format file (versi 1)

```json
{
  "version": 1,
  "updatedAt": "2026-10-19T10:30:00+07:00",
  "branch": "Sleman",
  "items": [
    {"kode": "K102", "nama": "Kursi Hidrolik", "varian": "Hitam", "harga": 450000, "ready": true},
    {"kode": "K102", "nama": "Kursi Hidrolik", "varian": "Putih", "harga": 460000, "ready": false},
    {"kode": "R401", "nama": "Rak Buku",       "varian": null,    "harga": 300000, "ready": true}
  ]
}
```

| Field | Tipe | Aturan |
|---|---|---|
| `version` | angka | selalu `1` |
| `updatedAt` | string | waktu ISO 8601 saat file dibuat (dipakai AI untuk menyebut "per jam sekian") |
| `branch` | string | nama cabang device ini; **satu file per cabang** |
| `items[].kode` | string/null | **barcode produk di kasir**, apa adanya. Semua varian satu produk membawa kode SAMA |
| `items[].nama` | string | nama produk (induk) |
| `items[].varian` | string/null | nama varian; `null`/hilang bila tanpa varian. Produk BERVARIAN = 1 baris PER VARIAN |
| `items[].harga` | angka | **harga jual** (untuk varian: harga override varian bila ada, kalau tidak harga induk) |
| `items[].ready` | boolean | `true` = ada, `false` = kosong. **TIDAK ADA angka stok** |

Aturan penting:
- **DILARANG** menyertakan: `hargaBeli`/modal, `minStok`, foto, data pelanggan, barcode di field lain
  (barcode hanya lewat `kode`), atau angka stok.
- `ready` untuk produk berstok: `stok > 0`. Produk yang tidak melacak stok: `true`.
  Untuk produk bervarian: `ready` per varian dari stok varian itu (stok induk selalu 0, jangan dipakai).
- Format lama masih DITERIMA AutoChat FC saat transisi: kalau `ready` tidak ada dan `stok` ada →
  `stok` null atau > 0 = ready, selain itu kosong. Kasir cukup menulis `ready`.
- Item tanpa `ready` maupun `stok` → AI memperlakukannya "ketersediaan tidak diketahui" (diarahkan ke admin).
- Ukuran file: untuk toko ini cukup 1 file. Bila > ~900 KB, lewati dulu produk yang `ready:false`.

### 2.2 Aturan kode produk (supaya cocok)

AutoChat FC menganggap sebuah item **punya kode yang bisa dipakai** hanya jika, setelah dinormalisasi:
- panjang ≥ 3 karakter, **dan**
- mengandung minimal 1 angka.

Normalisasi = huruf besar, buang semua karakter selain huruf/angka. Jadi `K102`, `k-102`, dan `#K102`
semuanya sama dengan `K102`. Kode yang ditulis dengan spasi (`K 102`) TIDAK dikenali. Kode berupa kata biasa tanpa angka (mis.
`Kursi`) atau terlalu pendek (`AB`) **diabaikan**, supaya kata biasa di judul tidak salah cocok.

Cara mencocokkan di judul: judul dipecah di spasi, koma, `;`, `:`, `/`, `|`, tanda kurung; tiap kata
dinormalisasi lalu dibandingkan **persis** dengan daftar kode. Kode harus berdiri sebagai kata sendiri
(contoh: `... Minimalis K102` ✔, `(R401)` ✔, `#r-401` ✔; `K102A` ✘ bukan `K102`).
Disarankan format: huruf kapital 1–2 huruf + 3 angka (`K102`, `R401`), unik per produk.

Kalau kode tidak ditemukan di judul/pesan, AutoChat FC jatuh ke: (a) pencocokan kata nama produk,
lalu (b) hanya daftar nama produk TANPA harga/ketersediaan, dan AI diarahkan ke admin.

### 2.3 Pengaturan di kasir (UI)

- Repo tujuan (`owner/repo`, publik, khusus data stok — terpisah dari repo rilis/backup).
- Nama file (acak, dibuat sekali) + URL raw lengkap dengan tombol **Salin** (ditempel user ke AutoChat FC).
- Passphrase enkripsi (opsional; kosong = JSON polos).
- Tombol **Upload sekarang** + status "Terakhir diunggah HH:mm, N produk" / pesan error.
- Toggle **Upload otomatis**: unggah saat data berubah, **jeda minimal 10 menit** antar upload
  (kumpulkan perubahan, jangan 1 commit per transaksi); lewati bila isi (signature) sama dengan upload terakhir.
  Gagal/offline = diam dan coba lagi nanti; tidak boleh mengganggu kasir/penjualan.

## 3. Enkripsi (opsional, hanya jika passphrase diisi)

Isi file = `ACF1.` + base64 standar (tanpa newline) dari `salt(16) ‖ iv(12) ‖ ciphertext+tag`.
- Kunci: PBKDF2WithHmacSHA256(passphrase UTF-8, salt, **150000** iterasi, 256 bit).
- Cipher: AES-256-GCM, tag 128 bit, tanpa AAD; plaintext = JSON di atas (UTF-8).
- Salt dan iv acak BARU tiap kali enkripsi.
- Vektor uji: `docs/vektor-tes-ACF1.txt` (passphrase `tes-passphrase-123`). Dekripsi hasilnya harus
  menghasilkan JSON di bagian 2.1 dengan 1 item `K102`. Kasir wajib lulus tes ini (dekripsi vektor itu,
  lalu enkripsi sendiri dan pastikan AutoChat FC bisa membukanya).
- Dart butuh paket AES-GCM + PBKDF2 (mis. `cryptography`). Boleh tahap 2 setelah versi polos jalan.

## 4. File info produk (opsional, sisi AutoChat FC, bukan kewajiban kasir)

Teks panjang (bahan, ukuran, garansi) tidak perlu masuk file stok. User bisa menyimpan satu file teks
terpisah (polos atau `ACF1.` dengan passphrase yang sama) dengan bagian per kode:

```
[K102]
Bahan kulit sintetis, 60x60 cm, tinggi 45-55 cm, beban maks 120 kg, garansi 3 bulan.

[R401]
Rak 5 susun, MDF 18 mm, rakitan sendiri.
```

AutoChat FC hanya mengambil bagian yang kodenya cocok (maks 1.500 karakter/bagian), jadi ukuran file
tidak menambah biaya token.

## 5. Hal-hal di sisi AutoChat FC yang perlu diketahui kasir

- File di-cache 5 menit di app → data bisa terlambat ± (jeda upload kasir + cache GitHub raw ~5 mnt + 5 mnt).
  AI diinstruksikan menyebut bahwa ketersediaan bisa berubah.
- Jawaban AI untuk pertanyaan yang sama pada iklan yang sama dan data yang sama disimpan 30 menit.
  Bila data produk (harga/ready) berubah, jawaban lama otomatis tidak dipakai.
- AI tidak pernah menyebut angka stok, hanya "ready" / "kosong".
- Pesan basa-basi ("ok", "makasih", emoji) tidak diproses AI.
- Hanya chat 1-lawan-1; grup tidak pernah dijawab AI.
- AutoChat FC TIDAK menyimpan token GitHub apa pun; membaca lewat URL raw publik.

## 6. Kriteria cocok (acceptance)

1. File yang diunggah kasir lolos validasi bagian 2.1 (field & tipe), tanpa `hargaBeli`/modal/stok angka
   (grep file hasil).
2. Produk bervarian muncul sebagai baris per varian dengan `kode` sama.
3. Item dengan barcode kosong → `kode` null (AutoChat FC tetap bisa mencocokkan lewat nama sebagai cadangan).
4. `curl <url raw>` dari luar (tanpa token) membaca file; bila terenkripsi, vektor uji bagian 3 lulus.
5. Banyak transaksi dalam 10 menit = 1 upload.
6. Di AutoChat FC (layar Balasan AI → "Tes baca stok") file terbaca tanpa error (menampilkan produk yang cocok dengan kata uji, atau daftar nama produk). Uji kecocokan kode lewat chat tes nyata dengan judul iklan berkode.

---

## 7. Addendum — kenyataan produksi (dicek 2026-10-19 terhadap file asli; bagian ini MENANG atas bagian 1–6)

- **Repo & file:** repo publik `FaraCrea/Kasir_FaraCreative_AUTOCHAT_STOCK`, branch `main`, satu file per
  cabang `stok-<idCabang>.json`. URL raw per cabang (diambil dari tombol Salin di app Kasir) ditempel ke
  AutoChat FC, satu per baris. **Polos (tanpa enkripsi), tanpa token.**
- **Bentuk item nyata:** `{"nama":"K102 Kursi Standart Headrest","harga":440000,"ready":true}`.
  `varian` DIHILANGKAN bila tak ada (bukan null); `kode` bisa null **atau tidak ada sama sekali**; tidak ada
  field lain, tidak ada angka stok/modal. `harga` bulat (bisa desimal). Field tak dikenal diabaikan.
- **Kode produk:** bila `kode` kosong/tidak ada (barcode di kasir belum diisi), AutoChat FC mengambil kode dari
  **kata di nama produk yang berbentuk kode**: 1–3 huruf + 2–4 angka + 1 huruf opsional (mis. `K102`, `M221B`).
  `kode` eksplisit selalu menang. `K103` dan `K103B` adalah dua produk berbeda (cocok persis, tidak
  saling menimpa). Produk tanpa kata berbentuk kode (mis. `_Part`) tidak bisa dicocokkan lewat kode.
- **`updatedAt`** = waktu isi file TERAKHIR BERUBAH, bukan waktu pengecekan. AutoChat FC **tidak lagi
  menampilkannya ke AI**; AI hanya diberi tahu bahwa data bisa terlambat beberapa menit dan ketersediaan
  bisa berubah. (Keterlambatan nyata bisa >20 menit: kirim katalog + polling 10 mnt + cache GitHub 5 mnt
  + cache app 5 mnt.)
- **Produk jasa/tanpa pelacakan stok tidak ada di file.** Bila judul iklan memuat kode berbentuk kode yang
  TIDAK ada di data, AutoChat FC menganggap ketersediaan **tidak diketahui** → AI diarahkan ke admin
  (tidak dianggap kosong, dan tidak dicocokkan ke produk lain lewat kemiripan kata).
- **Banyak cabang:** semua URL dibaca. Chat Marketplace tidak menyebut cabang, jadi bila satu kode ada di
  lebih dari satu cabang, AI diberi semua barisnya berlabel cabang dan **diwajibkan menjawab PER CABANG**
  (tidak memilih/menggabung sendiri). Label cabang = field `branch` di file.
- Tes terkait: `KasirFileShapeTest.kt` (bentuk item, updatedAt, multi-cabang, kode tak dikenal),
  `KasirRealFileTest`, `KasirSuffixCodeTest`.
