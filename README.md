# Real Pads Kendang (Native Android)

Versi native dari app pad kendang, pakai Kotlin + Jetpack Compose buat UI dan
C++ (Oboe / AAudio LowLatency + Exclusive mode) buat audio engine-nya —
jalur yang sama yang dipakai app-app drum pad native (kayak Real Pads) buat
dapetin latency serendah mungkin. Ini BUKAN web app lagi, jadi gak lewat
Web Audio API/browser sama sekali.

## Cara build lewat GitHub (gak perlu Android Studio)

1. Buat repo baru di GitHub (bisa private atau public).
2. Push semua file di folder ini ke repo tersebut:
   ```
   git init
   git add .
   git commit -m "init"
   git branch -M main
   git remote add origin https://github.com/USERNAME/REPO.git
   git push -u origin main
   ```
3. Buka tab **Actions** di repo GitHub kamu. Workflow "Build Debug APK" bakal
   otomatis jalan.
4. Setelah selesai (~5-10 menit build pertama kali), buka run yang barusan,
   scroll ke bagian **Artifacts**, download `realpads-debug-apk`.
5. Extract zip-nya, dapet `app-debug.apk`. Kirim ke HP (lewat Drive/Telegram/
   kabel), lalu install (perlu izinin "Install dari sumber tidak dikenal").

## Cara pakai app-nya

- Tap pad = langsung mainin suara (trigger di ACTION_DOWN, bukan nunggu lepas jari).
- Tap pad lagi (bukan tap-tap cepat) buat pilih pad itu jadi target isi suara.
- Tombol preset **P1-P4** di bawah buat ganti bank suara.
- Tombol **SET SUARA** buka file picker (WAV 16-bit) buat pad yang lagi dipilih.
- Tombol **● REC** buat mulai rekam permainan pad (mixdown-nya, bukan lewat mic).
  Tap lagi buat stop (tombol berubah merah & nunjukin durasi berjalan), lalu
  pilih lokasi simpen -> otomatis di-encode ke file **.mp3**.

## Batasan versi ini

- Untuk **load sample ke pad**, cuma dukung file **.wav PCM 16-bit** (format
  paling umum buat sample drum). MP3 belum didukung buat sample masuk.
- **Rekaman** (fitur REC) di-export sebagai **.mp3** (pakai LAME encoder lewat
  library `TAndroidLame`). Gak ada batas durasi - jalan terus sampe di-stop
  manual. Makin lama direkam, makin banyak RAM yang dipakai selama sesi rekam
  (~11.5 MB/menit, stereo 48kHz 16-bit), jadi tetep disarankan stop kalau udah
  gak dipakai.
- Sample yang di-load disimpan di RAM aja, ilang kalau app di-kill (belum ada
  penyimpanan permanen). Bisa ditambahin nanti kalau perlu.
- Polyphony dibatasi 16 voice bersamaan (lebih dari cukup buat main kendang).

## Kalau build gagal di Actions

Versi NDK/CMake/Compose compiler di file `app/build.gradle.kts` di-pin ke
versi tertentu (NDK 26.1.10909125, AGP 8.5.0, Kotlin 1.9.24). Kalau GitHub
Actions error karena versi Android SDK/build-tools berubah, biasanya cukup
naikin versi yang direferensikan di `build-apk.yml` dan `build.gradle.kts`
ke versi terbaru yang tersedia.
