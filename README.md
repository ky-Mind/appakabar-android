<p align="center">
  <img src="https://raw.githubusercontent.com/ky-Mind/Appakabar-release/main/docs/img/banner.png" alt="Appakabar: chat ringan, cukup pakai email" width="100%">
</p>

<p align="center">
  <a href="https://github.com/ky-Mind/Appakabar-release/releases/latest"><img src="https://img.shields.io/github/v/release/ky-Mind/Appakabar-release?style=for-the-badge&label=Unduh%20APK&color=0e1411&labelColor=aacc18&logo=android&logoColor=0e1411" alt="Unduh APK terbaru"></a>
  <a href="https://appakabar.xianzing.my.id/"><img src="https://img.shields.io/badge/Buka-Versi%20web-0e1411?style=for-the-badge&logo=googlechrome&logoColor=white&labelColor=34470e" alt="Buka versi web"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/lisensi-GPL%20v2%2B-5c8a45?style=for-the-badge" alt="GPL v2 atau lebih baru"></a>
</p>

# Appakabar untuk Android

Kode sumber aplikasi Android **Appakabar**, aplikasi chat dari **KyMind** yang cukup memakai email, tanpa nomor telepon. Versi kode saat ini: **3.10.5**. APK siap pasang ada di [Appakabar-release](https://github.com/ky-Mind/Appakabar-release/releases/latest).

Aplikasi ini turunan dari Telegram untuk Android 13.4.6 (GPL v2 atau lebih baru), sudah diubah: nama, tampilan, dan sambungannya memakai server Appakabar. Appakabar tidak berafiliasi dengan Telegram.

## Yang baru di 3.10.5

- **Subscribe**: halaman Premium, centang biru, atau keduanya dalam satu paket
- **Pesan berformat kaya**: judul, tabel, daftar, dan rumus dalam satu pesan
- **Editor AI**: perbaiki, terjemahkan, ganti gaya, buat gaya sendiri, dan tulis dengan AI
- **Terjemahkan pesan** dari menu pesan, dengan pilihan bahasa
- **Cari emoji** dengan kata Indonesia atau Inggris, tanpa internet
- **Draf panjang** tidak hilang saat pindah aplikasi

Catatan tiap versi ada di [halaman rilis](https://github.com/ky-Mind/Appakabar-release/releases).

## Fitur utama

- Chat pribadi dan grup, status 24 jam, dan arsip
- Panggilan suara dan video lewat WebRTC
- Masuk di web dengan memindai QR, dan daftar perangkat yang berubah sendiri
- Kartu QR profil dengan pilihan warna dan emoji
- Pesan sekali lihat dan pesan berwaktu
- Pembaruan langsung dari dalam aplikasi

Daftar lengkapnya ada di [README rilis](https://github.com/ky-Mind/Appakabar-release#fitur).

## Membangun

    ./bangun.sh

Butuh JDK 21, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, dan Gradle 9.9.2 (alamatnya di awal `bangun.sh`). Buat dulu kunci tanda tangan uji milikmu sendiri:

    keytool -genkeypair -keystore TMessagesProj/config/appakabar-uji.keystore -alias uji -keyalg RSA -keysize 2048 -validity 10000

lalu sesuaikan kata sandinya di `TMessagesProj_AppStandalone/build.gradle`. `RILIS=1 ./bangun.sh` membangun varian umum (paket `id.appkabar`).

Hasilnya: `TMessagesProj_AppStandalone/build/outputs/apk/afat/debug/app.apk`. Build pertama lama karena kode native ikut dibangun.

## Isi

| Folder | Isi |
| --- | --- |
| `TMessagesProj/src/main/java/id/appakabar` | Penghubung ke server Appakabar: masuk, chat, status, panggilan, QR, Subscribe, Editor AI, admin, layar pembuka |
| `TMessagesProj/src/main/assets/emoji-kata.txt` | Kata kunci emoji bahasa Indonesia dan Inggris |
| `TMessagesProj/src/main/java/org/appakabar` | Layar, animasi, dan mesin aplikasi |
| `TMessagesProj/jni` | Kode native dan pustaka pihak ketiga |
| `TMessagesProj_Modules` | Pemutar media, WebRTC, dan penampil rumus |
| `TMessagesProj_AppStandalone` | Pembungkus APK |

Repo ini hanya berisi aplikasi Android. Kode server dan web tidak termasuk.

Asal dan versi komponen pihak ketiga ada di `KOMPONEN.md`.

## Lisensi

GNU GPL v2 atau lebih baru, lihat `LICENSE`. Keterangan hak cipta di awal berkas sumber harus tetap ada, dan kode sumber wajib tersedia bila APK-nya dibagikan.
