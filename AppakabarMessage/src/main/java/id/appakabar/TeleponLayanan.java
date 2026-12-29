package id.appakabar;

import android.Manifest;
import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import org.appakabar.messenger.FileLog;

/** Menyala hanya selama berdering atau menelepon, supaya panggilan tidak dimatikan Android saat layarnya ditinggalkan. */
public class TeleponLayanan extends Service {
    private static TeleponLayanan hidup;
    private static boolean menunggu;
    /** Sedang (atau akan) membagikan layar: Android mewajibkan jenis layanan mediaProjection. */
    static boolean layar;
    /** Notifikasi dering dipasang sekali saja: pemasangan kedua mematikan nadanya. */
    private Notification terpasang;

    static boolean nyala() {
        if (hidup != null) return hidup.pasang();
        if (menunggu) return true;
        Context c = Telepon.c();
        try {
            Intent i = new Intent(c, TeleponLayanan.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
            menunggu = true;
            return true;
        } catch (Exception e) { FileLog.e(e); return false; }
    }

    static void padam() {
        layar = false;
        if (hidup != null) hidup.selesai(); // yang belum sempat hidup berhenti sendiri di onCreate
    }

    static void bagi(boolean on) { layar = on; if (hidup != null) hidup.pasang(); }

    private void selesai() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        stopSelf();
        if (hidup == this) hidup = null;
    }

    private boolean punya(String izin) { return checkSelfPermission(izin) == PackageManager.PERMISSION_GRANTED; }

    private boolean pasang() {
        Notification r = Telepon.dering;
        if (r != null && r == terpasang) return true;
        int id = r != null ? Telepon.NOTIF_DERING : Telepon.NOTIF_JALAN;
        Notification n = r != null ? r : Telepon.notifJalan();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                int dasar = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, jenis = dasar;
                Telepon.Panggilan p = Telepon.kini;
                if (r == null && p != null) {
                    if (punya(Manifest.permission.RECORD_AUDIO)) jenis |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                    if (p.video && punya(Manifest.permission.CAMERA)) jenis |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
                    if (layar) jenis |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
                }
                try { startForeground(id, n, jenis); }
                catch (SecurityException e) { FileLog.e(e); startForeground(id, n, dasar); } // dimulai dari latar: mikrofon belum diizinkan Android
            } else startForeground(id, n);
            terpasang = r;
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            if (r != null) Telepon.nm().notify(id, r);
            return false;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        hidup = this;
        menunggu = false;
        pasang(); // wajib sesudah startForegroundService, juga bila panggilannya keburu selesai
        if (Telepon.kini == null) selesai();
    }

    @Override public int onStartCommand(Intent i, int f, int id) {
        if (Telepon.kini == null) selesai();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() { if (hidup == this) hidup = null; super.onDestroy(); }

    @Override public IBinder onBind(Intent i) { return null; }
}
