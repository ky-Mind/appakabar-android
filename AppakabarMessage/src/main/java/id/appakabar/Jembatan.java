/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.NotificationCenter;
import org.appakabar.tgnet.SerializedData;
import org.appakabar.messenger.AccountInstance;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.UserConfig;
import org.appakabar.messenger.Utilities;
import org.appakabar.tgnet.TLObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.tl.TL_account;
import org.appakabar.tgnet.tl.TL_update;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pengganti server Appakabar: setiap permintaan aplikasi dijawab dari server Appakabar.
 * Tidak ada satu pun permintaan yang diteruskan ke Appakabar.
 */
public final class Jembatan {
    public interface Jawab { void run(TLObject hasil, TLRPC.TL_error galat); }

    public static final boolean AKTIF = true;
    private static final Jembatan[] SEMUA = new Jembatan[UserConfig.MAX_ACCOUNT_COUNT];

    public static synchronized Jembatan get(int akun) {
        if (SEMUA[akun] == null) SEMUA[akun] = new Jembatan(akun);
        return SEMUA[akun];
    }

    static final class Gagal extends IOException {
        final int kode;
        Gagal(int kode, String pesan) { super(pesan); this.kode = kode; }
    }

    private final int akun;
    private final SharedPreferences pref;
    private final SQLiteDatabase db;
    final Berkas berkas;
    private final Status status = new Status(this);
    private final Aksi aksi = new Aksi(this);
    private final Reaksi reaksi = new Reaksi(this);
    final Kaya kaya = new Kaya(this);
    private final ExecutorService kerja = Executors.newFixedThreadPool(8);
    private final Object kunci = new Object();
    /** Kunci (email atau "g:id") menurut nomor yang dipakai Appakabar. */
    private final HashMap<Long, String> nomor = new HashMap<>();
    private final HashMap<String, JSONObject> orang = new HashMap<>(), grup = new HashMap<>();
    private final HashSet<String> kontak = new HashSet<>(), kirimanku = new HashSet<>();
    private volatile String token;
    volatile String aku;
    private volatile boolean terisi;
    private Thread pantau;

    private Jembatan(int akun) {
        this.akun = akun;
        Context c = ApplicationLoader.applicationContext;
        pref = c.getSharedPreferences("jembatan" + akun, Context.MODE_PRIVATE);
        db = c.openOrCreateDatabase("jembatan" + akun + ".db", Context.MODE_PRIVATE, null);
        db.execSQL("CREATE TABLE IF NOT EXISTS pesan(id INTEGER PRIMARY KEY, chat TEXT NOT NULL, j TEXT NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS pesan_chat ON pesan(chat, id)");
        db.execSQL("CREATE TABLE IF NOT EXISTS jurnal(pts INTEGER PRIMARY KEY, id INTEGER NOT NULL)");
        berkas = new Berkas(db, new Berkas.Server() {
            @Override public String alamat() { return Jembatan.this.alamat(); }
            @Override public String token() { return token; }
        }, akun);
        token = pref.getString("token", "");
        aku = pref.getString("aku", "");
        try {
            String m = pref.getString("meta", "");
            if (!m.isEmpty()) isiMeta(new JSONObject(m));
        } catch (Exception e) { FileLog.e(e); }
        if (masuk()) mulaiPantau();
    }

    /** Email di balik nomor pengguna; kosong bila tidak dikenal. */
    public String email(long id) {
        synchronized (nomor) { String k = nomor.get(id); return k != null && k.contains("@") ? k : ""; }
    }

    // ---------- push ----------
    private volatile boolean sedangDaftar;

    /** Beri tahu server alamat push HP ini; diperbarui tiap minggu, atau tiap 10 menit selama belum terbukti sampai. */
    void daftarPush() {
        if (!masuk() || sedangDaftar) return;
        long umur = System.currentTimeMillis() - pref.getLong("pushTs", 0);
        if (token.equals(pref.getString("pushUntuk", "")) && umur > 0 && umur < (pref.getBoolean("pushBukti", false) ? 7 * 86400_000L : 600_000L)) return;
        sedangDaftar = true;
        if (!pref.contains("pushSejak")) pref.edit().putLong("pushSejak", System.currentTimeMillis()).apply();
        kerja.execute(() -> {
            try {
                Bangun.minta(akun, api("/api/push", null).getString("key"), pref.getInt("pushKe", 0), reg -> kerja.execute(() -> {
                    try {
                        boolean baru = !reg.equals(pref.getString("pushReg", ""));
                        SharedPreferences.Editor e = pref.edit().putString("pushReg", reg).putString("pushUntuk", token).putLong("pushTs", System.currentTimeMillis());
                        if (baru) e.putBoolean("pushBukti", false);
                        e.commit();
                        api("/api/push", o("reg", reg)); // server membalas dengan satu push uji
                    } catch (Exception e) { pref.edit().putLong("pushTs", 0).commit(); FileLog.e(e); }
                }));
            } catch (Exception e) { FileLog.e(e); }
            sedangDaftar = false;
        });
    }

    /** Ada push yang sampai di HP ini, jadi cek berkala boleh jarang. */
    static void pushTerbukti() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            Jembatan j = get(a);
            if (!j.pref.getString("pushReg", "").isEmpty()) j.pref.edit().putBoolean("pushBukti", true).apply();
        }
        Bangun.jadwal(true);
    }

    /** Sudah lama terdaftar tetapi belum ada satu push pun yang sampai. */
    static boolean pushMacet() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            SharedPreferences p = get(a).pref;
            long sejak = p.getLong("pushSejak", 0);
            if (sejak > 0 && !p.getBoolean("pushBukti", false) && System.currentTimeMillis() - sejak > 600_000L) return true;
        }
        return false;
    }

    static boolean pushSiap() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++)
            if (UserConfig.getInstance(a).isClientActivated() && !get(a).pref.getBoolean("pushBukti", false)) return false;
        return true;
    }

    /** Satu kali ambil dari server, di luar pantauan biasa. */
    void sekali(Runnable selesai) {
        kerja.execute(() -> {
            try { if (masuk()) sinkron(false); } catch (Exception e) { FileLog.e(e); }
            selesai.run();
        });
    }

    boolean masuk() { return !TextUtils.isEmpty(token); }

    /** Alamat server; build uji memakai server di PC lewat "adb reverse". */
    String alamat() { return pref.getString("alamat", org.appakabar.messenger.BuildConfig.APPAKABAR_SERVER); }

    // ---------- jaringan ----------
    /** Jam server dikurangi jam HP, supaya umur panggilan benar walau jam HP meleset. */
    private volatile long selisihJam;
    long jamServer() { return System.currentTimeMillis() + selisihJam; }

    JSONObject api(String jalur, JSONObject isi, int tunggu) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(alamat() + jalur).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(tunggu);
            c.setRequestProperty("User-Agent", "Appakabar Android");
            if (masuk()) c.setRequestProperty("Authorization", "Bearer " + token);
            if (isi != null) {
                byte[] b = isi.toString().getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(b.length);
                c.getOutputStream().write(b);
            }
            int kode = c.getResponseCode();
            if (c.getDate() > 0) selisihJam = c.getDate() - System.currentTimeMillis();
            InputStream in = kode >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            if (in != null) { byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); }
            JSONObject r;
            try { r = new JSONObject(o.toString("UTF-8")); } catch (Exception e) { throw new Gagal(kode >= 400 ? kode : 502, "SERVER"); }
            if (kode >= 400) throw new Gagal(kode, r.optBoolean("jatah") && !premium() ? "AICOMPOSE_FLOOD_PREMIUM" : r.optString("error", "SERVER"));
            return r;
        } finally { c.disconnect(); }
    }

    JSONObject api(String jalur, JSONObject isi) throws Exception { return api(jalur, isi, 30000); }

    static JSONObject o(Object... kv) throws Exception {
        JSONObject r = new JSONObject();
        for (int i = 0; i < kv.length; i += 2) r.put((String) kv[i], kv[i + 1]);
        return r;
    }

    // ---------- nomor ----------
    /** Nomor tetap untuk email atau grup: 40 bit pertama SHA-256, sama di semua perangkat. */
    long no(String k) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(k.getBytes(StandardCharsets.UTF_8));
            long v = 0;
            for (int i = 0; i < 5; i++) v = v << 8 | (h[i] & 0xff);
            v = v >>> 1 | 1L << 32; // jauh dari nomor kecil yang dipakai Appakabar untuk akun khusus
            synchronized (nomor) { nomor.put(v, k); }
            return v;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    String kunciDari(TLRPC.InputPeer p) {
        if (p == null || p instanceof TLRPC.TL_inputPeerSelf) return aku;
        long id = p.chat_id != 0 ? p.chat_id : p.channel_id != 0 ? p.channel_id : p.user_id;
        synchronized (nomor) { return nomor.get(id); }
    }

    String kunciDari(TLRPC.InputUser u) {
        if (u instanceof TLRPC.TL_inputUserSelf) return aku;
        synchronized (nomor) { return u == null ? null : nomor.get(u.user_id); }
    }

    TLRPC.Peer peer(String k) {
        if (k.startsWith("g:")) { TLRPC.Peer p = new TLRPC.TL_peerChat(); p.chat_id = no(k); return p; }
        TLRPC.Peer p = new TLRPC.TL_peerUser();
        p.user_id = no(k);
        return p;
    }

    // ---------- orang dan grup ----------
    private void isiMeta(JSONObject m) {
        JSONObject dulu = pribadi();
        boolean premiumDulu = premium();
        metaKu = m;
        if (premiumDulu != premium()) org.appakabar.messenger.AndroidUtilities.runOnUIThread(() -> org.appakabar.messenger.NotificationCenter.getInstance(akun).postNotificationName(org.appakabar.messenger.NotificationCenter.currentUserPremiumStatusChanged));
        synchronized (kunci) {
            orang.clear(); grup.clear(); kontak.clear();
            JSONArray a = m.optJSONArray("profiles");
            for (int i = 0; a != null && i < a.length(); i++) { JSONObject p = a.optJSONObject(i); orang.put(p.optString("email"), p); no(p.optString("email")); }
            a = m.optJSONArray("contacts");
            for (int i = 0; a != null && i < a.length(); i++) kontak.add(a.optString(i));
            a = m.optJSONArray("groups");
            for (int i = 0; a != null && i < a.length(); i++) { JSONObject g = a.optJSONObject(i); grup.put("g:" + g.optString("id"), g); no("g:" + g.optString("id")); }
        }
        if (dulu.length() > 0) Rapi.samakan(this, dulu, pribadi());
    }

    /** Ambil ulang profil dan hak akun di latar belakang. */
    void segarkan() { kerja.execute(() -> { try { ambilMeta(); } catch (Exception e) { FileLog.e(e); } }); }

    void ambilMeta() throws Exception {
        JSONObject m = api("/api/meta", null);
        pref.edit().putString("meta", m.toString()).apply();
        isiMeta(m);
    }

    TLRPC.User user(String email) {
        TLRPC.TL_user u = new TLRPC.TL_user();
        JSONObject p;
        synchronized (kunci) { p = orang.get(email); }
        u.id = no(email);
        u.access_hash = 1;
        u.first_name = p == null || p.optString("name").isEmpty() ? email : p.optString("name");
        u.flags = 1 | 2;
        u.self = email.equals(aku);
        u.contact = u.mutual_contact = !u.self && kontak.contains(email);
        u.verified = p != null && (p.optBoolean("resmi") || p.optBoolean("centang"));
        boolean resmi = p != null && p.optBoolean("resmi");
        String av = p == null ? "" : resmi ? RESMI : p.optString("avatar");
        u.photo = av.isEmpty() ? new TLRPC.TL_userProfilePhotoEmpty() : Berkas.profil(no("a:" + av));
        u.status = resmi ? new TLRPC.TL_userStatusEmpty() : kehadiran(u.self || p != null && p.optBoolean("online"), p == null ? 0 : p.optLong("last_seen"));
        u.flags |= 32 | 64;
        return u;
    }

    private static TLRPC.UserStatus kehadiran(boolean online, long terakhir) {
        TLRPC.UserStatus s;
        if (online) { s = new TLRPC.TL_userStatusOnline(); s.expires = kini() + 300; }
        else if (terakhir > 0) { s = new TLRPC.TL_userStatusOffline(); s.expires = (int) (terakhir / 1000); }
        else s = new TLRPC.TL_userStatusEmpty();
        return s;
    }

    static int kini() { return (int) (System.currentTimeMillis() / 1000); }

    /** Nama berkas foto profil di server; kosong bila tidak ada. */
    String berkasFoto(String email) { synchronized (kunci) { JSONObject p = orang.get(email); return p == null ? "" : p.optString("avatar"); } }

    TLRPC.Chat chat(String k) {
        TLRPC.TL_chat c = new TLRPC.TL_chat();
        JSONObject g;
        synchronized (kunci) { g = grup.get(k); }
        c.id = no(k);
        c.title = g == null ? "Grup" : g.optString("name");
        String av = g == null ? "" : g.optString("avatar");
        c.photo = av.isEmpty() ? new TLRPC.TL_chatPhotoEmpty() : Berkas.profilGrup(no("a:" + av));
        c.date = g == null ? 0 : (int) (g.optLong("created") / 1000);
        c.version = 1;
        JSONArray m = g == null ? null : g.optJSONArray("members");
        c.participants_count = m == null ? 0 : m.length();
        c.left = g == null;
        if (ada(g, "admins", aku)) { c.admin_rights = new TLRPC.TL_chatAdminRights(); c.admin_rights.change_info = c.admin_rights.invite_users = c.admin_rights.delete_messages = c.admin_rights.pin_messages = c.admin_rights.ban_users = true; c.flags |= 16384; }
        c.default_banned_rights = new TLRPC.TL_chatBannedRights();
        c.default_banned_rights.send_messages = g != null && "admin".equals(g.optString("kirim"));
        c.default_banned_rights.change_info = g != null && "admin".equals(g.optString("ubah"));
        c.default_banned_rights.invite_users = g != null && "admin".equals(g.optString("tambah"));
        c.flags |= 262144;
        return c;
    }

    private void balasStatus(JSONObject v, TLRPC.InputReplyTo r) throws Exception {
        if (!(r instanceof TLRPC.TL_inputReplyToStory)) return;
        String id = status.idServer(v.optString("to"), ((TLRPC.TL_inputReplyToStory) r).story_id);
        if (id != null) v.put("status", id);
    }

    /** Email anggota grup menurut nomor grupnya. */
    ArrayList<String> anggota(long id) {
        ArrayList<String> r = new ArrayList<>();
        String k;
        synchronized (nomor) { k = nomor.get(id); }
        synchronized (kunci) {
            JSONObject g = k == null ? null : grup.get(k);
            JSONArray a = g == null ? null : g.optJSONArray("members");
            for (int i = 0; a != null && i < a.length(); i++) if (!a.optString(i).equals(aku)) r.add(a.optString(i));
        }
        return r;
    }

    private static boolean ada(JSONObject g, String k, String isi) {
        JSONArray a = g == null ? null : g.optJSONArray(k);
        for (int i = 0; a != null && i < a.length(); i++) if (a.optString(i).equals(isi)) return true;
        return false;
    }

    void sertakan(Collection<String> kunci, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) {
        for (String k : new LinkedHashSet<>(kunci)) if (k.startsWith("g:")) chats.add(chat(k)); else if (!k.isEmpty()) users.add(user(k));
    }

    // ---------- pesan ----------
    String chatDari(JSONObject m) {
        String ke = m.optString("to");
        return ke.startsWith("g:") || m.optString("from").equals(aku) ? ke : m.optString("from");
    }

    void simpan(JSONObject m) {
        ContentValues v = new ContentValues();
        v.put("id", m.optInt("id"));
        v.put("chat", chatDari(m));
        v.put("j", m.toString());
        db.insertWithOnConflict("pesan", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    JSONObject pesan(int id) {
        try (Cursor c = db.rawQuery("SELECT j FROM pesan WHERE id=?", new String[]{"" + id})) {
            return c.moveToNext() ? new JSONObject(c.getString(0)) : null;
        } catch (Exception e) { return null; }
    }

    private ArrayList<JSONObject> isiChat(String chat) {
        ArrayList<JSONObject> r = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT j FROM pesan WHERE chat=? ORDER BY id DESC", new String[]{chat})) {
            HashSet<Integer> sembunyi = new HashSet<>();
            JSONObject diri = pribadi(), bersih = diri.optJSONObject("cleared");
            JSONArray h = diri.optJSONArray("hidden");
            for (int i = 0; h != null && i < h.length(); i++) sembunyi.add(h.optInt(i));
            int batas = bersih == null ? 0 : bersih.optInt(chat);
            while (c.moveToNext()) { JSONObject m = new JSONObject(c.getString(0)); if (m.optInt("id") > batas && !sembunyi.contains(m.optInt("id")) && !m.optString("kind").equals("del")) r.add(m); }
        } catch (Exception e) { FileLog.e(e); }
        return r;
    }

    private TLRPC.Message msg(JSONObject m) {
        boolean sys = m.optString("kind").equals("sys");
        JSONObject telepon = m.optString("kind").equals("text") ? m.optJSONObject("call") : null;
        TLRPC.Message r = sys || telepon != null ? new TLRPC.TL_messageService() : new TLRPC.TL_message();
        r.id = m.optInt("id");
        r.date = (int) (m.optLong("ts") / 1000);
        r.peer_id = peer(chatDari(m));
        r.from_id = peer(m.optString("from"));
        r.flags |= 256;
        r.out = m.optString("from").equals(aku);
        r.unread = r.out ? m.optInt("status") < 3 : !m.optBoolean("seen");
        r.dialog_id = r.peer_id.chat_id != 0 ? -r.peer_id.chat_id : r.peer_id.user_id;
        if (sys) {
            TLRPC.TL_messageActionCustomAction a = new TLRPC.TL_messageActionCustomAction();
            a.message = m.optString("text");
            r.action = a;
            r.message = "";
            return r;
        }
        if (telepon != null) {
            String hasil = telepon.optString("outcome");
            TLRPC.TL_messageActionPhoneCall a = new TLRPC.TL_messageActionPhoneCall();
            a.video = telepon.optBoolean("video");
            a.duration = telepon.optInt("dur");
            a.reason = hasil.equals("answered") ? new TLRPC.TL_phoneCallDiscardReasonHangup() : hasil.equals("busy") || hasil.equals("declined") ? new TLRPC.TL_phoneCallDiscardReasonBusy() : new TLRPC.TL_phoneCallDiscardReasonMissed();
            a.flags = 1 | 2;
            r.action = a;
            r.message = "";
            return r;
        }
        if (Berkas.adaMedia(m.optString("kind"))) {
            String[] ket = {""};
            boolean sekali = m.optBoolean("once");
            JSONObject isi = sekali ? isiSekali(m) : m;
            if (isi != null) r.media = berkas.media(isi, no("m:" + isi.optString("text").split("\\|")[0]), !Thread.holdsLock(kunci), ket);
            else r.media = Berkas.kedaluwarsa(m);
            r.message = Tebal.urai(ket[0], r.entities);
            if (sekali && r.media != null) {
                r.ttl = r.media.ttl_seconds = m.optInt("detik") > 0 ? m.optInt("detik") : SEKALI;
                r.media.flags |= 4;
                r.media_unread = isi != null && !r.out;
            }
        }
        if (m.optString("kind").equals("poll")) { r.media = reaksi.polling(m); r.message = ""; }
        if (m.optString("kind").equals("text") && !m.optString("kaya").isEmpty()) r.rich_message = kaya.baca(m.optString("kaya"));
        if (m.optJSONObject("react") != null) { r.reactions = reaksi.reaksi(m); r.flags |= 1048576; }
        if (r.media == null) { r.media = new TLRPC.TL_messageMediaEmpty(); r.message = r.rich_message != null ? "" : teks(m, r.entities); }
        if (!r.entities.isEmpty()) r.flags |= 128;
        r.flags |= 512;
        if (m.optInt("reply") > 0) {
            r.reply_to = new TLRPC.TL_messageReplyHeader();
            r.reply_to.reply_to_msg_id = m.optInt("reply");
            r.reply_to.flags |= 16;
            r.flags |= 8;
        }
        if (m.optBoolean("fwd")) {
            r.fwd_from = new TLRPC.TL_messageFwdHeader();
            r.fwd_from.date = r.date;
            // server hanya mencatat "diteruskan", bukan pengirim aslinya; jangan menebak nama
            r.fwd_from.from_name = org.appakabar.messenger.LocaleController.getString(org.appakabar.messenger.R.string.DariChatLain); r.fwd_from.flags |= 32;
            r.flags |= 4;
        }
        if (m.optBoolean("edited")) { r.edit_date = r.date; r.flags |= 32768; }
        JSONObject tautan = m.optJSONObject("link");
        if (tautan != null && tautan.optString("url").startsWith("https://")) { // tombol di bawah pesan resmi
            org.appakabar.tgnet.tl.TL_keyboard.TL_inlineButtonTypeUrl u = new org.appakabar.tgnet.tl.TL_keyboard.TL_inlineButtonTypeUrl();
            u.url = tautan.optString("url");
            org.appakabar.tgnet.tl.TL_keyboard.TL_keyboardInlineButton b = new org.appakabar.tgnet.tl.TL_keyboard.TL_keyboardInlineButton();
            b.text = tautan.optString("label", u.url);
            b.type = u;
            org.appakabar.tgnet.tl.TL_keyboard.TL_keyboardInlineButtonRow baris = new org.appakabar.tgnet.tl.TL_keyboard.TL_keyboardInlineButtonRow();
            baris.buttons.add(b);
            TLRPC.TL_replyInlineMarkup papan = new TLRPC.TL_replyInlineMarkup();
            papan.rows.add(baris);
            r.reply_markup = papan;
            r.flags |= 64;
        }
        return r;
    }

    /** Nilai waktu yang berarti "sekali lihat" atau "sekali dengar". */
    private static final int SEKALI = 0x7FFFFFFF;

    /** Pesan sekali lihat yang isinya masih ada; null bila sudah dibuka. Pengirim memakai salinan di HP ini karena server tidak memberikannya lagi. */
    private static JSONObject isiSekali(JSONObject m) {
        if (m.optBoolean("opened")) return null;
        if (!m.optString("text").isEmpty()) return m;
        String l = m.optString("lokal");
        if (l.isEmpty()) return null;
        try { return new JSONObject(m.toString()).put("text", l); } catch (Exception e) { return null; }
    }

    /** Pesan sekali lihat yang baru selesai dibuka di HP ini: isinya dihapus di sini dan di server. */
    private void dibuka(ArrayList<Integer> ids) throws Exception {
        for (int id : ids) {
            synchronized (kunci) {
                JSONObject m = pesan(id);
                if (m == null || !m.optBoolean("once") || m.optBoolean("opened") || m.optString("from").equals(aku)) continue;
                m.put("opened", true).put("text", "");
                simpan(m);
                HashSet<String> t = new HashSet<>(pref.getStringSet("tunda", new HashSet<>()));
                t.add("" + id);
                pref.edit().putStringSet("tunda", t).commit();
            }
        }
        laporDibuka();
    }

    /** Dicatat dulu di HP, supaya tetap terkirim walau saat dibuka sedang tidak ada jaringan. */
    private void laporDibuka() throws Exception {
        for (String id : new HashSet<>(pref.getStringSet("tunda", new HashSet<>()))) {
            try { api("/api/once", o("id", Integer.parseInt(id))); }
            catch (Gagal e) { if (e.kode != 404) throw e; }
            synchronized (kunci) {
                HashSet<String> t = new HashSet<>(pref.getStringSet("tunda", new HashSet<>()));
                t.remove(id);
                pref.edit().putStringSet("tunda", t).commit();
            }
        }
    }

    private JSONArray infoPesan(int id) throws Exception {
        JSONArray a = api("/api/msginfo?id=" + id, null).optJSONArray("items");
        return a == null ? new JSONArray() : a;
    }

    /** Teks biasa, atau keterangan untuk isi yang belum punya bentuknya sendiri. */
    private static String teks(JSONObject m, ArrayList<TLRPC.MessageEntity> e) {
        String t = m.optString("text"), k = m.optString("kind");
        if (k.equals("text")) return Tebal.urai(t, e);
        int i = t.indexOf('|');
        String ket = i < 0 ? "" : t.substring(i + 1);
        switch (k) {
            case "img": return ("Foto\n" + ket).trim();
            case "video": return ("Video\n" + ket).trim();
            case "audio": return "Pesan suara";
            case "file": return "Dokumen: " + ket.split("\\|")[0];
            case "music": return "Audio: " + ket.split("\\|")[0];
            case "sticker": return "Stiker";
            case "poll": try { return "Polling: " + new JSONObject(t).optString("q"); } catch (Exception x) { return "Polling"; }
            default: return k;
        }
    }

    private void pihak(JSONObject m, Set<String> s) { s.add(chatDari(m)); s.add(m.optString("from")); }

    private TLRPC.Dialog dialog(String k, ArrayList<JSONObject> isi) {
        TLRPC.TL_dialog d = new TLRPC.TL_dialog();
        d.peer = peer(k);
        d.notify_settings = Rapi.bisu(this, k);
        if (Rapi.ada(this, "archived", k)) { d.folder_id = 1; d.flags |= 16; }
        else d.pinned = Rapi.ada(this, "pins", k);
        d.pts = pts();
        int belum = 0;
        for (JSONObject m : isi) {
            boolean punyaku = m.optString("from").equals(aku);
            if (d.top_message == 0) { d.top_message = m.optInt("id"); d.last_message_date = (int) (m.optLong("ts") / 1000); }
            if (punyaku && d.read_outbox_max_id == 0 && m.optInt("status") >= 3) d.read_outbox_max_id = m.optInt("id");
            if (!punyaku && !m.optBoolean("seen")) { d.unread_count++; belum = m.optInt("id"); }
        }
        d.read_inbox_max_id = belum == 0 ? d.top_message : belum - 1;
        return d;
    }

    // ---------- nomor urut perubahan (pts) ----------
    private int pts() { return Math.max(1, pref.getInt("pts", 1)); }

    int maju(int idPesan) {
        synchronized (kunci) {
            int p = pts() + 1;
            pref.edit().putInt("pts", p).commit();
            if (idPesan != 0) { ContentValues v = new ContentValues(); v.put("pts", p); v.put("id", idPesan); db.insertWithOnConflict("jurnal", null, v, SQLiteDatabase.CONFLICT_REPLACE); }
            db.delete("jurnal", "pts<?", new String[]{"" + (p - 2000)});
            return p;
        }
    }

    private TLRPC.TL_updates_state keadaan() {
        TLRPC.TL_updates_state s = new TLRPC.TL_updates_state();
        s.pts = pts(); s.qts = 1; s.seq = 1; s.date = kini();
        return s;
    }

    void kabarkan(TLRPC.Update u, Collection<String> pihak) {
        TLRPC.TL_updates r = new TLRPC.TL_updates();
        r.updates.add(u);
        sertakan(pihak, r.users, r.chats);
        r.date = kini();
        Utilities.stageQueue.postRunnable(() -> AccountInstance.getInstance(akun).getMessagesController().processUpdates(r, false));
    }

    // ---------- sinkron ----------
    private void mulaiPantau() {
        synchronized (kunci) {
            if (pantau != null) return;
            pantau = new Thread(() -> {
                long jeda = 1000;
                while (masuk() && Thread.currentThread() == pantau) {
                    try { laporDibuka(); sinkron(terisi); jeda = 1000; }
                    catch (Gagal e) {
                        if (e.kode == 401) {
                            keluar();
                            org.appakabar.tgnet.ConnectionsManager.onLogout(akun);
                            if ("akun dihapus".equals(e.getMessage())) Hapus.jejak(akun);
                            return;
                        }
                        jeda = tidur(jeda);
                    } catch (Exception e) { jeda = tidur(jeda); }
                }
            }, "jembatan" + akun);
            pantau.setDaemon(true);
            pantau.start();
        }
    }

    private static long tidur(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignore) { } return Math.min(ms * 2, 30000); }

    /** Mengambil perubahan sejak terakhir; tunggu=true menahan sambungan sampai ada kabar baru. */
    private void sinkron(boolean tunggu) throws Exception {
        long rev = pref.getLong("rev", 0), ev = pref.getLong("ev", -1), meta = pref.getLong("metaNo", 0);
        kabarkanPerangkat();
        JSONObject r = api("/api/poll?since=" + rev + "&ev=" + ev + "&meta=" + meta + (tunggu ? "" : "&wait=0"), null, 90000);
        boolean ubah = r.optLong("meta") != meta;
        if (ubah || orang.isEmpty()) {
            ambilMeta();
            if (terisi) kabarkanGrup();
        }
        boolean awal = rev == 0;
        JSONArray a = r.optJSONArray("messages");
        for (int i = 0; !awal && a != null && i < a.length(); i++) berkas.siapkan(a.getJSONObject(i));
        synchronized (kunci) {
            if (awal) db.beginTransaction();
            try {
                for (int i = 0; a != null && i < a.length(); i++) terima(a.getJSONObject(i), awal);
                if (awal) db.setTransactionSuccessful();
            } finally { if (awal) db.endTransaction(); }
            pref.edit().putLong("rev", r.optLong("rev")).putLong("ev", r.optLong("ev")).putLong("metaNo", r.optLong("meta")).commit();
            terisi = true;
            kunci.notifyAll();
        }
        if (ubah || status.perlu) try { status.segarkan(); } catch (Exception e) { FileLog.e(e); }
        a = r.optJSONArray("events");
        ArrayList<JSONObject> sinyal = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject e = a.getJSONObject(i);
            if (e.optString("type").equals("signal")) sinyal.add(e); else peristiwa(e);
        }
        if (!sinyal.isEmpty()) Telepon.terima(akun, sinyal);
        a = r.optJSONArray("presence");
        for (int i = 0; a != null && i < a.length(); i++) hadir(a.getJSONObject(i));
    }

    private volatile boolean perangkatTerkirim;

    /** Nama HP untuk daftar Perangkat; dikirim sekali tiap aplikasi dibuka. */
    private void kabarkanPerangkat() {
        if (perangkatTerkirim) return;
        perangkatTerkirim = true;
        kerja.execute(() -> {
            try {
                String m = android.os.Build.MODEL, p = android.os.Build.MANUFACTURER;
                if (!m.toLowerCase().startsWith(p.toLowerCase())) m = p.substring(0, 1).toUpperCase() + p.substring(1) + " " + m;
                api("/api/hit", o("jenis", "android", "versi", org.appakabar.messenger.BuildVars.BUILD_VERSION_STRING, "model", m, "hal", new JSONObject(), "stat", false));
            } catch (Exception e) { perangkatTerkirim = false; }
        });
    }

    /** Nama, foto, dan anggota grup bisa diubah orang lain; layar yang terbuka ikut diperbarui. */
    private void kabarkanGrup() {
        ArrayList<String> g;
        synchronized (kunci) { g = new ArrayList<>(grup.keySet()); }
        for (String k : g) {
            HashSet<String> pihak = new HashSet<>();
            pihak.add(k);
            TL_update.TL_updateChatParticipants u = new TL_update.TL_updateChatParticipants();
            u.participants = peserta(k, pihak);
            if (u.participants != null) kabarkan(u, pihak);
        }
    }

    private void terima(JSONObject m, boolean awal) {
        int id = m.optInt("id");
        JSONObject lama = awal ? null : pesan(id);
        if (lama != null && m.optBoolean("once")) try {
            if (!m.optBoolean("opened") && !lama.optString("lokal").isEmpty()) m.put("lokal", lama.optString("lokal"));
            if (lama.optBoolean("opened") && !m.optBoolean("opened")) m.put("opened", true).put("text", ""); // laporan dibuka masih di jalan
        } catch (Exception e) { FileLog.e(e); }
        simpan(m);
        if (awal) return;
        String chat = chatDari(m);
        boolean hapus = m.optString("kind").equals("del"), punyaku = m.optString("from").equals(aku);
        HashSet<String> pihak = new HashSet<>();
        pihak(m, pihak);
        if (lama == null) {
            if (hapus || punyaku && kirimanku.contains(m.optString("cid"))) return; // jawaban kiriman sendiri yang mengabarkannya
            TL_update.TL_updateNewMessage u = new TL_update.TL_updateNewMessage();
            u.message = msg(m); u.pts = maju(id); u.pts_count = 1;
            kabarkan(u, pihak);
            if (!punyaku) Rapi.pesanMasuk(this, chat);
            return;
        }
        if (hapus) {
            if (lama.optString("kind").equals("del")) return;
            TL_update.TL_updateDeleteMessages u = new TL_update.TL_updateDeleteMessages();
            u.messages.add(id); u.pts = maju(0); u.pts_count = 1;
            kabarkan(u, pihak);
            return;
        }
        if (!String.valueOf(lama.opt("react")).equals(String.valueOf(m.opt("react")))) kabarkan(reaksi.kabarReaksi(m), pihak);
        if (!String.valueOf(lama.opt("votes")).equals(String.valueOf(m.opt("votes"))) && m.optString("kind").equals("poll")) kabarkan(reaksi.kabarPolling(m), pihak);
        if (!lama.optString("text").equals(m.optString("text")) || lama.optBoolean("opened") != m.optBoolean("opened")) {
            TL_update.TL_updateEditMessage u = new TL_update.TL_updateEditMessage();
            u.message = msg(m); u.pts = maju(id); u.pts_count = 1;
            kabarkan(u, pihak);
        }
        if (punyaku && lama.optInt("status") < 3 && m.optInt("status") >= 3) {
            TL_update.TL_updateReadHistoryOutbox u = new TL_update.TL_updateReadHistoryOutbox();
            u.peer = peer(chat); u.max_id = id; u.pts = maju(0); u.pts_count = 1;
            kabarkan(u, pihak);
        }
        if (!punyaku && !lama.optBoolean("seen") && m.optBoolean("seen")) {
            TL_update.TL_updateReadHistoryInbox u = new TL_update.TL_updateReadHistoryInbox();
            u.peer = peer(chat); u.max_id = id; u.still_unread_count = dialog(chat, isiChat(chat)).unread_count; u.pts = maju(0); u.pts_count = 1;
            kabarkan(u, pihak);
        }
    }

    private void peristiwa(JSONObject e) {
        if (e.optString("type").equals("sesi")) { // ada perangkat yang masuk atau keluar: layar Perangkat diperbarui
            AndroidUtilities.runOnUIThread(() -> NotificationCenter.getInstance(akun).postNotificationName(NotificationCenter.newSessionReceived));
            return;
        }
        if (!e.optString("type").equals("typing")) return;
        String chat = e.optString("chat"), dari = e.optString("from");
        TLRPC.SendMessageAction aksi = e.optBoolean("rec") ? new TLRPC.TL_sendMessageRecordAudioAction() : new TLRPC.TL_sendMessageTypingAction();
        HashSet<String> s = new HashSet<>();
        s.add(dari);
        if (chat.startsWith("g:")) {
            TL_update.TL_updateChatUserTyping u = new TL_update.TL_updateChatUserTyping();
            u.chat_id = no(chat); u.from_id = peer(dari); u.action = aksi;
            kabarkan(u, s);
        } else {
            TL_update.TL_updateUserTyping u = new TL_update.TL_updateUserTyping();
            u.user_id = no(dari); u.action = aksi;
            kabarkan(u, s);
        }
    }

    private void hadir(JSONObject p) throws Exception {
        String email = p.optString("email");
        synchronized (kunci) {
            JSONObject o = orang.get(email);
            if (o == null || o.optBoolean("online") == p.optBoolean("online") && o.optLong("last_seen") == p.optLong("last_seen")) return;
            o.put("online", p.optBoolean("online"));
            o.put("last_seen", p.optLong("last_seen"));
        }
        TL_update.TL_updateUserStatus u = new TL_update.TL_updateUserStatus();
        u.user_id = no(email);
        u.status = kehadiran(p.optBoolean("online"), p.optLong("last_seen"));
        kabarkan(u, new HashSet<>());
    }

    void tungguTerisi() throws Exception {
        long batas = System.currentTimeMillis() + 60000;
        synchronized (kunci) {
            while (!terisi && pref.getLong("rev", 0) == 0) {
                long sisa = batas - System.currentTimeMillis();
                if (sisa <= 0) throw new Gagal(500, "TIMEOUT");
                kunci.wait(sisa);
            }
        }
    }

    private void keluar() {
        synchronized (kunci) {
            pantau = null;
            token = aku = "";
            terisi = false;
            status.kosongkan();
            String server = pref.getString("alamat", null);
            pref.edit().clear().commit();
            if (server != null) pref.edit().putString("alamat", server).commit();
            db.delete("pesan", null, null);
            db.delete("media", null, null);
            db.delete("jurnal", null, null);
            orang.clear(); grup.clear(); kontak.clear(); kirimanku.clear();
        }
    }

    // ---------- permintaan ----------
    public void minta(TLObject q, Jawab jawab) {
        kerja.execute(() -> {
            TLObject hasil = null;
            TLRPC.TL_error galat = null;
            try {
                hasil = jawab(q);
                if (hasil == null) galat = galat(400, "BELUM_ADA");
            } catch (Gagal e) { galat = galat(e.kode, e.getMessage()); }
            catch (IOException e) { galat = galat(500, "NETWORK"); }
            catch (Throwable e) { FileLog.e(e); galat = galat(500, "INTERNAL"); }
            if (galat != null && galat.text.equals("BELUM_ADA")) FileLog.d("jembatan: belum ada " + q.getClass().getSimpleName());
            jawab.run(hasil, galat);
        });
    }

    private static TLRPC.TL_error galat(int kode, String teks) {
        TLRPC.TL_error e = new TLRPC.TL_error();
        e.code = kode; e.text = teks;
        return e;
    }

    private TLObject jawab(TLObject q) throws Exception {
        if (q instanceof TLRPC.TL_help_getConfig) return config();
        // Tidak ada paket stiker di Appakabar. Jawab kosong, sebab galat membuat aplikasi mengulang tiap detik.
        if (q instanceof TLRPC.TL_messages_getAllStickers || q instanceof TLRPC.TL_messages_getEmojiStickers || q instanceof TLRPC.TL_messages_getMaskStickers) return new TLRPC.TL_messages_allStickers();
        if (q instanceof TLRPC.TL_messages_getFeaturedStickers || q instanceof TLRPC.TL_messages_getFeaturedEmojiStickers) return new TLRPC.TL_messages_featuredStickers();
        if (q instanceof TLRPC.TL_messages_getStickerSet && ((TLRPC.TL_messages_getStickerSet) q).stickerset instanceof TLRPC.TL_inputStickerSetAnimatedEmoji) {
            TLRPC.TL_messages_stickerSet r = new TLRPC.TL_messages_stickerSet();
            r.set = new TLRPC.TL_stickerSet();
            r.set.id = 1; r.set.hash = 1; r.set.emojis = true;
            r.set.title = r.set.short_name = "AnimatedEmojies";
            return r;
        }
        if (q instanceof TLRPC.TL_messages_getArchivedStickers) return new TLRPC.TL_messages_archivedStickers();
        if (q instanceof TLRPC.TL_help_getAppConfig) return new TLRPC.TL_help_appConfigNotModified(); // tanpa jawaban, aplikasi memintanya terus
        if (q instanceof TLRPC.TL_messages_getRecentStickers) return new TLRPC.TL_messages_recentStickers();
        if (q instanceof TLRPC.TL_messages_getFavedStickers) return new TLRPC.TL_messages_favedStickers();
        if (q instanceof TLRPC.TL_messages_getSavedGifs) return new TLRPC.TL_messages_savedGifs();
        if (q instanceof TL_account.sendVerifyEmailCode) {
            TL_account.sentEmailCode s = new TL_account.sentEmailCode();
            s.email_pattern = kode(((TL_account.sendVerifyEmailCode) q).email);
            s.length = 6;
            return s;
        }
        if (q instanceof TL_account.verifyEmail) {
            TLRPC.EmailVerification e = ((TL_account.verifyEmail) q).verification;
            return masuk(e instanceof TLRPC.TL_emailVerificationCode ? ((TLRPC.TL_emailVerificationCode) e).code : "");
        }
        if (!masuk()) return null;
        if (q instanceof TLRPC.TL_auth_logOut) {
            try { api("/api/logout", new JSONObject()); } catch (IOException ignore) { }
            keluar();
            return new TLRPC.TL_auth_loggedOut();
        }
        if (q instanceof TLRPC.TL_updates_getState) { tungguTerisi(); return keadaan(); }
        if (q instanceof TLRPC.TL_updates_getDifference) return selisih((TLRPC.TL_updates_getDifference) q);
        if (q instanceof TLRPC.TL_messages_getDialogs) return dialogs((TLRPC.TL_messages_getDialogs) q);
        if (q instanceof TLRPC.TL_messages_getPinnedDialogs) return tersemat(((TLRPC.TL_messages_getPinnedDialogs) q).folder_id);
        if (q instanceof TLRPC.TL_messages_getPeerDialogs) return dialogTertentu((TLRPC.TL_messages_getPeerDialogs) q);
        if (q instanceof TLRPC.TL_messages_search) return cari((TLRPC.TL_messages_search) q);
        if (q instanceof TLRPC.TL_messages_deletePhoneCallHistory) {
            synchronized (keadaanKunci) { simpanPribadi("callsClr", System.currentTimeMillis()); }
            TLRPC.TL_messages_affectedFoundMessages r = new TLRPC.TL_messages_affectedFoundMessages();
            r.pts = maju(0);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_searchGlobal) return cariSemua((TLRPC.TL_messages_searchGlobal) q);
        if (q instanceof TLRPC.TL_messages_getSearchCounters) {
            TLRPC.TL_messages_getSearchCounters p = (TLRPC.TL_messages_getSearchCounters) q;
            org.appakabar.tgnet.Vector<TLRPC.TL_messages_searchCounter> v = new org.appakabar.tgnet.Vector<>(TLRPC.TL_messages_searchCounter::TLdeserialize);
            ArrayList<JSONObject> isi = isiChat(kunciDari(p.peer));
            for (TLRPC.MessagesFilter f : p.filters) {
                TLRPC.TL_messages_searchCounter c = new TLRPC.TL_messages_searchCounter();
                c.filter = f;
                for (JSONObject m : isi) if (cocok(m, f, "")) c.count++;
                v.objects.add(c);
            }
            return v;
        }
        if (q instanceof TLRPC.TL_photos_getUserPhotos) return new TLRPC.TL_photos_photos();
        if (q instanceof TLRPC.TL_messages_getHistory) return riwayat((TLRPC.TL_messages_getHistory) q);
        if (q instanceof TLRPC.TL_messages_getMessages) {
            ArrayList<JSONObject> l = new ArrayList<>();
            for (int id : ((TLRPC.TL_messages_getMessages) q).id) { JSONObject m = pesan(id); if (m != null && !m.optString("kind").equals("del")) l.add(m); }
            return bungkus(new TLRPC.TL_messages_messages(), l);
        }
        if (q instanceof TLRPC.TL_messages_sendMessage) return kirim((TLRPC.TL_messages_sendMessage) q);
        if (q instanceof TLRPC.TL_upload_getFile) return unduh((TLRPC.TL_upload_getFile) q);
        if (q instanceof TLRPC.TL_upload_saveFilePart) { TLRPC.TL_upload_saveFilePart b = (TLRPC.TL_upload_saveFilePart) q; berkas.bagian(b.file_id, b.file_part, b.bytes); return new TLRPC.TL_boolTrue(); }
        if (q instanceof TLRPC.TL_upload_saveBigFilePart) { TLRPC.TL_upload_saveBigFilePart b = (TLRPC.TL_upload_saveBigFilePart) q; berkas.bagian(b.file_id, b.file_part, b.bytes); return new TLRPC.TL_boolTrue(); }
        if (q instanceof TLRPC.TL_messages_uploadMedia) return unggah((TLRPC.TL_messages_uploadMedia) q);
        if (q instanceof TLRPC.TL_messages_sendMedia) {
            TLRPC.TL_messages_sendMedia k = (TLRPC.TL_messages_sendMedia) q;
            TLRPC.TL_updates r = new TLRPC.TL_updates();
            r.date = kini();
            kirimMedia(r, k.peer, k.reply_to, k.media, k.message, k.entities, k.random_id);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_sendMultiMedia) {
            TLRPC.TL_messages_sendMultiMedia k = (TLRPC.TL_messages_sendMultiMedia) q;
            TLRPC.TL_updates r = new TLRPC.TL_updates();
            r.date = kini();
            for (TLRPC.TL_inputSingleMedia x : k.multi_media) kirimMedia(r, k.peer, k.reply_to, x.media, x.message, x.entities, x.random_id);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_getMessageEditData) return new TLRPC.TL_messages_messageEditData(); // tanpa ini Edit ditolak; batas 15 menit dijaga server
        if (q instanceof TLRPC.TL_messages_editMessage) return sunting((TLRPC.TL_messages_editMessage) q);
        if (q instanceof TLRPC.TL_messages_deleteMessages) return hapus((TLRPC.TL_messages_deleteMessages) q);
        if (q instanceof TLRPC.TL_messages_readMessageContents) {
            dibuka(((TLRPC.TL_messages_readMessageContents) q).id);
            TLRPC.TL_messages_affectedMessages a = new TLRPC.TL_messages_affectedMessages();
            a.pts = pts();
            return a;
        }
        if (q instanceof TLRPC.TL_channels_readMessageContents) { dibuka(((TLRPC.TL_channels_readMessageContents) q).id); return new TLRPC.TL_boolTrue(); }
        if (q instanceof TLRPC.TL_messages_getOutboxReadDate) {
            JSONArray a = infoPesan(((TLRPC.TL_messages_getOutboxReadDate) q).msg_id);
            long rd = a.length() == 0 ? 0 : a.getJSONObject(0).optLong("rd");
            if (rd <= 0) throw new Gagal(403, "USER_PRIVACY_RESTRICTED"); // tampil sebagai "waktu dibaca tidak diketahui"
            TLRPC.TL_outboxReadDate r = new TLRPC.TL_outboxReadDate();
            r.date = (int) (rd / 1000);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_getMessageReadParticipants) {
            org.appakabar.tgnet.Vector<TLRPC.TL_readParticipantDate> v = new org.appakabar.tgnet.Vector<>(TLRPC.TL_readParticipantDate::TLdeserialize);
            JSONArray a = infoPesan(((TLRPC.TL_messages_getMessageReadParticipants) q).msg_id);
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.getJSONObject(i);
                if (x.optLong("rd") == 0) continue;
                TLRPC.TL_readParticipantDate d = new TLRPC.TL_readParticipantDate();
                d.user_id = no(x.optString("email"));
                d.date = (int) (Math.max(0, x.optLong("rd")) / 1000);
                v.objects.add(d);
            }
            return v;
        }
        if (q instanceof TLRPC.TL_messages_readHistory) return baca((TLRPC.TL_messages_readHistory) q);
        if (q instanceof TLRPC.TL_messages_setTyping) {
            TLRPC.TL_messages_setTyping t = (TLRPC.TL_messages_setTyping) q;
            String k = kunciDari(t.peer);
            if (k != null && !(t.action instanceof TLRPC.TL_sendMessageCancelAction)) api("/api/typing", o("chat", k, "rec", t.action instanceof TLRPC.TL_sendMessageRecordAudioAction));
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_contacts_getContacts) return kontak();
        if (q instanceof TL_account.updateProfile) {
            TL_account.updateProfile p = (TL_account.updateProfile) q;
            JSONObject v = new JSONObject();
            if ((p.flags & 3) != 0) v.put("name", ((p.first_name == null ? "" : p.first_name) + " " + (p.last_name == null ? "" : p.last_name)).trim());
            if ((p.flags & 4) != 0) v.put("about", p.about == null ? "" : p.about);
            api("/api/me", v); ambilMeta();
            return user(aku);
        }
        if (q instanceof TLRPC.TL_photos_uploadProfilePhoto) {
            TLRPC.TL_photos_uploadProfilePhoto p = (TLRPC.TL_photos_uploadProfilePhoto) q;
            if (p.file == null || p.bot != null || p.fallback) throw new Gagal(400, "PHOTO_INVALID");
            return fotoProfil(berkas.unggah(p.file, "profil.jpg", "image/jpeg"));
        }
        if (q instanceof TLRPC.TL_photos_updateProfilePhoto && ((TLRPC.TL_photos_updateProfilePhoto) q).id instanceof TLRPC.TL_inputPhotoEmpty) return fotoProfil("");
        if (q instanceof TLRPC.TL_photos_deletePhotos) {
            fotoProfil("");
            org.appakabar.tgnet.Vector<org.appakabar.tgnet.Vector.Long> h = new org.appakabar.tgnet.Vector<>(org.appakabar.tgnet.Vector.Long::TLDeserialize);
            return h;
        }
        if (q instanceof TLRPC.TL_contacts_block || q instanceof TLRPC.TL_contacts_unblock) {
            boolean blokir = q instanceof TLRPC.TL_contacts_block;
            String k = kunciDari(blokir ? ((TLRPC.TL_contacts_block) q).id : ((TLRPC.TL_contacts_unblock) q).id);
            if (k == null || k.startsWith("g:")) throw new Gagal(400, "PEER_ID_INVALID");
            api("/api/privacy", o(blokir ? "block" : "unblock", k)); ambilMeta();
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_contacts_getBlocked) {
            TLRPC.TL_contacts_getBlocked b = (TLRPC.TL_contacts_getBlocked) q;
            TLRPC.TL_contacts_blocked r = new TLRPC.TL_contacts_blocked();
            JSONArray a = diblokir();
            r.count = a.length();
            for (int i = b.offset; i < a.length() && i < b.offset + b.limit; i++) {
                TLRPC.TL_peerBlocked x = new TLRPC.TL_peerBlocked();
                x.peer_id = peer(a.getString(i)); r.blocked.add(x); r.users.add(user(a.getString(i)));
            }
            return r;
        }
        if (q instanceof TLRPC.TL_contacts_search) return cari((TLRPC.TL_contacts_search) q);
        if (q instanceof TLRPC.TL_messages_setShareTheme) {
            simpanPribadi("temaQr", Utilities.bytesToHex(bita(((TLRPC.TL_messages_setShareTheme) q).theme)));
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_users_getFullUser) return lengkap(((TLRPC.TL_users_getFullUser) q).id);
        if (q instanceof TLRPC.TL_messages_getFullChat) return lengkap(((TLRPC.TL_messages_getFullChat) q).chat_id);
        if (q instanceof TL_account.updateStatus) return new TLRPC.TL_boolTrue();
        if (q instanceof TLRPC.TL_messages_deleteHistory) return bersihkan((TLRPC.TL_messages_deleteHistory) q);
        if (q instanceof TLRPC.TL_messages_importChatInvite) {
            JSONObject g = api("/api/undangan", o("kode", ((TLRPC.TL_messages_importChatInvite) q).hash));
            ambilMeta();
            TLRPC.TL_updates u = new TLRPC.TL_updates();
            u.date = kini(); u.chats.add(chat("g:" + g.getString("id")));
            TLRPC.TL_chatInviteJoinResultOk ok = new TLRPC.TL_chatInviteJoinResultOk();
            ok.updates = u;
            return ok;
        }
        TLObject s = status.jawab(q);
        if (s == null) s = reaksi.jawab(q);
        return s != null ? s : aksi.jawab(q);
    }

    private TLRPC.TL_config config() {
        TLRPC.TL_config c = new TLRPC.TL_config();
        c.date = kini(); c.expires = c.date + 86400; c.this_dc = 1; c.dc_txt_domain_name = "";
        c.chat_size_max = 1024; c.megagroup_size_max = 1024; c.forwarded_count_max = 100;
        c.online_update_period_ms = 210000; c.offline_blur_timeout_ms = 5000; c.offline_idle_timeout_ms = 30000; c.online_cloud_timeout_ms = 300000;
        c.notify_cloud_delay_ms = 30000; c.notify_default_delay_ms = 1500; c.push_chat_period_ms = 60000; c.push_chat_limit = 2;
        c.edit_time_limit = 900; c.revoke_time_limit = c.revoke_pm_time_limit = 172800; c.revoke_pm_inbox = false;
        c.rating_e_decay = 2419200; c.stickers_recent_limit = 200;
        c.call_receive_timeout_ms = 20000; c.call_ring_timeout_ms = 90000; c.call_connect_timeout_ms = 30000; c.call_packet_timeout_ms = 10000;
        c.me_url_prefix = "https://appakabar.xianzing.my.id/"; c.caption_length_max = 4096; c.message_length_max = 4096; c.webfile_dc_id = 1;
        return c;
    }

    // ---------- masuk ----------
    private String kode(String email) throws Exception {
        email = email == null ? "" : email.trim().toLowerCase();
        if (!email.contains("@")) throw new Gagal(400, "EMAIL_INVALID");
        api("/api/otp", o("email", email));
        pref.edit().putString("calon", email).commit();
        return email;
    }

    private TLObject masuk(String kode) throws Exception {
        JSONObject r;
        try { r = api("/api/login", o("email", pref.getString("calon", ""), "code", kode == null ? "" : kode)); }
        catch (Gagal e) {
            if (e.kode != 400) throw e;
            throw new Gagal(400, e.getMessage().contains("kedaluwarsa") || e.getMessage().contains("terlalu") ? "EMAIL_VERIFY_EXPIRED" : "EMAIL_CODE_INVALID");
        }
        keluar();
        token = r.getString("token");
        aku = r.getJSONObject("user").getString("email");
        pref.edit().putString("token", token).putString("aku", aku).commit();
        ambilMeta();
        mulaiPantau();
        org.appakabar.messenger.AndroidUtilities.runOnUIThread(Bangun::daftar, 5000); // setelah akunnya aktif
        TLRPC.TL_auth_authorization a = new TLRPC.TL_auth_authorization();
        a.user = user(aku);
        return a;
    }

    // ---------- daftar chat dan riwayat ----------
    private TLObject dialogs(TLRPC.TL_messages_getDialogs q) throws Exception {
        TLRPC.TL_messages_dialogs r = new TLRPC.TL_messages_dialogs();
        tungguTerisi();
        LinkedHashSet<String> pihak = new LinkedHashSet<>();
        ArrayList<String> chats = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT chat, MAX(id) FROM pesan GROUP BY chat ORDER BY 2 DESC", null)) { while (c.moveToNext()) chats.add(c.getString(0)); }
        synchronized (kunci) { for (String g : grup.keySet()) if (!chats.contains(g)) chats.add(g); }
        for (String k : chats) {
            ArrayList<JSONObject> isi = isiChat(k);
            if (isi.isEmpty() || Rapi.ada(this, "archived", k) != (q.folder_id == 1)) continue;
            r.dialogs.add(dialog(k, isi));
            r.messages.add(msg(isi.get(0)));
            pihak.add(k);
            pihak(isi.get(0), pihak);
        }
        pihak.add(aku);
        sertakan(pihak, r.users, r.chats);
        return r;
    }

    /** Chat yang disematkan ke atas, didahului baris "Chat diarsipkan" bila ada arsip. */
    private TLObject tersemat(int folder) throws Exception {
        tungguTerisi();
        TLRPC.TL_messages_peerDialogs r = new TLRPC.TL_messages_peerDialogs();
        r.state = keadaan();
        if (folder != 0) return r;
        LinkedHashSet<String> pihak = new LinkedHashSet<>();
        JSONObject atas = null;
        for (String k : Rapi.daftar(this, "archived")) {
            ArrayList<JSONObject> isi = isiChat(k);
            if (!isi.isEmpty() && (atas == null || isi.get(0).optInt("id") > atas.optInt("id"))) atas = isi.get(0);
        }
        if (atas != null) {
            TLRPC.TL_dialogFolder f = new TLRPC.TL_dialogFolder();
            f.pinned = true; f.folder = new TLRPC.TL_folder(); f.folder.id = 1; f.folder.title = "Arsip";
            f.peer = peer(chatDari(atas)); f.top_message = atas.optInt("id");
            r.dialogs.add(f); r.messages.add(msg(atas));
            pihak.add(chatDari(atas)); pihak(atas, pihak);
        }
        for (String k : Rapi.daftar(this, "pins")) {
            ArrayList<JSONObject> isi = isiChat(k);
            if (isi.isEmpty() || Rapi.ada(this, "archived", k)) continue;
            r.dialogs.add(dialog(k, isi)); r.messages.add(msg(isi.get(0)));
            pihak.add(k); pihak(isi.get(0), pihak);
        }
        sertakan(pihak, r.users, r.chats);
        return r;
    }

    private TLObject dialogTertentu(TLRPC.TL_messages_getPeerDialogs q) throws Exception {
        tungguTerisi();
        TLRPC.TL_messages_peerDialogs r = new TLRPC.TL_messages_peerDialogs();
        LinkedHashSet<String> pihak = new LinkedHashSet<>();
        for (TLRPC.InputDialogPeer p : q.peers) {
            if (!(p instanceof TLRPC.TL_inputDialogPeer)) continue;
            String k = kunciDari(((TLRPC.TL_inputDialogPeer) p).peer);
            if (k == null) continue;
            ArrayList<JSONObject> isi = isiChat(k);
            r.dialogs.add(dialog(k, isi));
            pihak.add(k);
            if (!isi.isEmpty()) { r.messages.add(msg(isi.get(0))); pihak(isi.get(0), pihak); }
        }
        sertakan(pihak, r.users, r.chats);
        r.state = keadaan();
        return r;
    }

    private TLRPC.messages_Messages bungkus(TLRPC.messages_Messages r, Collection<JSONObject> isi) {
        LinkedHashSet<String> pihak = new LinkedHashSet<>();
        for (JSONObject m : isi) { r.messages.add(msg(m)); pihak(m, pihak); }
        sertakan(pihak, r.users, r.chats);
        r.count = r.messages.size();
        return r;
    }

    private TLObject riwayat(TLRPC.TL_messages_getHistory q) throws Exception {
        tungguTerisi();
        String k = kunciDari(q.peer);
        if (k == null) throw new Gagal(400, "PEER_ID_INVALID");
        ArrayList<JSONObject> semua = isiChat(k), pilih = new ArrayList<>();
        int mulai = 0;
        if (q.offset_id != 0) while (mulai < semua.size() && semua.get(mulai).optInt("id") >= q.offset_id) mulai++;
        else if (q.offset_date != 0) while (mulai < semua.size() && semua.get(mulai).optLong("ts") / 1000 >= q.offset_date) mulai++;
        int dari = mulai + q.add_offset, sampai = Math.min(semua.size(), dari + Math.max(1, Math.min(q.limit, 100)));
        for (int i = Math.max(0, dari); i < sampai; i++) {
            int id = semua.get(i).optInt("id");
            if ((q.max_id == 0 || id < q.max_id) && (q.min_id == 0 || id > q.min_id)) pilih.add(semua.get(i));
        }
        TLRPC.messages_Messages r = bungkus(new TLRPC.TL_messages_messagesSlice(), pilih);
        r.count = semua.size();
        return r;
    }

    /** Jenis pesan untuk tab media bersama dan pencarian. */
    private boolean cocok(JSONObject m, TLRPC.MessagesFilter f, String cari) {
        String k = m.optString("kind"), t = m.optString("text");
        if (k.equals("sys") || k.equals("del")) return false;
        if (m.optBoolean("once") && f != null && !(f instanceof TLRPC.TL_inputMessagesFilterEmpty)) return false; // sekali lihat tidak masuk galeri chat
        boolean ya = true;
        if (f instanceof TLRPC.TL_inputMessagesFilterPhotoVideo) ya = k.equals("img") || k.equals("video") && !m.optBoolean("bulat");
        else if (f instanceof TLRPC.TL_inputMessagesFilterPhotos) ya = k.equals("img");
        else if (f instanceof TLRPC.TL_inputMessagesFilterVideo) ya = k.equals("video") && !m.optBoolean("bulat");
        else if (f instanceof TLRPC.TL_inputMessagesFilterDocument) ya = k.equals("file");
        else if (f instanceof TLRPC.TL_inputMessagesFilterMusic) ya = k.equals("music");
        else if (f instanceof TLRPC.TL_inputMessagesFilterRoundVoice) ya = k.equals("audio") || m.optBoolean("bulat");
        else if (f instanceof TLRPC.TL_inputMessagesFilterVoice) ya = k.equals("audio");
        else if (f instanceof TLRPC.TL_inputMessagesFilterRoundVideo) ya = m.optBoolean("bulat");
        else if (f instanceof TLRPC.TL_inputMessagesFilterUrl) ya = k.equals("text") && TAUTAN.matcher(t).find();
        else if (f instanceof TLRPC.TL_inputMessagesFilterPoll) ya = k.equals("poll");
        else if (f instanceof TLRPC.TL_inputMessagesFilterPinned) ya = sematan(chatDari(m)) == m.optInt("id");
        else if (f != null && !(f instanceof TLRPC.TL_inputMessagesFilterEmpty)) ya = false;
        if (!ya || cari.isEmpty()) return ya;
        if (Berkas.adaMedia(k)) { int i = t.indexOf('|'); t = i < 0 ? "" : t.substring(i + 1); } // nama berkas atau keterangan
        return t.toLowerCase().contains(cari);
    }

    private static final java.util.regex.Pattern TAUTAN = java.util.regex.Pattern.compile("(?i)\\b(https?://|www\\.)\\S+");

    /** Riwayat panggilan dari server, dalam bentuk pesan yang dikenal layar Panggilan. */
    private TLObject panggilan(int sesudah) throws Exception {
        TLRPC.TL_messages_messages r = new TLRPC.TL_messages_messages();
        JSONArray a = sesudah != 0 ? null : api("/api/calls", null).optJSONArray("calls");
        long bersih = pribadi().optLong("callsClr");
        LinkedHashSet<String> pihak = new LinkedHashSet<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject c = a.getJSONObject(i);
            if (c.optLong("ts") <= bersih) continue;
            boolean keluar = c.optString("from").equals(aku);
            String lawan = c.optString(keluar ? "to" : "from"), hasil = c.optString("outcome");
            TLRPC.TL_messageActionPhoneCall t = new TLRPC.TL_messageActionPhoneCall();
            t.video = c.optBoolean("video");
            t.duration = c.optInt("dur");
            t.reason = hasil.equals("answered") ? new TLRPC.TL_phoneCallDiscardReasonHangup() : hasil.equals("busy") ? new TLRPC.TL_phoneCallDiscardReasonBusy() : new TLRPC.TL_phoneCallDiscardReasonMissed();
            t.flags = 1 | 2;
            TLRPC.TL_messageService m = new TLRPC.TL_messageService();
            m.id = -1 - i;
            m.out = keluar;
            m.from_id = peer(keluar ? aku : lawan);
            m.peer_id = peer(lawan);
            m.dialog_id = no(lawan);
            m.date = (int) (c.optLong("ts") / 1000);
            m.action = t;
            m.flags = 256;
            r.messages.add(m);
            pihak.add(lawan);
        }
        pihak.add(aku);
        sertakan(pihak, r.users, r.chats);
        r.count = r.messages.size();
        return r;
    }

    private TLObject cari(TLRPC.TL_messages_search q) throws Exception {
        tungguTerisi();
        if (q.filter instanceof TLRPC.TL_inputMessagesFilterPhoneCalls && (q.peer == null || q.peer instanceof TLRPC.TL_inputPeerEmpty)) return panggilan(q.offset_id);
        String k = kunciDari(q.peer), dari = q.from_id == null ? null : kunciDari(q.from_id), c = q.q == null ? "" : q.q.trim().toLowerCase();
        if (k == null) throw new Gagal(400, "PEER_ID_INVALID");
        ArrayList<JSONObject> semua = new ArrayList<>();
        for (JSONObject m : isiChat(k)) if (cocok(m, q.filter, c) && (dari == null || dari.equals(m.optString("from")))
            && (q.min_date == 0 || m.optLong("ts") / 1000 >= q.min_date) && (q.max_date == 0 || m.optLong("ts") / 1000 <= q.max_date)) semua.add(m);
        int mulai = 0;
        if (q.offset_id != 0) while (mulai < semua.size() && semua.get(mulai).optInt("id") >= q.offset_id) mulai++;
        mulai = Math.max(0, mulai + q.add_offset);
        ArrayList<JSONObject> pilih = new ArrayList<>(semua.subList(Math.min(mulai, semua.size()), Math.min(semua.size(), mulai + Math.max(0, Math.min(q.limit, 100)))));
        TLRPC.messages_Messages r = bungkus(new TLRPC.TL_messages_messagesSlice(), pilih);
        r.count = semua.size();
        return r;
    }

    private TLObject cariSemua(TLRPC.TL_messages_searchGlobal q) throws Exception {
        tungguTerisi();
        HashSet<String> chat = new HashSet<>();
        try (Cursor c = db.rawQuery("SELECT DISTINCT chat FROM pesan", null)) { while (c.moveToNext()) chat.add(c.getString(0)); }
        ArrayList<JSONObject> semua = new ArrayList<>();
        String c = q.q == null ? "" : q.q.trim().toLowerCase();
        for (String k : chat) for (JSONObject m : isiChat(k)) if (cocok(m, q.filter, c) && (q.offset_id == 0 || m.optInt("id") < q.offset_id)) semua.add(m);
        java.util.Collections.sort(semua, (a, b) -> b.optInt("id") - a.optInt("id"));
        TLRPC.messages_Messages r = bungkus(new TLRPC.TL_messages_messagesSlice(), new ArrayList<>(semua.subList(0, Math.min(semua.size(), Math.max(1, Math.min(q.limit, 100))))));
        r.count = semua.size();
        return r;
    }

    private TLObject selisih(TLRPC.TL_updates_getDifference q) throws Exception {
        tungguTerisi();
        TLRPC.TL_updates_difference r = new TLRPC.TL_updates_difference();
        LinkedHashSet<String> pihak = new LinkedHashSet<>();
        LinkedHashSet<Integer> ids = new LinkedHashSet<>();
        synchronized (kunci) {
            try (Cursor c = db.rawQuery("SELECT id FROM jurnal WHERE pts>? ORDER BY pts", new String[]{"" + q.pts})) { while (c.moveToNext()) ids.add(c.getInt(0)); }
            r.state = keadaan();
        }
        for (int id : ids) { JSONObject m = pesan(id); if (m != null && !m.optString("kind").equals("del")) { r.new_messages.add(msg(m)); pihak(m, pihak); } }
        sertakan(pihak, r.users, r.chats);
        return r;
    }

    // ---------- tindakan ----------
    private TLObject kirim(TLRPC.TL_messages_sendMessage q) throws Exception {
        String k = kunciDari(q.peer), cid = "t" + Long.toHexString(q.random_id);
        if (k == null) throw new Gagal(400, "PEER_ID_INVALID");
        JSONObject v = o("to", k, "kind", "text", "text", Tebal.tulis(q.message, q.entities), "cid", cid);
        if (q.rich_message != null) kaya.isi(v, q.rich_message);
        if (q.reply_to instanceof TLRPC.TL_inputReplyToMessage) v.put("reply", ((TLRPC.TL_inputReplyToMessage) q.reply_to).reply_to_msg_id);
        balasStatus(v, q.reply_to);
        synchronized (kunci) { kirimanku.add(cid); }
        JSONObject m = api("/api/send", v);
        int p;
        synchronized (kunci) { if (pesan(m.optInt("id")) == null) simpan(m); p = maju(m.optInt("id")); }
        TLRPC.TL_updateShortSentMessage r = new TLRPC.TL_updateShortSentMessage();
        r.out = true; r.id = m.optInt("id"); r.date = (int) (m.optLong("ts") / 1000); r.pts = p; r.pts_count = 1;
        r.media = new TLRPC.TL_messageMediaEmpty();
        r.entities = q.entities;
        return r;
    }

    /** Foto akun resmi: logo Appakabar yang ikut di dalam aplikasi. */
    static final String RESMI = "~resmi";
    private static byte[] logo() throws Exception {
        try (java.io.InputStream i = org.appakabar.messenger.ApplicationLoader.applicationContext.getAssets().open("resmi.jpg")) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    private TLObject unduh(TLRPC.TL_upload_getFile q) throws Exception {
        String nama = Berkas.nama(q.location.file_reference);
        if (q.location instanceof TLRPC.TL_inputPeerPhotoFileLocation) {
            String k;
            synchronized (nomor) { k = nomor.get(((TLRPC.TL_inputPeerPhotoFileLocation) q.location).photo_id); }
            nama = k != null && k.startsWith("a:") ? k.substring(2) : null;
        }
        if (nama == null) throw new Gagal(400, "LOCATION_INVALID");
        if (nama.equals(RESMI)) return Reaksi.potong(logo(), q.offset, q.limit);
        if (nama.startsWith(Reaksi.GAMBAR)) return Reaksi.potong(Reaksi.isi(nama.substring(Reaksi.GAMBAR.length())), q.offset, q.limit);
        if (nama.startsWith(Status.TEKS)) return status.unduh(nama, q.offset, q.limit);
        return berkas.ambil(nama, q.offset, q.limit);
    }

    private TLObject unggah(TLRPC.TL_messages_uploadMedia q) throws Exception {
        String[] isi = berkas.kiriman(q.media);
        if (isi == null) return null;
        JSONObject m = o("kind", isi[0].equals("bulat") ? "video" : isi[0], "text", isi[1], "bulat", isi[0].equals("bulat"), "ts", System.currentTimeMillis());
        TLRPC.MessageMedia r = berkas.media(m, no("m:" + isi[1].split("\\|")[0]), true, new String[1]);
        kaya.ingat(r.document);
        if (r instanceof TLRPC.TL_messageMediaDocument) synchronized (siapKirim) { siapKirim.put(r.document.id, isi); }
        return r;
    }

    /** Dokumen dalam album diunggah lebih dulu lalu dikirim dengan nomornya. */
    private final HashMap<Long, String[]> siapKirim = new HashMap<>();

    private void kirimMedia(TLRPC.TL_updates r, TLRPC.InputPeer ke, TLRPC.InputReplyTo balas, TLRPC.InputMedia media, String ket, ArrayList<TLRPC.MessageEntity> gaya, long acak) throws Exception {
        String k = kunciDari(ke), cid = "t" + Long.toHexString(acak);
        if (k == null) throw new Gagal(400, "PEER_ID_INVALID");
        String[] isi = null;
        if (media instanceof TLRPC.TL_inputMediaDocument) synchronized (siapKirim) { isi = siapKirim.get(((TLRPC.TL_inputMediaDocument) media).id.id); }
        if (isi == null) isi = berkas.kiriman(media);
        if (isi == null) throw new Gagal(400, "MEDIA_INVALID");
        boolean bulat = isi[0].equals("bulat");
        String jenis = bulat ? "video" : isi[0], teks = isi[1];
        if ((jenis.equals("img") || jenis.equals("video")) && !TextUtils.isEmpty(ket)) teks += "|" + Tebal.tulis(ket, gaya);
        JSONObject v = o("to", k, "kind", jenis, "text", teks, "cid", cid, "bulat", bulat);
        boolean sekali = media.ttl_seconds > 0 && (jenis.equals("img") || jenis.equals("video") || jenis.equals("audio")) && !k.equals(aku);
        if (sekali) { v.put("once", true); if (media.ttl_seconds != SEKALI) v.put("detik", media.ttl_seconds); }
        if (balas instanceof TLRPC.TL_inputReplyToMessage) v.put("reply", ((TLRPC.TL_inputReplyToMessage) balas).reply_to_msg_id);
        balasStatus(v, balas);
        synchronized (kunci) { kirimanku.add(cid); }
        JSONObject m = api("/api/send", v);
        if (sekali) m.put("lokal", teks);
        berkas.siapkan(sekali ? new JSONObject(m.toString()).put("text", teks) : m);
        TL_update.TL_updateMessageID n = new TL_update.TL_updateMessageID();
        n.id = m.optInt("id"); n.random_id = acak;
        TL_update.TL_updateNewMessage u = new TL_update.TL_updateNewMessage();
        synchronized (kunci) { if (sekali || pesan(n.id) == null) simpan(m); u.pts = maju(n.id); }
        u.pts_count = 1; u.message = msg(m);
        r.updates.add(n);
        r.updates.add(u);
        HashSet<String> pihak = new HashSet<>();
        pihak(m, pihak);
        sertakan(pihak, r.users, r.chats);
    }

    private TLObject sunting(TLRPC.TL_messages_editMessage q) throws Exception {
        JSONObject v = o("id", q.id, "text", Tebal.tulis(q.message, q.entities));
        if (q.rich_message != null) kaya.isi(v, q.rich_message);
        JSONObject m = api("/api/edit", v);
        TL_update.TL_updateEditMessage u = new TL_update.TL_updateEditMessage();
        synchronized (kunci) { simpan(m); u.message = msg(m); u.pts = maju(q.id); u.pts_count = 1; }
        TLRPC.TL_updates r = new TLRPC.TL_updates();
        r.updates.add(u);
        HashSet<String> pihak = new HashSet<>();
        pihak(m, pihak);
        sertakan(pihak, r.users, r.chats);
        r.date = kini();
        return r;
    }

    private TLObject hapus(TLRPC.TL_messages_deleteMessages q) throws Exception {
        if (!q.revoke) { // hapus untuk saya: dicatat di akun, jadi ikut hilang di perangkat lain
            synchronized (keadaanKunci) {
                JSONArray h = pribadi().optJSONArray("hidden");
                if (h == null) h = new JSONArray();
                for (int id : q.id) h.put(id);
                simpanPribadi("hidden", h);
            }
            TLRPC.TL_messages_affectedMessages a = new TLRPC.TL_messages_affectedMessages();
            a.pts = maju(0); a.pts_count = 1;
            return a;
        }
        TLRPC.TL_messages_affectedMessages r = new TLRPC.TL_messages_affectedMessages();
        for (int id : q.id) { JSONObject m = api("/api/delete", o("id", id)); synchronized (kunci) { simpan(m); r.pts = maju(0); r.pts_count++; } }
        return r;
    }

    private TLObject baca(TLRPC.TL_messages_readHistory q) throws Exception {
        String k = kunciDari(q.peer);
        if (k == null) throw new Gagal(400, "PEER_ID_INVALID");
        api("/api/read", o("chat", k));
        TLRPC.TL_messages_affectedMessages r = new TLRPC.TL_messages_affectedMessages();
        synchronized (kunci) {
            for (JSONObject m : isiChat(k)) if (!m.optBoolean("seen")) { m.put("seen", true); simpan(m); }
            r.pts = maju(0);
        }
        r.pts_count = 1;
        return r;
    }

    // ---------- kontak dan profil ----------
    private TLObject kontak() {
        TLRPC.TL_contacts_contacts r = new TLRPC.TL_contacts_contacts();
        synchronized (kunci) {
            for (String e : kontak) { TLRPC.TL_contact c = new TLRPC.TL_contact(); c.user_id = no(e); c.mutual = true; r.contacts.add(c); r.users.add(user(e)); }
        }
        return r;
    }

    // ---------- data pribadi (hapus untuk saya, bersihkan chat) ----------
    private final Object keadaanKunci = new Object();
    private volatile JSONObject metaKu = new JSONObject();

    String token() { return token; }
    /** Akun ini boleh membuka halaman admin; server tetap memeriksa ulang setiap permintaan. */
    public boolean admin() { JSONArray a = metaKu.optJSONArray("admin"); return a != null && a.length() > 0; }
    /** Premium aktif: format kaya terbuka dan jatah Editor AI lebih banyak. Admin selalu Premium. */
    public boolean premium() { return metaKu.optBoolean("premium"); }
    /** Tulisan KyMind saat aplikasi dibuka, diatur dari halaman admin. */
    boolean tanda() { JSONObject a = metaKu.optJSONObject("app"); return a == null || a.optBoolean("tanda", true); }

    JSONObject pribadi() { JSONObject o = metaKu.optJSONObject("state"); return o == null ? new JSONObject() : o; }

    void simpanPribadi(String k, Object isi) throws Exception {
        api("/api/state", o(k, isi));
        ambilMeta();
    }

    private TLObject bersihkan(TLRPC.TL_messages_deleteHistory q) throws Exception {
        String k = kunciDari(q.peer);
        ArrayList<JSONObject> isi = isiChat(k);
        if (!isi.isEmpty()) synchronized (keadaanKunci) {
            JSONObject c = pribadi().optJSONObject("cleared");
            if (c == null) c = new JSONObject();
            simpanPribadi("cleared", c.put(k, isi.get(0).optInt("id")));
        }
        TLRPC.TL_messages_affectedHistory r = new TLRPC.TL_messages_affectedHistory();
        r.pts = maju(0); r.pts_count = 1;
        return r;
    }

    JSONObject privasiku() {
        JSONObject me = metaKu.optJSONObject("me"), p = me == null ? null : me.optJSONObject("privacy");
        return p == null ? new JSONObject() : p;
    }

    private int sematan(String k) {
        JSONObject a = metaKu.optJSONObject("atur"), c = a == null ? null : a.optJSONObject(k), p = c == null ? null : c.optJSONObject("pin");
        return p == null || p.optLong("sampai") < System.currentTimeMillis() ? 0 : p.optInt("id");
    }

    JSONObject dataGrup(String k) { synchronized (kunci) { return grup.get(k); } }
    String kunciNomor(long id) { synchronized (nomor) { return nomor.get(id); } }
    void kenal(JSONObject p) { synchronized (kunci) { orang.put(p.optString("email"), p); } }
    void catatKiriman(String cid) { synchronized (kunci) { kirimanku.add(cid); } }

    TL_update.TL_updateNewMessage pesanBaru(JSONObject m) {
        TL_update.TL_updateNewMessage u = new TL_update.TL_updateNewMessage();
        synchronized (kunci) { if (pesan(m.optInt("id")) == null) simpan(m); u.pts = maju(m.optInt("id")); }
        u.pts_count = 1; u.message = msg(m);
        return u;
    }

    TLRPC.ChatParticipants peserta(String k, Collection<String> pihak) {
        JSONObject g = dataGrup(k);
        if (g == null) return null;
        TLRPC.TL_chatParticipants p = new TLRPC.TL_chatParticipants();
        p.chat_id = no(k);
        p.version = 1;
        JSONArray a = g.optJSONArray("members");
        for (int i = 0; a != null && i < a.length(); i++) {
            String e = a.optString(i);
            TLRPC.ChatParticipant c = ada(g, "admins", e) ? new TLRPC.TL_chatParticipantAdmin() : new TLRPC.TL_chatParticipant();
            c.user_id = no(e);
            c.date = (int) (g.optLong("created") / 1000);
            p.participants.add(c);
            pihak.add(e);
        }
        return p;
    }

    /** Daftar email yang diblokir, dari data akun terakhir. */
    private JSONArray diblokir() throws Exception {
        JSONArray a = privasiku().optJSONArray("blocked");
        return a == null ? new JSONArray() : a;
    }

    private TLObject fotoProfil(String nama) throws Exception {
        api("/api/me", o("avatar", nama)); ambilMeta();
        TLRPC.TL_photos_photo r = new TLRPC.TL_photos_photo();
        r.photo = nama.isEmpty() ? new TLRPC.TL_photoEmpty() : Berkas.fotoProfil(no("a:" + nama), kini());
        r.users.add(user(aku));
        return r;
    }

    /** Mencari orang dengan email lengkap; nama kontak sudah dicari aplikasi sendiri. */
    private TLObject cari(TLRPC.TL_contacts_search q) throws Exception {
        TLRPC.TL_contacts_found r = new TLRPC.TL_contacts_found();
        String s = q.q == null ? "" : q.q.trim().toLowerCase();
        if (s.indexOf('@') < 1 || s.indexOf('.') < 0) return r;
        JSONArray a = api("/api/lookup", o("emails", new JSONArray().put(s))).optJSONArray("found");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject p = a.getJSONObject(i);
            synchronized (kunci) { orang.put(p.optString("email"), p); }
            r.results.add(peer(p.optString("email")));
            r.users.add(user(p.optString("email")));
        }
        return r;
    }

    private static byte[] bita(TLObject o) {
        SerializedData d = new SerializedData(o.getObjectSize());
        o.serializeToStream(d);
        byte[] b = d.toByteArray();
        d.cleanup();
        return b;
    }

    /** Warna dan emoji kartu QR yang dipilih pengguna, ikut akunnya. */
    private TLRPC.ShareTheme temaQr() {
        String h = pribadi().optString("temaQr");
        if (h.isEmpty()) return null;
        try {
            SerializedData d = new SerializedData(Utilities.hexToBytes(h));
            return TLRPC.ShareTheme.TLdeserialize(d, d.readInt32(true), true);
        } catch (Exception e) { FileLog.e(e); return null; }
    }

    private TLObject lengkap(TLRPC.InputUser u) throws Exception {
        String k = kunciDari(u);
        if (k == null) throw new Gagal(400, "USER_ID_INVALID");
        TLRPC.TL_users_userFull r = new TLRPC.TL_users_userFull();
        TLRPC.TL_userFull f = new TLRPC.TL_userFull();
        JSONObject p;
        synchronized (kunci) { p = orang.get(k); }
        f.id = no(k);
        f.user = user(k);
        f.about = p == null ? "" : p.optString("about");
        f.flags |= 2;
        if (k.equals(aku)) f.share_theme = temaQr();
        if (!k.equals(aku)) { JSONArray b = diblokir(); for (int i = 0; i < b.length(); i++) if (k.equals(b.optString(i))) f.blocked = true; }
        f.can_pin_message = true; f.flags |= 128; // tanpa ini menu Sematkan tidak muncul
        if (sematan(k) != 0) { f.pinned_msg_id = sematan(k); f.flags |= 64; }
        f.settings = new TLRPC.TL_peerSettings();
        f.notify_settings = Rapi.bisu(this, k);
        f.phone_calls_available = f.video_calls_available = !k.equals(aku) && !f.blocked && p != null && !p.optBoolean("resmi");
        r.full_user = f;
        r.users.add(f.user);
        return r;
    }

    private TLObject lengkap(long id) throws Exception {
        String k;
        synchronized (nomor) { k = nomor.get(id); }
        JSONObject g;
        synchronized (kunci) { g = k == null ? null : grup.get(k); }
        if (g == null) throw new Gagal(400, "CHAT_ID_INVALID");
        TLRPC.TL_messages_chatFull r = new TLRPC.TL_messages_chatFull();
        TLRPC.TL_chatFull f = new TLRPC.TL_chatFull();
        f.id = id;
        f.about = g.optString("about");
        f.notify_settings = Rapi.bisu(this, k);
        ArrayList<String> pihak = new ArrayList<>();
        f.participants = peserta(k, pihak);
        f.available_reactions = new TLRPC.TL_chatReactionsAll(); f.flags |= 262144;
        if (!g.optString("kode").isEmpty()) { f.exported_invite = aksi.tautan(g.optString("kode"), k); f.flags |= 8192; }
        if (sematan(k) != 0) { f.pinned_msg_id = sematan(k); f.flags |= 64; }
        r.full_chat = f;
        pihak.add(k);
        sertakan(pihak, r.users, r.chats);
        return r;
    }
}
