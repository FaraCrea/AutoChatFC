# Mockup tampilan baru (branch redesign-premium-audit)

Gambar ini mockup, digambar ulang dari layout XML di branch ini, bukan screenshot HP sungguhan.
Ukuran, warna (tema Midnight Gold) dan teks mengikuti layout aslinya.

- `00-ringkasan.png`: keempat layar berdampingan
- `01-dashboard`: halaman utama dengan status langsung dan menu ubin
- `02-kelola-rule`: daftar rule, filter aplikasi, salin dan hapus, tombol Rule Baru
- `03-atur-rule`: form rule dengan label bahasa Indonesia dan tombol Hapus merah
- `04-konfirmasi-hapus`: hapus rule sekarang minta konfirmasi

Buat ulang dengan `python3 generate_mockups.py .` (butuh `cairosvg` untuk PNG).
