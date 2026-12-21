# Asisten JP (Android AccessibilityService)

APK otomatisasi **Teruskan (Forward) WhatsApp** 100% lokal di HP Android (tanpa server, tanpa internet, tanpa WA Mod, tanpa PC).

## Fitur Utama
- **Sapubersih Semua Chat Utama:** Tidak dibatasi 100 orang — otomatis *scroll* terus sampai mentok chat paling bawah, lalu kembali ke atas dan mengulangi putaran otomatis.
- **Pencocokan Cerdas (`ProductMatcher.kt`):** Cocokkan banyak aturan sekaligus berbasis kata kunci konten, mendukung kata kunci pengecualian (awalan `-` atau `!`, misal `-sold`, `-tutup`).
- **Teruskan (Forward) Resmi WhatsApp:** Tekan tahan pesan → klik ikon *Teruskan* → klik *Cari* → ketik nama tujuan → centang → klik *Kirim* (otomatis dibagi per batch 5 jika tujuan lebih dari 5).
- **Blacklist Aman:** Lewati chat keluarga, pribadi, *buyer*, atau label sistem (`Diarsipkan`, `Meta AI`, `Saluran`).
- **Jeda Acak & Istirahat Rutin:** Default jeda acak `8–13 detik` antar chat, istirahat `3 menit` setiap `10 menit` jalan, dan jeda antar putaran penuh `60 detik`.
- **Mode Simulasi (Dry Run):** Cek kecocokan pesan & lihat log tanpa benar-benar meneruskan pesan.
- **Tombol Mengambang (Overlay):** Tombol `MULAI` / `STOP` kecil yang bisa digeser di atas WhatsApp.

## Cara Build APK via GitHub Actions (Dari HP)
1. Upload isi ZIP ini ke repository GitHub kamu (bisa pakai GitPush ZIP atau unggah langsung). Pastikan folder `.github/workflows/build-apk.yml` ikut terunggah.
2. Buka tab **Actions** di repository GitHub.
3. Workflow **Build Asisten JP APK** akan berjalan otomatis (atau klik **Run workflow** manual).
4. Setelah centang hijau, buka hasil build → bagian **Artifacts** → unduh **`AsistenJP-debug-apk`**.
5. Ekstrak file ZIP hasil download, lalu install **`AsistenJP-v1.0.0-debug.apk`**.

## Catatan Pengaturan di HP (Android 13/14 / Oppo A18)
1. Saat mengaktifkan **Aksesibilitas > Asisten JP**, jika tombol abu-abu / diblokir *"Setelan terbatas"*:
   Buka **Pengaturan > Aplikasi > Asisten JP > titik tiga pojok kanan atas > Izinkan setelan terbatas**, lalu kembali ke menu Aksesibilitas untuk mengaktifkan **Asisten JP**.
2. Aktifkan **Izin Overlay** agar tombol mengambang `MULAI/STOP` muncul di atas WhatsApp.
3. Matikan pembatasan baterai (*Battery Optimization*) untuk Asisten JP agar tidak dihentikan ColorOS saat jalan lama.
4. Uji dulu memakai **Mode Simulasi** sebelum dijalankan LIVE.
