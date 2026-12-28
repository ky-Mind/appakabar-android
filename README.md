# Appakabar untuk Android (versi baru)

Kode sumber aplikasi Android Appakabar, mulai versi 3.10.0. APK-nya diunduh dari [Appakabar-release](https://github.com/ky-Mind/Appakabar-release/releases/latest).

Aplikasi ini turunan dari Telegram untuk Android 13.4.6 (GPL v2 atau lebih baru), sudah diubah: nama, tampilan, dan sambungannya memakai server Appakabar. Appakabar tidak berafiliasi dengan Telegram.

## Membangun

    ./bangun.sh

Butuh JDK 21, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, dan Gradle 9.9.2 (alamatnya di awal `bangun.sh`). Buat dulu kunci tanda tangan uji milikmu sendiri:

    keytool -genkeypair -keystore TMessagesProj/config/appakabar-uji.keystore -alias uji -keyalg RSA -keysize 2048 -validity 10000

lalu sesuaikan kata sandinya di `TMessagesProj_AppStandalone/build.gradle`. `RILIS=1 ./bangun.sh` membangun varian umum (paket `id.appkabar`).

Hasilnya: `TMessagesProj_AppStandalone/build/outputs/apk/afat/debug/app.apk`. Build pertama lama karena kode native ikut dibangun.

## Isi

| Folder | Isi |
| --- | --- |
| `TMessagesProj/src/main/java/id/appakabar` | Penghubung ke server Appakabar: masuk, chat, status, QR, admin, layar pembuka |
| `TMessagesProj/src/main/java/org/appakabar` | Layar, animasi, dan mesin aplikasi |
| `TMessagesProj/jni` | Kode native dan pustaka pihak ketiga |
| `TMessagesProj_Modules` | Pemutar media, WebRTC, dan penampil rumus |
| `TMessagesProj_AppStandalone` | Pembungkus APK |

Asal dan versi komponen pihak ketiga ada di `KOMPONEN.md`.

## Lisensi

GNU GPL v2 atau lebih baru, lihat `LICENSE`. Keterangan hak cipta di awal berkas sumber harus tetap ada, dan kode sumber wajib tersedia bila APK-nya dibagikan.
