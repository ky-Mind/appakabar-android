package id.appakabar;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.MediaController;
import org.appakabar.messenger.MessageObject;
import org.appakabar.messenger.MessagesController;
import org.appakabar.messenger.R;
import org.appakabar.messenger.UserObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.ui.ActionBar.Theme;
import org.appakabar.ui.Components.AvatarDrawable;
import org.appakabar.ui.LaunchActivity;
import org.json.JSONObject;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashSet;

/**
 * Panggilan suara dan video. Sinyalnya lewat server Appakabar, jadi tersambung dengan web dan aplikasi lama.
 * Semua keadaan di kelas ini hanya disentuh dari utas utama.
 */
public final class Telepon {
    static final int NOTIF_DERING = 7201, NOTIF_JALAN = 7202, NOTIF_LUPUT = 7203;
    private static final int DERING_MS = 46000;

    static final class Panggilan {
        final int akun;
        final String id, lawan;
        final boolean keluar;
        final long ts = System.currentTimeMillis();
        String tawaran = "";
        boolean video;
        /** Sudah dijawab; urus: ditolak di sini atau diurus perangkat lain, jadi bukan panggilan tak terjawab. */
        boolean diangkat, urus;
        long mulai;
        final ArrayList<JSONObject> simpan = new ArrayList<>();
        Panggilan(int akun, String id, String lawan, boolean keluar, boolean video) { this.akun = akun; this.id = id; this.lawan = lawan; this.keluar = keluar; this.video = video; }
        Jembatan j() { return Jembatan.get(akun); }
    }

    static volatile Panggilan kini;
    static WeakReference<TeleponActivity> layar = new WeakReference<>(null);
    /** Notifikasi yang sedang berdering; null bila layar panggilan yang berdering. */
    static Notification dering;
    /** Dipanggil sesudah panggilan selesai, supaya daftar panggilan yang terbuka ikut diperbarui. */
    public static Runnable riwayat;

    private static final LinkedHashSet<String> terlihat = new LinkedHashSet<>(), usai = new LinkedHashSet<>();

    private Telepon() { }

    static Context c() { return ApplicationLoader.applicationContext; }
    static String t(int id) { return LocaleController.getString(id); }

    private static boolean catat(LinkedHashSet<String> s, String k) {
        if (!s.add(k)) return false;
        if (s.size() > 400) s.remove(s.iterator().next());
        return true;
    }

    // ---------- mulai ----------
    /** Tombol telepon di chat, profil, dan daftar panggilan. Izin mikrofon sudah diurus pemanggil. */
    public static void mulai(Activity a, int akun, long userId, boolean video) {
        if (a == null) return;
        if (kini != null) { Toast.makeText(a, t(R.string.TeleponSedang), Toast.LENGTH_SHORT).show(); buka(a, false); return; }
        if (teleponBiasa()) { Toast.makeText(a, t(R.string.TeleponBiasa), Toast.LENGTH_SHORT).show(); return; }
        String lawan = Jembatan.get(akun).email(userId);
        if (lawan == null || lawan.startsWith("g:") || lawan.equals(Jembatan.get(akun).aku)) return;
        kini = new Panggilan(akun, "k" + Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1e6), 36), lawan, true, video);
        buka(a, false);
    }

    static void buka(Context x, boolean berdering) {
        Intent i = new Intent(x, TeleponActivity.class);
        if (!(x instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (berdering) i.putExtra("dering", true);
        x.startActivity(i);
    }

    // ---------- sinyal ----------
    /** Satu kelompok sinyal dari server. Push dan sambungan tetap bisa membawa sinyal yang sama, jadi disaring dulu. */
    static void terima(int akun, ArrayList<JSONObject> daftar) {
        AndroidUtilities.runOnUIThread(() -> {
            for (int i = 0; i < daftar.size(); i++) {
                JSONObject e = daftar.get(i), d = e.optJSONObject("data");
                if (d == null || !catat(terlihat, akun + "|" + e.optLong("ts") + "|" + e.optString("from") + "|" + d)) continue;
                String dari = e.optString("from"), jenis = d.optString("type"), id = d.optString("id");
                if (jenis.equals("offer")) {
                    boolean batal = Jembatan.get(akun).jamServer() - e.optLong("ts") > 45000, urus = false;
                    for (int n = i + 1; n < daftar.size(); n++) {
                        JSONObject x = daftar.get(n).optJSONObject("data");
                        if (x == null || !id.equals(x.optString("id"))) continue;
                        String y = x.optString("type");
                        if (y.equals("cancel") || y.equals("end")) batal = true;
                        if (y.equals("handled")) urus = true;
                    }
                    if (batal || urus) { // sudah lewat sebelum sampai ke HP ini
                        if (catat(usai, id) && !urus) luput(akun, dari, d.optBoolean("video"));
                        continue;
                    }
                    masuk(akun, dari, id, d);
                } else lain(akun, dari, id, jenis, d);
            }
        });
    }

    private static void masuk(int akun, String dari, String id, JSONObject d) {
        if (usai.contains(id)) return;
        if (kini != null) { if (!kini.id.equals(id)) kirim(akun, dari, "busy", id); return; }
        if (teleponBiasa()) { kirim(akun, dari, "busy", id); return; }
        Panggilan p = new Panggilan(akun, id, dari, false, d.optBoolean("video"));
        p.tawaran = d.optString("sdp");
        kini = p;
        boolean tampak = !ApplicationLoader.mainInterfacePaused && ApplicationLoader.isScreenOn;
        if (tampak) buka(LaunchActivity.instance != null ? LaunchActivity.instance : c(), true);
        else {
            dering = notifDering(p);
            if (!TeleponLayanan.nyala()) nm().notify(NOTIF_DERING, dering);
        }
        AndroidUtilities.runOnUIThread(() -> { if (kini == p && !p.diangkat && layar.get() == null) tutup(p); }, DERING_MS);
    }

    private static void lain(int akun, String dari, String id, String jenis, JSONObject d) {
        Panggilan p = kini;
        if (p == null || p.akun != akun || !p.id.equals(id) || !dari.equals(p.lawan)) {
            if (jenis.equals("cancel") || jenis.equals("end") || jenis.equals("handled")) catat(usai, id);
            return;
        }
        if (jenis.equals("handled")) { if (p.keluar || p.diangkat) return; p.urus = true; }
        TeleponActivity a = layar.get();
        if (a != null && a.siap) { a.sampaikan(d); return; }
        if (jenis.equals("cancel") || jenis.equals("end") || jenis.equals("handled")) { tutup(p); if (a != null) a.finish(); }
        else p.simpan.add(d);
    }

    static void kirim(int akun, String ke, String jenis, String id) {
        new Thread(() -> {
            try { Jembatan.get(akun).api("/api/signal", Jembatan.o("to", ke, "data", Jembatan.o("type", jenis, "id", id))); }
            catch (Exception e) { FileLog.e(e); }
        }, "sinyal").start();
    }

    /** Tolak dari notifikasi atau sebelum layar panggilan siap. */
    static void tolak() {
        Panggilan p = kini;
        if (p == null || p.keluar || p.diangkat) return;
        p.urus = true;
        kirim(p.akun, p.lawan, "decline", p.id);
        TeleponActivity a = layar.get();
        tutup(p);
        if (a != null) a.finish();
    }

    /** Panggilan p benar-benar selesai. Aman dipanggil dua kali. */
    static void tutup(Panggilan p) {
        if (p == null || kini != p) return;
        kini = null;
        catat(usai, p.id);
        hentiDering();
        TeleponLayanan.padam();
        if (!p.keluar && !p.diangkat && !p.urus) luput(p.akun, p.lawan, p.video);
        tombol(LaunchActivity.instance);
        AndroidUtilities.runOnUIThread(() -> { if (riwayat != null) riwayat.run(); }, 1200);
    }

    static void diangkat(Panggilan p) {
        if (p.diangkat) return;
        p.diangkat = true;
        p.mulai = System.currentTimeMillis();
        hentiDering();
        TeleponLayanan.nyala();
    }

    static void hentiDering() { dering = null; nm().cancel(NOTIF_DERING); }

    /** Sedang memakai telepon biasa. Hanya diperiksa kalau izinnya memang sudah ada. */
    static boolean teleponBiasa() {
        try {
            if (c().checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return false;
            android.telephony.TelephonyManager m = (android.telephony.TelephonyManager) c().getSystemService(Context.TELEPHONY_SERVICE);
            return m != null && m.getCallState() != android.telephony.TelephonyManager.CALL_STATE_IDLE;
        } catch (Exception e) { return false; }
    }

    static void jedaMusik() {
        MediaController m = MediaController.getInstance();
        MessageObject o = m.getPlayingMessageObject();
        if (o != null && !m.isMessagePaused()) m.pauseMessage(o);
    }

    // ---------- setelan nada dan getar ----------
    static SharedPreferences setelan(int akun) { return MessagesController.getNotificationsSettings(akun); }

    static Uri nada(int akun) {
        String s = setelan(akun).getString("CallsRingtonePath", null);
        if ("NoSound".equals(s)) return null;
        Uri bawaan = android.provider.Settings.System.DEFAULT_RINGTONE_URI;
        if (s == null || bawaan != null && s.equals(bawaan.getPath())) return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        return Uri.parse(s);
    }

    /** Pola getar menurut setelan, atau null bila tidak bergetar. */
    static long[] getar(int akun) {
        int v = setelan(akun).getInt("vibrate_calls", 0), mode = ((AudioManager) c().getSystemService(Context.AUDIO_SERVICE)).getRingerMode();
        if (v == 2 || mode == AudioManager.RINGER_MODE_SILENT || v == 4 && mode != AudioManager.RINGER_MODE_VIBRATE) return null;
        long ms = v == 1 ? 350 : v == 3 ? 1400 : 700;
        return new long[]{0, ms, 500};
    }

    static boolean hemat() {
        int v = MessagesController.getGlobalMainSettings().getInt("VoipDataSaving", org.appakabar.ui.Components.voip.VoIPHelper.getDataSavingDefault());
        return v == 2 || v == 1 && !ApplicationLoader.isConnectedOrConnectingToWiFi() || v == 3 && ApplicationLoader.isRoaming();
    }

    // ---------- notifikasi ----------
    static NotificationManager nm() { return (NotificationManager) c().getSystemService(Context.NOTIFICATION_SERVICE); }

    private static Notification.Builder pembuat(String kanal, int nama, int penting, int akun, boolean bunyi) {
        if (Build.VERSION.SDK_INT < 26) return new Notification.Builder(c());
        NotificationManager m = nm();
        String id = kanal;
        if (bunyi) { // nada dan getar kanal tidak bisa diubah, jadi tiap pilihan punya kanalnya sendiri
            Uri u = nada(akun);
            int v = setelan(akun).getInt("vibrate_calls", 0);
            id = kanal + "_" + Integer.toHexString((u + "|" + v).hashCode());
            for (NotificationChannel k : m.getNotificationChannels()) if (k.getId().startsWith(kanal + "_") && !k.getId().equals(id)) m.deleteNotificationChannel(k.getId());
            if (m.getNotificationChannel(id) == null) {
                NotificationChannel k = new NotificationChannel(id, t(nama), penting);
                k.setSound(u, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                k.enableVibration(v != 2);
                if (v != 2) k.setVibrationPattern(new long[]{0, v == 1 ? 350 : v == 3 ? 1400 : 700, 500});
                k.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                m.createNotificationChannel(k);
            }
        } else {
            NotificationChannel k = new NotificationChannel(id, t(nama), penting);
            if (penting <= NotificationManager.IMPORTANCE_LOW) { k.setSound(null, null); k.enableVibration(false); }
            m.createNotificationChannel(k);
        }
        return new Notification.Builder(c(), id);
    }

    static String nama(int akun, String email) {
        TLRPC.User u = Jembatan.get(akun).user(email);
        String n = u == null ? null : UserObject.getUserName(u);
        return n == null || n.trim().isEmpty() ? email : n;
    }

    static Bitmap foto(int akun, String email) {
        int s = AndroidUtilities.dp(64);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas k = new Canvas(b);
        TLRPC.User u = Jembatan.get(akun).user(email);
        try {
            if (u != null && u.photo != null && u.photo.photo_small != null) {
                File f = FileLoader.getInstance(akun).getPathToAttach(u.photo.photo_small, true);
                Bitmap g = f != null && f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
                if (g != null) {
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                    BitmapShader x = new BitmapShader(g, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    float z = s / (float) Math.min(g.getWidth(), g.getHeight());
                    m.setScale(z, z);
                    m.postTranslate((s - g.getWidth() * z) / 2f, (s - g.getHeight() * z) / 2f);
                    x.setLocalMatrix(m);
                    p.setShader(x);
                    k.drawCircle(s / 2f, s / 2f, s / 2f, p);
                    return b;
                }
            }
            AvatarDrawable d = new AvatarDrawable(u);
            d.setTextSize(AndroidUtilities.dp(26));
            d.setBounds(0, 0, s, s);
            d.draw(k);
        } catch (Exception e) { FileLog.e(e); }
        return b;
    }

    private static PendingIntent kerja(String apa, int no) {
        return PendingIntent.getBroadcast(c(), no, new Intent(c(), Tombol.class).setAction(apa), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent layarNya(String kerja, int no) {
        Intent i = new Intent(c(), TeleponActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (kerja != null) i.putExtra("kerja", kerja);
        return PendingIntent.getActivity(c(), no, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Notification notifDering(Panggilan p) {
        PendingIntent buka = layarNya(null, 7211), jawab = layarNya("accept", 7212), tolak = kerja("tolak", 7213);
        String n = nama(p.akun, p.lawan);
        Bitmap f = foto(p.akun, p.lawan);
        Notification.Builder b = pembuat("telepon", R.string.TeleponKanalMasuk, NotificationManager.IMPORTANCE_HIGH, p.akun, true)
            .setSmallIcon(R.drawable.notification).setColor(0xFF79A10B)
            .setContentTitle(n).setContentText(t(p.video ? R.string.TeleponVideoMasuk : R.string.TeleponSuaraMasuk))
            .setCategory(Notification.CATEGORY_CALL).setPriority(Notification.PRIORITY_MAX).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true).setContentIntent(buka).setFullScreenIntent(buka, true);
        if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(DERING_MS);
        else {
            Uri u = nada(p.akun);
            if (u != null) b.setSound(u, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build());
            long[] g = getar(p.akun);
            if (g != null) b.setVibrate(g);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            b.setStyle(Notification.CallStyle.forIncomingCall(new Person.Builder().setName(n).setIcon(Icon.createWithBitmap(f)).setImportant(true).build(), tolak, jawab))
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        } else {
            b.setLargeIcon(f)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c(), R.drawable.ic_call_notification_decline), t(R.string.TeleponTolak), tolak).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c(), R.drawable.ic_call_notification_answer), t(R.string.TeleponTerima), jawab).build());
        }
        Notification r = b.build();
        r.flags |= Notification.FLAG_INSISTENT;
        return r;
    }

    static Notification notifJalan() {
        Panggilan p = kini;
        PendingIntent akhiri = kerja("akhiri", 7214);
        Notification.Builder b = pembuat("telepon-jalan", R.string.TeleponKanalJalan, NotificationManager.IMPORTANCE_LOW, 0, false)
            .setSmallIcon(R.drawable.notification).setColor(0xFF79A10B)
            .setContentTitle(p == null ? "Appakabar" : nama(p.akun, p.lawan)).setContentText(t(R.string.TeleponBerlangsung))
            .setCategory(Notification.CATEGORY_CALL).setOngoing(true).setContentIntent(layarNya(null, 7211));
        if (p == null) return b.build();
        if (p.mulai > 0) b.setWhen(p.mulai).setUsesChronometer(true).setShowWhen(true);
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.setLargeIcon(foto(p.akun, p.lawan))
            .addAction(new Notification.Action.Builder(Icon.createWithResource(c(), R.drawable.ic_call_notification_decline), t(R.string.TeleponAkhiri), akhiri).build()).build();
    }

    private static void luput(int akun, String dari, boolean video) {
        try {
            Intent i = new Intent(c(), LaunchActivity.class).setAction("com.tmessages.openchat" + dari.hashCode()).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("userId", Jembatan.get(akun).no(dari)).putExtra("currentAccount", akun);
            int no = NOTIF_LUPUT + 10 + (dari.hashCode() & 0xffff);
            nm().notify("luput" + akun, no, pembuat("telepon-luput", R.string.TeleponKanalLuput, NotificationManager.IMPORTANCE_DEFAULT, akun, false)
                .setSmallIcon(R.drawable.notification).setColor(0xFF79A10B).setContentTitle(nama(akun, dari))
                .setContentText(t(video ? R.string.TeleponVideoLuput : R.string.TeleponSuaraLuput)).setLargeIcon(foto(akun, dari))
                .setCategory(Notification.CATEGORY_MISSED_CALL).setAutoCancel(true).setShowWhen(true).setWhen(System.currentTimeMillis())
                .setContentIntent(PendingIntent.getActivity(c(), no, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        } catch (Exception e) { FileLog.e(e); }
    }

    /** Tombol Tolak dan Akhiri di notifikasi. */
    public static class Tombol extends BroadcastReceiver {
        @Override public void onReceive(Context x, Intent i) {
            if ("tolak".equals(i.getAction())) { tolak(); return; }
            TeleponActivity a = layar.get();
            if (a != null && a.siap) a.js("hangup()");
            else if (kini != null) { kirim(kini.akun, kini.lawan, kini.keluar && !kini.diangkat ? "cancel" : "end", kini.id); tutup(kini); if (a != null) a.finish(); }
        }
    }

    // ---------- tombol kembali ke panggilan ----------
    /** Selama ada panggilan, tombol hijau di layar utama membuka lagi layar panggilannya. */
    public static void tombol(Activity a) {
        if (a == null) return;
        ViewGroup isi = a.findViewById(android.R.id.content);
        if (isi == null) return;
        ImageView v = isi.findViewWithTag("telepon");
        if (kini == null) { if (v != null) isi.removeView(v); return; }
        if (v != null) return;
        v = new ImageView(a);
        v.setTag("telepon");
        v.setImageResource(R.drawable.ic_call_notification_answer);
        v.setColorFilter(0xFFFFFFFF);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(Theme.createSimpleSelectorCircleDrawable(AndroidUtilities.dp(52), 0xFF5F8200, 0xFF4D6800));
        v.setElevation(AndroidUtilities.dp(6));
        v.setContentDescription(t(R.string.TeleponKembali));
        v.setOnClickListener(x -> buka(a, false));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(AndroidUtilities.dp(52), AndroidUtilities.dp(52), Gravity.RIGHT | Gravity.TOP);
        p.topMargin = AndroidUtilities.statusBarHeight + AndroidUtilities.dp(132);
        p.rightMargin = AndroidUtilities.dp(14);
        isi.addView(v, p);
    }
}
