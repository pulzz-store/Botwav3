# Asisten JP v3.0 (id.pulzzstore.asistenjp)

Aplikasi Android native (Kotlin, offline tanpa izin internet) untuk membantu membaca format pesan jasa post (fokus layanan suntik sosmed / jasun & katalog Pulzz Store), mencocokkan kunci produk secara lokal, dan mengatur jeda aman sebelum meneruskan ke kontak admin.

## Perubahan & Perbaikan Utama di v3.0
- **`ProductMatcher.kt` diperbaiki**: seluruh pola regex memakai Kotlin raw string (`"""..."""`) agar tidak ada lagi error *illegal escape sequence* (`\s`, `\d`, `\b`) saat kompilasi Kotlin.
- **Kompatibel Android 14 (`targetSdk = 34`)**: `FloatingOverlayService` memakai `foregroundServiceType="specialUse"` beserta properti manifest yang wajib di Android 14.
- **GitHub Actions `.github/workflows/build-apk.yml` bersih**:
  - Tidak bergantung pada file biner `gradle-wrapper.jar` (mengunduh Gradle 8.7 langsung di runner).
  - JDK 17 (`actions/setup-java@v4`), AGP 8.5.2, Kotlin 1.9.24, Android SDK 34.
  - Menyertakan `FORCE_JAVASCRIPT_ACTIONS_TO_NODE24: true`.
  - Artefak hasil build otomatis diberi nama `AsistenJP-v3-debug-apk`.
- **Ikon Adaptive pure XML (`mipmap-anydpi-v26`)**: aman diunggah lewat GitPush ZIP tanpa file biner gambar yang rawan rusak.
- **Kontrol timing anti-spam**: siklus cek 10 detik, jeda acak 8–15 detik, istirahat otomatis 3 menit setiap 10 menit aktif, batas harian 60 aksi, serta **Mode Simulasi** aktif secara bawaan.

## Cara Build APK dari HP (tanpa PC)
1. Unggah isi ZIP ini ke repositori GitHub (`pulzz-store/Botwav2` atau `pulzz-store/botwa`) menggunakan **GitPush ZIP v2** atau unggah langsung di GitHub (pastikan folder `.github/workflows/build-apk.yml` ikut masuk).
2. Buka repositori di browser → tab **Actions** → pilih workflow **Build Asisten JP APK**.
3. Klik **Run workflow** (atau otomatis jalan saat push ke `main`/`master`).
4. Tunggu hingga centang hijau, lalu unduh artefak **AsistenJP-v3-debug-apk** dan ekstrak `AsistenJP-v3-debug.apk`.

## Catatan Pemasangan di Oppo A18 (Android 13/14)
- Jika **Play Protect** memberi peringatan "aplikasi tidak dikenal", pilih **Tetap instal**.
- Jika tombol **Aksesibilitas** terkunci (tulisan *Setelan dibatasi*), buka **Pengaturan → Aplikasi → Asisten JP → ikon titik tiga (kanan atas) → Izinkan setelan terbatas**.
- Jalankan **Mode Simulasi** terlebih dahulu bersama fitur **Uji Kunci Produk** di dalam aplikasi untuk memverifikasi pola pesan admin sebelum mengaktifkan mode forward penuh.
