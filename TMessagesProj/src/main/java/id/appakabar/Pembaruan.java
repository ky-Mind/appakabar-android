/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import static org.appakabar.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.ui.ActionBar.ActionBar;
import org.appakabar.ui.ActionBar.AlertDialog;
import org.appakabar.ui.ActionBar.BaseFragment;
import org.appakabar.ui.ActionBar.Theme;
import org.appakabar.ui.LaunchActivity;
import org.appakabar.ui.Stories.recorder.ButtonWithCounterView;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Pembaruan di dalam aplikasi: rilis terbaru dicek di halaman rilis Appakabar, diunduh di sini, lalu dipasang
 * lewat pemasang bawaan Android. Android hanya menerima APK dengan tanda tangan yang sama.
 */
public final class Pembaruan extends BaseFragment {
    private static final String RILIS = "https://api.github.com/repos/ky-Mind/Appakabar-release/releases/latest";
    private static final long JEDA = 6 * 3600_000L;
    private static final int NOTIF = 7300;

    private static Context c() { return ApplicationLoader.applicationContext; }
    private static SharedPreferences ingat() { return c().getSharedPreferences("pembaruan", Context.MODE_PRIVATE); }
    private static String t(int id) { return LocaleController.getString(id); }

    // ---------- versi ----------
    public static String versiKini() {
        try { return c().getPackageManager().getPackageInfo(c().getPackageName(), 0).versionName; } catch (Exception e) { return "0"; }
    }

    /** a lebih baru dari b, untuk versi seperti 3.10 / 3.10.1 / v3.10.1 */
    static boolean lebihBaru(String a, String b) {
        String[] x = a.replaceAll("^[vV]", "").split("\\."), y = b.replaceAll("^[vV]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = angka(x, i), q = angka(y, i);
            if (p != q) return p > q;
        }
        return false;
    }
    private static int angka(String[] x, int i) {
        String s = i < x.length ? x[i].replaceAll("\\D.*$", "") : "";
        try { return s.isEmpty() ? 0 : Integer.parseInt(s); } catch (Exception e) { return 0; }
    }

    /** Versi baru yang sudah diketahui, atau null. */
    private static String tersedia() {
        String v = ingat().getString("versi", "");
        return !v.isEmpty() && !ingat().getString("url", "").isEmpty() && lebihBaru(v, versiKini()) ? v : null;
    }
    /** Untuk keterangan baris di Setelan. */
    public static String ringkas() {
        String v = tersedia();
        return v == null ? LocaleController.formatString(R.string.PembaruanVersi, versiKini()) : LocaleController.formatString(R.string.PembaruanTersedia, v);
    }

    private static boolean bisaDiuji() { return (c().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0; }

    /** Tanya halaman rilis. Hasilnya diingat; mengembalikan versi baru atau null. */
    private static String periksa() throws Exception {
        String alamat = bisaDiuji() ? ingat().getString("uji", RILIS) : RILIS;
        HttpURLConnection h = (HttpURLConnection) new URL(alamat).openConnection();
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setRequestProperty("User-Agent", "appakabar");
        h.setConnectTimeout(15000);
        h.setReadTimeout(15000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (InputStream i = h.getInputStream()) { byte[] b = new byte[8192]; for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n); }
            JSONObject j = new JSONObject(o.toString("UTF-8"));
            SharedPreferences.Editor e = ingat().edit().putLong("cek", System.currentTimeMillis())
                .putString("versi", j.optString("tag_name").replaceAll("^[vV]", "")).putString("catatan", j.optString("body")).putString("url", "").putLong("besar", 0);
            JSONArray a = j.optJSONArray("assets");
            for (int k = 0; a != null && k < a.length(); k++) {
                JSONObject x = a.getJSONObject(k);
                String u = x.optString("browser_download_url");
                if (x.optString("name").equals("appakabar.apk") && (u.startsWith("https://") || bisaDiuji())) e.putString("url", u).putLong("besar", x.optLong("size"));
            }
            e.commit();
        } finally { h.disconnect(); }
        return tersedia();
    }

    // ---------- cek otomatis ----------
    /** Saat aplikasi dibuka: paling sering tiap 6 jam; versi yang sudah dijawab "Nanti" tidak ditanyakan lagi. */
    public static void cek(Activity a) {
        if (Math.abs(System.currentTimeMillis() - ingat().getLong("cek", 0)) < JEDA) { tawarkan(a); return; }
        new Thread(() -> {
            try { if (periksa() != null) AndroidUtilities.runOnUIThread(() -> tawarkan(a)); } catch (Exception e) { FileLog.e(e); }
        }).start();
    }

    private static void tawarkan(Activity a) {
        String v = tersedia();
        if (v == null || a.isFinishing() || LaunchActivity.instance != a || v.equals(ingat().getString("nanti", "")) || LaunchActivity.getLastFragment() instanceof Pembaruan) return;
        ingat().edit().putString("nanti", v).apply(); // cukup sekali untuk tiap versi; tetap ada di Setelan
        try {
            new AlertDialog.Builder(a).setTitle(LocaleController.formatString(R.string.PembaruanTersedia, v)).setMessage(t(R.string.PembaruanAjakan))
                .setPositiveButton(t(R.string.PembaruanLihat), (d, w) -> buka()).setNegativeButton(t(R.string.PembaruanNanti), null).show();
        } catch (Exception e) { FileLog.e(e); }
    }

    /** Dari pekerjaan berkala, walau aplikasi tidak dibuka: satu notifikasi untuk tiap versi. Dipanggil di luar utas layar. */
    static void latar() {
        try {
            if (Math.abs(System.currentTimeMillis() - ingat().getLong("cek", 0)) < JEDA) return;
            String v = periksa();
            if (v == null || v.equals(ingat().getString("kabar", ""))) return;
            NotificationManager m = (NotificationManager) c().getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(new NotificationChannel("pembaruan", t(R.string.PembaruanJudul), NotificationManager.IMPORTANCE_DEFAULT));
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c(), "pembaruan") : new Notification.Builder(c());
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(Aksi.SITUS + "perbarui"), c(), LaunchActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            m.notify(NOTIF, b.setSmallIcon(R.drawable.notification).setColor(0xFF79A10B).setContentTitle(LocaleController.formatString(R.string.PembaruanTersedia, v))
                .setContentText(t(R.string.PembaruanKetuk)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c(), NOTIF, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
            ingat().edit().putString("kabar", v).apply();
        } catch (Exception e) { FileLog.e(e); }
    }

    public static boolean tautan(Uri u) {
        return u != null && Uri.parse(Aksi.SITUS).getHost().equals(u.getHost()) && "/perbarui".equals(u.getPath());
    }

    public static void buka() {
        BaseFragment f = LaunchActivity.getLastFragment();
        if (f != null && !(f instanceof Pembaruan)) f.presentFragment(new Pembaruan());
    }

    // ---------- unduh dan pasang ----------
    private static volatile int persen = -1; // -1: tidak sedang mengunduh
    private static volatile boolean memasang;
    private static Pembaruan layar;
    private static void kabari() { AndroidUtilities.runOnUIThread(() -> { if (layar != null) layar.gambar(); }); }
    private static File berkas(String v) { return new File(c().getCacheDir(), "pembaruan-" + v.replaceAll("[^0-9.]", "") + ".apk"); }

    private static void unduh(String v) {
        if (persen >= 0 || memasang) return;
        persen = 0;
        kabari();
        final String alamat = ingat().getString("url", "");
        final long besar = ingat().getLong("besar", 0);
        new Thread(() -> {
            File jadi = berkas(v), tmp = new File(jadi.getPath() + ".tmp");
            try {
                File[] lama = c().getCacheDir().listFiles((d, n) -> n.startsWith("pembaruan-") && !n.equals(jadi.getName()));
                if (lama != null) for (File f : lama) f.delete();
                if (!jadi.exists() || jadi.length() != besar) {
                    HttpURLConnection h = (HttpURLConnection) new URL(alamat).openConnection();
                    h.setRequestProperty("User-Agent", "appakabar");
                    h.setConnectTimeout(20000);
                    h.setReadTimeout(30000);
                    try (InputStream i = h.getInputStream(); OutputStream o = new FileOutputStream(tmp)) {
                        byte[] b = new byte[65536];
                        long sudah = 0;
                        for (int n; (n = i.read(b)) > 0; ) {
                            o.write(b, 0, n);
                            sudah += n;
                            int p = besar > 0 ? (int) Math.min(99, sudah * 100 / besar) : 0;
                            if (p != persen) { persen = p; kabari(); }
                        }
                    } finally { h.disconnect(); }
                    if (besar > 0 && tmp.length() != besar || !tmp.renameTo(jadi)) throw new Exception("unduhan tidak utuh");
                }
                persen = -1;
                memasang = true;
                kabari();
                pasang(jadi);
            } catch (Exception e) {
                FileLog.e(e);
                tmp.delete();
                persen = -1;
                memasang = false;
                kabari();
                AndroidUtilities.runOnUIThread(() -> Toast.makeText(c(), t(R.string.PembaruanGagalUnduh), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static void pasang(File apk) throws Exception {
        PackageInstaller pi = c().getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c().getPackageName());
        p.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int no = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(no)) {
            try (InputStream i = new FileInputStream(apk); OutputStream o = s.openWrite("appakabar.apk", 0, apk.length())) {
                byte[] b = new byte[65536];
                for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
                s.fsync(o);
            }
            s.commit(PendingIntent.getBroadcast(c(), no, new Intent(c(), Hasil.class), PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
        }
    }

    /** Hasil dari pemasang Android: minta persetujuan pengguna, selesai, atau gagal. */
    public static class Hasil extends BroadcastReceiver {
        @Override public void onReceive(Context x, Intent i) {
            int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent tanya = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (tanya != null) try { x.startActivity(tanya.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { FileLog.e(e); }
            } else if (s != PackageInstaller.STATUS_SUCCESS && s != PackageInstaller.STATUS_FAILURE_ABORTED) {
                FileLog.e("pembaruan gagal " + s + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                Toast.makeText(x, LocaleController.getString(R.string.PembaruanGagalPasang), Toast.LENGTH_LONG).show();
            }
            memasang = false;
            kabari();
        }
    }

    // ---------- layar ----------
    private TextView judul, ket, catatan;
    private ProgressBar maju;
    private ButtonWithCounterView tombol;
    private boolean memeriksa, gagal;

    @Override public View createView(Context x) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(t(R.string.PembaruanJudul));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() { @Override public void onItemClick(int id) { if (id == -1) finishFragment(); } });
        FrameLayout akar = new FrameLayout(x);
        akar.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView = akar;
        LinearLayout isi = new LinearLayout(x);
        isi.setOrientation(LinearLayout.VERTICAL);
        isi.setPadding(dp(24), dp(28), dp(24), dp(24));
        ImageView logo = new ImageView(x);
        logo.setImageDrawable(x.getApplicationInfo().loadIcon(x.getPackageManager()));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(88), dp(88));
        l.gravity = Gravity.CENTER_HORIZONTAL;
        isi.addView(logo, l);
        judul = tulisan(x, 21, Theme.key_windowBackgroundWhiteBlackText, isi, 18);
        judul.setGravity(Gravity.CENTER);
        judul.setTypeface(AndroidUtilities.bold());
        ket = tulisan(x, 15, Theme.key_windowBackgroundWhiteGrayText, isi, 6);
        ket.setGravity(Gravity.CENTER);
        maju = new ProgressBar(x, null, android.R.attr.progressBarStyleHorizontal);
        maju.setMax(100);
        maju.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.getColor(Theme.key_featuredStickers_addButton)));
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(-1, dp(6));
        m.topMargin = dp(18);
        isi.addView(maju, m);
        catatan = tulisan(x, 15, Theme.key_windowBackgroundWhiteBlackText, isi, 22);
        catatan.setLineSpacing(dp(3), 1f);
        ScrollView gulir = new ScrollView(x);
        gulir.addView(isi);
        FrameLayout.LayoutParams g = new FrameLayout.LayoutParams(-1, -1);
        g.bottomMargin = dp(76);
        akar.addView(gulir, g);
        tombol = new ButtonWithCounterView(x, getResourceProvider());
        tombol.setOnClickListener(v -> ketuk());
        FrameLayout.LayoutParams b = new FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM);
        b.setMargins(dp(16), dp(12), dp(16), dp(16));
        akar.addView(tombol, b);
        layar = this;
        gambar();
        cekLagi();
        return fragmentView;
    }

    private static TextView tulisan(Context x, int besar, int warna, LinearLayout ke, int atas) {
        TextView v = new TextView(x);
        v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, besar);
        v.setTextColor(Theme.getColor(warna));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(atas);
        ke.addView(v, l);
        return v;
    }

    @Override public void onResume() { super.onResume(); layar = this; gambar(); }
    @Override public void onFragmentDestroy() { super.onFragmentDestroy(); if (layar == this) layar = null; }

    private void cekLagi() {
        if (memeriksa || persen >= 0 || memasang) return;
        memeriksa = true;
        gagal = false;
        gambar();
        new Thread(() -> {
            boolean ok = true;
            try { periksa(); } catch (Exception e) { FileLog.e(e); ok = false; }
            final boolean hasil = ok;
            AndroidUtilities.runOnUIThread(() -> { memeriksa = false; gagal = !hasil; gambar(); });
        }).start();
    }

    private void ketuk() {
        String v = tersedia();
        if (persen >= 0 || memasang || memeriksa && v == null) return;
        if (v == null) { cekLagi(); return; }
        Activity a = getParentActivity();
        if (a == null) return;
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            showDialog(new AlertDialog.Builder(a).setTitle(t(R.string.PembaruanIzinJudul)).setMessage(t(R.string.PembaruanIzin))
                .setPositiveButton(t(R.string.PembaruanBukaSetelan), (d, w) -> {
                    try { a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))); } catch (Exception e) { FileLog.e(e); }
                }).setNegativeButton(t(R.string.Cancel), null).create());
            return;
        }
        unduh(v);
    }

    private void gambar() {
        if (tombol == null) return;
        String v = tersedia();
        int p = persen;
        boolean sibuk = p >= 0 || memasang;
        judul.setText(v == null ? "Appakabar " + versiKini() : "Appakabar " + v);
        long besar = ingat().getLong("besar", 0);
        ket.setText(memasang ? t(R.string.PembaruanMemasang) : p >= 0 ? LocaleController.formatString(R.string.PembaruanMengunduh, p + "%")
            : v != null ? LocaleController.formatString(R.string.PembaruanDari, versiKini(), AndroidUtilities.formatFileSize(besar))
            : memeriksa ? t(R.string.PembaruanMemeriksa) : t(gagal ? R.string.PembaruanGagalCek : R.string.PembaruanTerbaru));
        maju.setVisibility(sibuk ? View.VISIBLE : View.GONE);
        maju.setIndeterminate(memasang);
        if (p >= 0) maju.setProgress(p);
        catatan.setText(v == null ? "" : ingat().getString("catatan", "").replaceAll("(?m)^#+\\s*", "").replaceAll("(?m)^\\s*[-*]\\s+", "•  ").replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1").replace("**", "").replace("`", "").trim());
        tombol.setText(t(v == null ? R.string.PembaruanPeriksa : R.string.PembaruanPasang), false);
        tombol.setLoading(sibuk || memeriksa && v == null);
    }
}
