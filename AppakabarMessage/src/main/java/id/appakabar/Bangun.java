/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.PowerManager;

import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.UserConfig;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Membangunkan aplikasi saat ada pesan, lewat jalur Web Push milik Google Play services langsung.
 * Push-nya kosong; isi pesan diambil dari server Appakabar, lalu Appakabar menampilkan notifikasinya sendiri.
 * Selama push belum terbukti sampai, pesan dicek tiap 15 menit.
 */
public final class Bangun {
    private static final String GMS = "com.google.android.gms";
    private static final int KERJA = 7100;
    private static final Handler ui = new Handler(Looper.getMainLooper());

    private static Context c() { return ApplicationLoader.applicationContext; }

    /** Daftarkan semua akun yang sedang masuk. Aman dipanggil berkali-kali. */
    public static void daftar() {
        boolean ada = false;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            ada = true;
            Jembatan.get(a).daftarPush();
        }
        jadwal(ada);
    }

    /** Minta alamat push ke Play services; tiap akun punya alamatnya sendiri. */
    static void minta(int akun, String kunci, int ke, Utama hasil) {
        ui.post(() -> {
            final ServiceConnection[] con = new ServiceConnection[1];
            final Runnable selesai = () -> {
                if (con[0] != null) try { c().unbindService(con[0]); } catch (Exception ignore) { }
                con[0] = null;
            };
            final Messenger balik = new Messenger(new Handler(Looper.getMainLooper()) {
                @Override public void handleMessage(Message m) {
                    Bundle d = m.getData().getBundle("data");
                    String reg = d == null ? null : d.getString("registration_id");
                    String[] x = reg == null ? new String[0] : reg.split(":", 3); // "0:saluran:alamat"
                    if (x.length == 3) hasil.alamat(x[2]);
                    else FileLog.e("bangun: pendaftaran ditolak " + (d == null ? "" : d.getString("error")));
                    ui.removeCallbacks(selesai);
                    selesai.run();
                }
            });
            con[0] = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {
                    // Play services mengingat alamat per "subtype": ikut kunci server dan akun
                    String jenis = "wp:tg" + akun + "-" + Integer.toHexString(kunci.hashCode()) + (ke > 0 ? "-" + ke : "");
                    Bundle d = new Bundle();
                    d.putString("scope", "GCM");
                    d.putString("sender", kunci);
                    d.putString("subscription", kunci);
                    d.putString("X-subscription", kunci);
                    d.putString("subtype", jenis);
                    d.putString("X-subtype", jenis);
                    d.putString("kid", "0:kabar");
                    Bundle w = new Bundle();
                    w.putBoolean("oneWay", false);
                    w.putString("pkg", c().getPackageName());
                    w.putBundle("data", d);
                    Message m = Message.obtain();
                    m.what = 1;
                    m.arg1 = 1;
                    m.replyTo = balik;
                    m.setData(w);
                    try { new Messenger(b).send(m); } catch (Exception e) { selesai.run(); }
                }
                @Override public void onServiceDisconnected(ComponentName n) { }
            };
            try {
                if (!c().bindService(new Intent("com.google.android.c2dm.intent.REGISTER").setPackage(GMS), con[0], Context.BIND_AUTO_CREATE)) { selesai.run(); return; }
                ui.postDelayed(selesai, 20000);
            } catch (Exception e) { selesai.run(); }
        });
    }

    interface Utama { void alamat(String reg); }

    /** Ambil pesan baru semua akun, lalu beri waktu notifikasinya tampil. */
    private static void ambil(Runnable selesai) {
        ApplicationLoader.postInitApplication();
        AtomicInteger sisa = new AtomicInteger(1);
        Runnable satu = () -> { if (sisa.decrementAndGet() == 0) ui.postDelayed(selesai, 2000); };
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            sisa.incrementAndGet();
            Jembatan.get(a).sekali(satu);
        }
        satu.run();
    }

    /** Push masuk. */
    public static class Masuk extends BroadcastReceiver {
        @Override public void onReceive(Context x, Intent i) {
            if (isOrderedBroadcast()) setResultCode(-1);
            if (!"com.google.android.c2dm.intent.RECEIVE".equals(i.getAction())) { ApplicationLoader.postInitApplication(); daftar(); return; }
            FileLog.d("bangun: push masuk");
            final PowerManager.WakeLock w = ((PowerManager) x.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "appakabar:push");
            w.setReferenceCounted(false);
            w.acquire(20000);
            final PendingResult r = goAsync();
            final AtomicBoolean sudah = new AtomicBoolean();
            final Runnable selesai = () -> {
                if (!sudah.compareAndSet(false, true)) return;
                try { r.finish(); } catch (Exception ignore) { }
                if (w.isHeld()) w.release();
            };
            ui.postDelayed(selesai, 9000);
            ambil(selesai);
            Jembatan.pushTerbukti();
        }
    }

    /**
     * Kebanyakan HP cukup dengan izin notifikasi. Hanya bila push Google terbukti tidak sampai, Android diminta
     * mengecualikan aplikasi dari hemat daya: satu kotak bawaan, cukup ketuk Izinkan, paling sering seminggu sekali.
     */
    public static void mintaBaterai(android.app.Activity a) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            if (((PowerManager) a.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(a.getPackageName()) || !Jembatan.pushMacet()) return;
            android.content.SharedPreferences p = a.getSharedPreferences("bangun", Context.MODE_PRIVATE);
            if (System.currentTimeMillis() - p.getLong("baterai", 0) < 7 * 86400_000L) return;
            p.edit().putLong("baterai", System.currentTimeMillis()).apply();
            a.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + a.getPackageName())));
        } catch (Exception e) { FileLog.e(e); }
    }

    // ---------- cek berkala ----------
    static void jadwal(boolean ada) {
        JobScheduler js = (JobScheduler) c().getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        if (!ada) { js.cancel(KERJA); return; }
        long jeda = Jembatan.pushSiap() ? 4 * 3600_000L : 15 * 60_000L;
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == KERJA && j.getIntervalMillis() == jeda) return;
        try {
            js.schedule(new JobInfo.Builder(KERJA, new ComponentName(c(), Berkala.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(jeda).setPersisted(true).build());
        } catch (Exception e) { FileLog.e(e); }
    }

    public static class Berkala extends JobService {
        @Override public boolean onStartJob(JobParameters p) {
            AtomicBoolean sudah = new AtomicBoolean();
            Runnable selesai = () -> { if (sudah.compareAndSet(false, true)) jobFinished(p, false); };
            ui.postDelayed(selesai, 20000);
            ambil(selesai);
            daftar();
            new Thread(Pembaruan::latar).start();
            return true;
        }
        @Override public void onNetworkChanged(JobParameters p) { }
        @Override public boolean onStopJob(JobParameters p) { return true; }
    }
}
