package id.appakabar;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Vibrator;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.ui.ActionBar.Theme;
import org.appakabar.ui.Components.AvatarDrawable;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * Layar panggilan. Suara dan gambarnya memakai WebRTC milik WebView sistem (assets/telepon/call.html),
 * sama dengan web dan aplikasi lama, jadi ketiganya bisa saling menelepon.
 */
public class TeleponActivity extends Activity {
    private static final String PIP = "id.appakabar.TELEPON_PIP";
    private static final int IZIN_MULAI = 3, IZIN_KAMERA = 4;

    /** Panggilan yang ditampilkan layar ini; tidak pernah berganti selama layarnya hidup. */
    private Telepon.Panggilan p;
    private WebView web;
    /** Halaman sudah mengambil datanya, jadi sinyal berikutnya boleh langsung disampaikan. */
    volatile boolean siap;
    private volatile String nanti = "";
    private Ringtone nada;
    private Vibrator getar;
    private PowerManager.WakeLock prox;
    private AudioManager am;
    private int amanAtas, amanBawah;

    private boolean aktif() { return p != null && Telepon.kini == p; }

    private void kabar(int teks) { Toast.makeText(this, Telepon.t(teks), Toast.LENGTH_SHORT).show(); }

    private boolean keras;               // pengguna ingin loudspeaker
    private Object pantauSuara;          // pendengar perubahan jalur suara (Android 12+)
    private int ulangSuara;

    /**
     * Arahkan suara panggilan: loudspeaker, atau headset Bluetooth bila ada, atau speaker telinga.
     * Di Android 12+ setSpeakerphoneOn kalah oleh mesin panggilan WebView, jadi alatnya dipilih langsung.
     */
    private void arahkan(boolean on) {
        if (am == null) return;
        keras = on;
        setVolumeControlStream(AudioManager.STREAM_VOICE_CALL);  // tombol volume mengatur suara panggilan
        ulangSuara = 0;
        // layar hanya mati di dekat telinga saat suaranya keluar dari speaker telinga
        if (prox != null) try { if (on && prox.isHeld()) prox.release(); else if (!on && !prox.isHeld()) prox.acquire(3 * 60 * 60 * 1000L); } catch (Exception ignored) { }
        pasangSuara();
        for (int ms : new int[]{400, 1500}) AndroidUtilities.runOnUIThread(this::jagaSuara, ms);  // WebView bisa memilih ulang saat suara mulai mengalir
    }

    private void pasangSuara() {
        if (am == null) return;
        try {
            if (am.getMode() != AudioManager.MODE_IN_COMMUNICATION) am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            if (Build.VERSION.SDK_INT < 31) { am.setSpeakerphoneOn(keras); return; }
            android.media.AudioDeviceInfo pilih = null;
            for (android.media.AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
                int t = d.getType();
                if (keras ? t == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : luar(t)) { pilih = d; break; }
                if (!keras && t == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) pilih = d;
            }
            if (pilih == null || !am.setCommunicationDevice(pilih)) am.setSpeakerphoneOn(keras);
        } catch (Exception e) { am.setSpeakerphoneOn(keras); }
    }

    /** Headset kabel, USB, atau Bluetooth. */
    private static boolean luar(int t) { return t != android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && t != android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE; }

    private void jagaSuara() {
        if (am == null || isDestroyed() || (p != null && !p.keluar && !p.diangkat) || Build.VERSION.SDK_INT < 31) return;
        android.media.AudioDeviceInfo d = am.getCommunicationDevice();
        int t = d == null ? -1 : d.getType();
        boolean benar = keras ? t == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : t != -1 && t != android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
        if (!benar && ulangSuara++ < 6) pasangSuara();
    }


    // ---------- layar ----------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = Telepon.kini;
        TeleponActivity lama = Telepon.layar.get();
        if (p == null || lama != null && lama != this && !lama.isDestroyed()) { p = null; finish(); return; }
        Telepon.layar = new WeakReference<>(this);
        Telepon.jedaMusik();
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        String kerja = getIntent().getStringExtra("kerja");
        if (kerja != null) nanti = kerja;
        if (!p.keluar && getIntent().getBooleanExtra("dering", false)) mulaiDering();
        web = new WebView(this);
        web.setBackgroundColor(0xFF12301F);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Jembatannya(), "KabarCall");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!"appakabar.local".equals(r.getUrl().getHost())) return null;
                try {
                    if ("/layar".equals(r.getUrl().getPath())) {
                        Layar l = bagi;
                        byte[] g = l == null ? null : l.gambar();
                        return g == null ? new WebResourceResponse("text/plain", "utf-8", 503, "kosong", new java.util.HashMap<>(), new java.io.ByteArrayInputStream(new byte[0]))
                            : new WebResourceResponse("image/jpeg", null, new java.io.ByteArrayInputStream(g));
                    }
                    if ("/call.html".equals(r.getUrl().getPath())) {
                        InputStream in = getAssets().open("telepon/call.html");
                        return new WebResourceResponse("text/html", "utf-8", in);
                    }
                } catch (Exception e) { FileLog.e(e); }
                return new WebResourceResponse("text/plain", "utf-8", 404, "tidak ada", new java.util.HashMap<>(), new java.io.ByteArrayInputStream(new byte[0]));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) { runOnUiThread(() -> r.grant(r.getResources())); }
        });
        // layar penuh sampai ke belakang bilah sistem; halaman yang memberi jaraknya
        web.setOnApplyWindowInsetsListener((v, x) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = x.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                amanAtas = i.top; amanBawah = i.bottom;
            } else { amanAtas = x.getSystemWindowInsetTop(); amanBawah = x.getSystemWindowInsetBottom(); }
            js("window.setAman&&setAman(" + dp(amanAtas) + "," + dp(amanBawah) + ")");
            return x;
        });
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        setContentView(web);
        web.loadUrl("https://appakabar.local/call.html");
        if (!p.video) { // layar mati di dekat telinga
            try {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) prox = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "appakabar:panggilan");
            } catch (Exception e) { FileLog.e(e); }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            AudioManager.OnCommunicationDeviceChangedListener l = d -> jagaSuara();
            am.addOnCommunicationDeviceChangedListener(getMainExecutor(), l);
            pantauSuara = l;
        }
        keras = p.video;
        // selama berdering jalur suara dibiarkan normal, supaya nada dering keluar dari loudspeaker
        if (p.keluar) { arahkan(keras); TeleponLayanan.nyala(); } else setVolumeControlStream(AudioManager.STREAM_RING);
    }

    private static int dp(int px) { return Math.round(px / AndroidUtilities.density); }

    /** Tombol Terima di notifikasi saat layar panggilan sudah terbuka. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String k = i.getStringExtra("kerja");
        if (k == null || !aktif() || p.keluar) return;
        if (siap) js("if(c.state==='ringing')accept()"); else nanti = k;
    }

    private boolean izin(String x) { return checkSelfPermission(x) == PackageManager.PERMISSION_GRANTED; }

    @Override public void onRequestPermissionsResult(int kode, String[] n, int[] r) {
        minta = false;
        if (kode == IZIN_KAMERA) js("window.izinKamera&&izinKamera(" + izin(Manifest.permission.CAMERA) + ")");
        else if (kode == IZIN_MULAI) { // kamera boleh ditolak: panggilan lanjut dengan suara
            boolean ok = izin(Manifest.permission.RECORD_AUDIO);
            if (!ok) kabar(R.string.TeleponButuhMikrofon);
            js("window.izinMulai&&izinMulai(" + ok + ")");
        }
    }

    void js(String s) { if (web != null) web.evaluateJavascript(s, null); }

    void sampaikan(JSONObject d) { js("onSignal(" + d + ")"); }

    // ---------- gambar kecil (picture-in-picture) ----------
    private volatile boolean hidup, gambar, bisu;
    private int vw, vh;
    private boolean minta;  // dialog izin sistem sedang terbuka
    private android.content.BroadcastReceiver tombol;

    private boolean bisaPip() { return Build.VERSION.SDK_INT >= 26 && hidup && (gambar || bagi != null) && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE); }

    private android.app.PictureInPictureParams pip() {
        int w = vw > 0 && vh > 0 && gambar ? vw : 9, h = vw > 0 && vh > 0 && gambar ? vh : 16;
        float r = w / (float) h;
        if (r < 0.45f) { w = 45; h = 100; } else if (r > 2.2f) { w = 22; h = 10; }
        ArrayList<android.app.RemoteAction> a = new ArrayList<>();
        a.add(aksi(bisu ? R.drawable.msg_voice_muted : R.drawable.calls_unmute, bisu ? R.string.TeleponBunyikan : R.string.TeleponBisukan, "mute"));
        a.add(aksi(R.drawable.ic_call_end_white_24dp, R.string.TeleponAkhiri, "hangup"));
        return new android.app.PictureInPictureParams.Builder().setAspectRatio(new android.util.Rational(w, h)).setActions(a).build();
    }

    private android.app.RemoteAction aksi(int ikon, int nama, String kerja) {
        android.app.PendingIntent p = android.app.PendingIntent.getBroadcast(this, kerja.hashCode(), new Intent(PIP).setPackage(getPackageName()).putExtra("kerja", kerja), android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        return new android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, ikon), Telepon.t(nama), Telepon.t(nama), p);
    }

    private boolean kecilkan() {
        if (!bisaPip()) return false;
        try { return enterPictureInPictureMode(pip()); } catch (Exception e) { return false; }
    }

    /** Tombol Home atau pindah aplikasi saat video: panggilan mengecil dan tetap terlihat, seperti WhatsApp. */
    @Override protected void onUserLeaveHint() { super.onUserLeaveHint(); if (!minta) kecilkan(); }

    @Override public void onPictureInPictureModeChanged(boolean on, android.content.res.Configuration cf) {
        super.onPictureInPictureModeChanged(on, cf);
        js("setPip(" + on + ")");
        if (on && tombol == null) {
            tombol = new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { js("hangup".equals(i.getStringExtra("kerja")) ? "hangup()" : "toggleMute()"); }
            };
            android.content.IntentFilter f = new android.content.IntentFilter(PIP);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(tombol, f, RECEIVER_NOT_EXPORTED); else registerReceiver(tombol, f);
        } else if (!on) lepasTombol();
    }

    private void lepasTombol() { if (tombol != null) { unregisterReceiver(tombol); tombol = null; } }

    // ---------- bagikan layar ----------
    private volatile Layar bagi;

    private void mintaLayar() {
        if (bagi != null || minta) return;
        minta = true;
        try { startActivityForResult(((android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE)).createScreenCaptureIntent(), 5); }
        catch (Exception e) { minta = false; kabar(R.string.TeleponLayarTidak); }
    }

    @Override protected void onActivityResult(int req, int res, Intent d) {
        super.onActivityResult(req, res, d);
        if (req != 5) return;
        minta = false;
        if (res != RESULT_OK || d == null || !aktif()) return;
        TeleponLayanan.bagi(true);  // harus menyala sebelum layar boleh diambil
        TeleponLayanan.nyala();
        cobaLayar(res, d, 0);
    }

    private void cobaLayar(int res, Intent d, int ke) {
        if (isDestroyed() || !aktif()) { TeleponLayanan.bagi(false); return; }
        Layar l = new Layar(() -> { bagi = null; TeleponLayanan.bagi(false); js("layarMati()"); });
        if (l.mulai(this, res, d)) { bagi = l; js("layarMulai()"); }
        else if (ke < 4) AndroidUtilities.runOnUIThread(() -> cobaLayar(res, d, ke + 1), 250);  // layanannya baru dinyalakan
        else { TeleponLayanan.bagi(false); kabar(R.string.TeleponLayarGagal); }
    }

    private void hentiLayar() {
        Layar l = bagi;
        bagi = null;
        if (l == null) return;
        l.henti();
        TeleponLayanan.bagi(false);
    }


    // ---------- dering di layar ini ----------
    private void mulaiDering() {
        try {
            Uri u = Telepon.nada(p.akun);
            nada = u == null ? null : RingtoneManager.getRingtone(this, u);
            if (nada != null) {
                nada.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                if (Build.VERSION.SDK_INT >= 28) nada.setLooping(true);
                nada.play();
            }
        } catch (Exception e) { FileLog.e(e); }
        try {
            long[] g = Telepon.getar(p.akun);
            if (g != null) {
                getar = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                getar.vibrate(g, 0, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build());
            }
        } catch (Exception e) { FileLog.e(e); }
    }

    private void hentiDering() {
        if (getar != null) { getar.cancel(); getar = null; }
        if (nada != null) { try { nada.stop(); } catch (Exception ignore) { } nada = null; }
        if (aktif()) Telepon.hentiDering();
    }

    @Override public void onBackPressed() { if (!kecilkan()) moveTaskToBack(true); }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (Telepon.layar.get() == this) Telepon.layar = new WeakReference<>(null);
        if (p == null) return;
        hentiLayar();
        lepasTombol();
        if (nada != null || getar != null) hentiDering();
        if (prox != null && prox.isHeld()) prox.release();
        if (am != null) {
            if (Build.VERSION.SDK_INT >= 31) try { if (pantauSuara != null) am.removeOnCommunicationDeviceChangedListener((AudioManager.OnCommunicationDeviceChangedListener) pantauSuara); am.clearCommunicationDevice(); } catch (Exception ignore) { }
            am.setSpeakerphoneOn(false);
            am.setMode(AudioManager.MODE_NORMAL);
            am = null;
        }
        if (web != null) { web.destroy(); web = null; }
        if (aktif() && (p.keluar || p.diangkat)) { // layarnya dibuang sistem: tanpa halaman ini panggilannya tidak mungkin lanjut
            Telepon.kirim(p.akun, p.lawan, p.diangkat ? "end" : "cancel", p.id);
            if (p.keluar) catatRiwayat();
            Telepon.tutup(p);
        }
    }

    private void catatRiwayat() {
        final Telepon.Panggilan x = p;
        new Thread(() -> {
            try { x.j().api("/api/calls", Jembatan.o("id", x.id, "to", x.lawan, "video", x.video, "ts", x.ts, "dur", x.diangkat ? (System.currentTimeMillis() - x.mulai) / 1000 : 0, "outcome", x.diangkat ? "answered" : "missed")); }
            catch (Exception e) { FileLog.e(e); }
        }).start();
    }

    /** Teks halaman panggilan ditulis dalam bahasa Indonesia; untuk bahasa lain dipakai padanan Inggrisnya. */
    private static JSONObject kata() throws Exception {
        JSONObject o = new JSONObject();
        String b = LocaleController.getInstance().getCurrentLocale().getLanguage();
        if (b.equals("id") || b.equals("in")) return o;
        String[] k = {"Memanggil…", "Calling…", "Panggilan video masuk", "Incoming video call", "Panggilan suara masuk", "Incoming voice call", "Menyambungkan…", "Connecting…",
                "Tolak", "Decline", "Terima", "Accept", "Speaker", "Speaker", "Kamera", "Camera", "Video", "Video", "Layar", "Screen", "Bisu", "Mute", "Akhiri", "End",
                "Perkecil", "Minimize", "Balik kamera", "Flip camera", "meminta beralih ke panggilan video", "wants to switch to a video call", "Beralih", "Switch", "Meminta beralih ke video…", "Asking to switch to video…",
                "Batal", "Cancel", "Anda membagikan layar", "You are sharing your screen", "Berhenti", "Stop", "Permintaan video tidak dijawab", "No answer to the video request", "Kamera tidak bisa dipakai", "Can't use the camera",
                "membagikan layar", "is sharing their screen", "tidak ingin beralih ke video", "doesn't want to switch to video", "Mikrofon/kamera tidak bisa dipakai", "Can't use the microphone or camera",
                "Dijawab di perangkat lain", "Answered on another device", "Ditolak di perangkat lain", "Declined on another device", "Panggilan ditolak", "Call declined", "Sedang dalam panggilan lain", "On another call",
                "Koneksi gagal", "Connection failed", "Panggilan berakhir", "Call ended"};
        for (int i = 0; i < k.length; i += 2) o.put(k[i], k[i + 1]);
        return o;
    }

    private final class Jembatannya {
        @JavascriptInterface public String config() {
            final String[] hasil = {"{}"};
            final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
            // diambil di utas utama supaya tidak ada sinyal yang terselip antara daftar tertunda dan "siap"
            runOnUiThread(() -> { try { hasil[0] = data(); } catch (Exception e) { FileLog.e(e); } finally { l.countDown(); } });
            try { l.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignore) { }
            return hasil[0];
        }

        private String data() throws Exception {
            if (!aktif()) return "{}";
            Jembatan j = p.j();
            JSONArray tunda = new JSONArray();
            for (JSONObject d : p.simpan) tunda.put(d);
            p.simpan.clear();
            siap = true;
            TLRPC.User u = j.user(p.lawan);
            String nama = Telepon.nama(p.akun, p.lawan), foto = j.berkasFoto(p.lawan);
            if (!foto.isEmpty()) foto = j.alamat() + "/media/" + Uri.encode(foto) + "?t=" + Uri.encode(j.token());
            int warna = Theme.getColor(Theme.keys_avatar_background[AvatarDrawable.getColorIndex(u == null ? 0 : u.id)]);
            return Jembatan.o("base", j.alamat(), "token", j.token(), "me", j.aku, "id", p.id, "peer", p.lawan, "name", nama, "avatar", foto,
                "letter", nama.isEmpty() ? "?" : new String(Character.toChars(Character.toUpperCase(nama.codePointAt(0)))), "color", String.format("#%06X", warna & 0xFFFFFF),
                "video", p.video, "out", p.keluar, "bagi", true, "hemat", Telepon.hemat(), "kata", kata(), "offer", p.tawaran, "act", nanti,
                "atas", dp(amanAtas), "bawah", dp(amanBawah), "buffered", tunda).toString();
        }

        /** Terima ditekan: minta mikrofon (dan kamera) bila belum diizinkan. */
        @JavascriptInterface public void mintaIzin() {
            runOnUiThread(() -> {
                hentiDering();
                if (aktif()) TeleponLayanan.nyala(); // notifikasi yang berdering diganti yang senyap selama kotak izin tampil
                ArrayList<String> x = new ArrayList<>();
                if (!izin(Manifest.permission.RECORD_AUDIO)) x.add(Manifest.permission.RECORD_AUDIO);
                if (aktif() && p.video && !izin(Manifest.permission.CAMERA)) x.add(Manifest.permission.CAMERA);
                if (x.isEmpty()) { js("izinMulai(true)"); return; }
                if (Build.VERSION.SDK_INT >= 26) { // kotak izin tidak bisa tampil di atas layar terkunci
                    android.app.KeyguardManager k = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                    if (k != null && k.isKeyguardLocked()) k.requestDismissKeyguard(TeleponActivity.this, null);
                }
                minta = true;
                requestPermissions(x.toArray(new String[0]), IZIN_MULAI);
            });
        }

        @JavascriptInterface public void answered() {
            runOnUiThread(() -> { if (!aktif()) return; hentiDering(); Telepon.diangkat(p); arahkan(keras); });
        }

        /** Ditolak lewat tombol di halaman: bukan panggilan tak terjawab. */
        @JavascriptInterface public void diurus() { runOnUiThread(() -> { if (p != null) p.urus = true; }); }

        @JavascriptInterface public void keadaan(boolean live, boolean video, boolean mute, int w, int h) {
            runOnUiThread(() -> {
                boolean ganti = bisu != mute || vw != w || vh != h;
                hidup = live; gambar = video; bisu = mute; vw = w; vh = h;
                if (ganti && Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode()) try { setPictureInPictureParams(pip()); } catch (Exception ignore) { }
            });
        }

        @JavascriptInterface public void kecil() { runOnUiThread(TeleponActivity.this::onBackPressed); }

        @JavascriptInterface public void izinKamera() {
            runOnUiThread(() -> { if (izin(Manifest.permission.CAMERA)) js("izinKamera(true)"); else { minta = true; requestPermissions(new String[]{Manifest.permission.CAMERA}, IZIN_KAMERA); } });
        }

        /** Panggilan suara menjadi video: suara ke loudspeaker, layar tidak lagi mati di dekat telinga. */
        @JavascriptInterface public void jadiVideo() {
            runOnUiThread(() -> { if (!aktif()) return; p.video = true; arahkan(true); if (prox != null && prox.isHeld()) prox.release(); prox = null; TeleponLayanan.nyala(); });
        }

        @JavascriptInterface public void bagi() { runOnUiThread(TeleponActivity.this::mintaLayar); }

        @JavascriptInterface public void hentiBagi() { runOnUiThread(TeleponActivity.this::hentiLayar); }

        /** Ada permintaan beralih ke video saat layar panggilan ditinggalkan. */
        @JavascriptInterface public void perhatian() {
            runOnUiThread(() -> { try { ((Vibrator) getSystemService(VIBRATOR_SERVICE)).vibrate(60); } catch (Exception ignore) { } });
        }

        @JavascriptInterface public void speaker(boolean on) { runOnUiThread(() -> arahkan(on)); }

        @JavascriptInterface public void ended() { runOnUiThread(() -> { hentiDering(); Telepon.tutup(p); finish(); }); }
    }
}
