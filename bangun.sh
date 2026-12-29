#!/bin/bash
# Bangun APK uji dengan hemat memori: kode native dulu (3 proses), lalu Java, tidak bersamaan.
# Berhenti sendiri bila memori hampir habis. Pakai: ./bangun.sh  -> hasil di AppakabarMessage_AppStandalone/build/outputs/apk/afat/debug/app.apk
cd "$(dirname "$0")" || exit 1
G=~/.cache/appakabar-tg/gradle-9.9.2/bin/gradle
L=${LOG:-build-uji.log}; : > "$L"
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
jaga() { # hentikan hanya build ini
    while kill -0 "$1" 2>/dev/null; do
        a=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
        if [ "$a" -lt 1200 ]; then echo "memori tinggal $a MB, build dihentikan" | tee -a "$L"; $G --stop >/dev/null; kill "$1" 2>/dev/null; return; fi
        sleep 1
    done
}
langkah() { # $1 = memori gradle, sisanya = tugas
    m=$1; shift
    nice -n 15 taskset -c 0-2 $G --console=plain --no-parallel --max-workers=2 "-Dorg.gradle.jvmargs=-Xmx$m -XX:MaxMetaspaceSize=768m" "$@" >> "$L" 2>&1 &
    p=$!; jaga $p & wait $p; k=$?
    $G --stop >/dev/null 2>&1
    return $k
}
langkah 1500m :AppakabarMessage:externalNativeBuildDebug && langkah ${JAVA_MEM:-2600m} :AppakabarMessage_AppStandalone:assembleAfatDebug ${RILIS:+-PRILIS=1}
k=$?; grep -nE 'error:|^e: |FAILED|^BUILD |What went wrong|memori tinggal' "$L" | tail -20; exit $k
