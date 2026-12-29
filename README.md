# Appakabar untuk Android

Kode sumber aplikasi chat Appakabar, versi 3.10.5.

**[Unduh APK](https://github.com/ky-Mind/Appakabar-release/releases/latest)** · [Versi web](https://appakabar.xianzing.my.id/) · [Fitur](https://github.com/ky-Mind/Appakabar-release#fitur) · [Catatan versi](https://github.com/ky-Mind/Appakabar-release/releases)

Turunan dari Telegram untuk Android 13.4.6 yang sudah diubah: nama, tampilan, dan sambungannya memakai server Appakabar. Tidak berafiliasi dengan Telegram. Kode server dan web tidak termasuk di repo ini.

## Membangun

    ./bangun.sh

Butuh JDK 21, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, dan Gradle 9.9.2 (alamatnya di awal `bangun.sh`). Buat dulu kunci tanda tangan uji milikmu sendiri:

    keytool -genkeypair -keystore AppakabarMessage/config/appakabar-uji.keystore -alias uji -keyalg RSA -keysize 2048 -validity 10000

lalu sesuaikan kata sandinya di `AppakabarMessage_AppStandalone/build.gradle`. `RILIS=1 ./bangun.sh` membangun varian umum (paket `id.appkabar`).

Hasilnya: `AppakabarMessage_AppStandalone/build/outputs/apk/afat/debug/app.apk`. Build pertama lama karena kode native ikut dibangun.

## Isi

| Folder | Isi |
| --- | --- |
| `AppakabarMessage/src/main/java/id/appakabar` | Penghubung ke server Appakabar: masuk, chat, status, panggilan, QR, Subscribe, Editor AI, admin, layar pembuka |
| `AppakabarMessage/src/main/assets/emoji-kata.txt` | Kata kunci emoji bahasa Indonesia dan Inggris |
| `AppakabarMessage/src/main/java/org/appakabar` | Layar, animasi, dan mesin aplikasi |
| `AppakabarMessage/jni` | Kode native dan pustaka pihak ketiga |
| `AppakabarMessage_Modules` | Pemutar media, WebRTC, dan penampil rumus |
| `AppakabarMessage_AppStandalone` | Pembungkus APK |

Asal dan versi komponen pihak ketiga ada di `KOMPONEN.md`.

## Lisensi

GNU GPL v2 atau lebih baru, lihat `LICENSE`. Keterangan hak cipta di awal berkas sumber harus tetap ada, dan kode sumber wajib tersedia bila APK-nya dibagikan.
