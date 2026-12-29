/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.tgnet.NativeByteBuffer;
import org.appakabar.tgnet.TLObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.Vector;
import org.appakabar.tgnet.tl.TL_stories;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Status Appakabar sebagai "story" Appakabar. */
final class Status {
    private static final long SEHARI = 86400_000L, AWAL = 1_790_000_000_000L;
    /** Status teks digambar di HP; namanya diawali ini supaya tidak dicari di server. */
    static final String TEKS = "st:";

    private final Jembatan j;
    private final Object kunci = new Object();
    /** Menurut id server, urut waktu. */
    private Map<String, JSONObject> semua = new LinkedHashMap<>();
    private volatile boolean dimuat;
    volatile boolean perlu = true;

    Status(Jembatan j) { this.j = j; }

    void kosongkan() { synchronized (kunci) { semua = new LinkedHashMap<>(); dimuat = false; perlu = true; } }

    /** Nomor status: waktu kirim per 0,1 detik, jadi sama di semua perangkat dan selalu naik. */
    private static int nomor(JSONObject s) { return (int) ((s.optLong("ts") - AWAL) / 100); }

    private List<JSONObject> milik(String email) {
        ArrayList<JSONObject> r = new ArrayList<>();
        long batas = System.currentTimeMillis() - SEHARI;
        synchronized (kunci) { for (JSONObject s : semua.values()) if (s.optString("owner").equals(email) && s.optLong("ts") > batas) r.add(s); }
        return r;
    }

    private JSONObject cari(String email, int id) {
        for (JSONObject s : milik(email)) if (nomor(s) == id) return s;
        return null;
    }

    /** Id server untuk status yang dibalas, atau null. */
    String idServer(String email, int id) { JSONObject s = email == null ? null : cari(email, id); return s == null ? null : s.optString("id"); }

    // ---------- ambil ----------
    /** Mengambil daftar status; selain muatan pertama, bedanya dikabarkan ke layar. */
    void segarkan() throws Exception {
        perlu = true;
        JSONArray a = j.api("/api/status", null).optJSONArray("status");
        LinkedHashMap<String, JSONObject> baru = new LinkedHashMap<>();
        for (int i = 0; a != null && i < a.length(); i++) { JSONObject s = a.getJSONObject(i); baru.put(s.optString("id"), s); }
        Map<String, JSONObject> lama;
        boolean pertama;
        synchronized (kunci) { lama = semua; semua = baru; pertama = !dimuat; dimuat = true; }
        perlu = false;
        if (pertama) return;
        for (Map.Entry<String, JSONObject> e : lama.entrySet()) {
            if (baru.containsKey(e.getKey())) continue;
            TL_stories.TL_storyItemDeleted h = new TL_stories.TL_storyItemDeleted();
            h.id = nomor(e.getValue());
            kabar(e.getValue().optString("owner"), h);
        }
        for (JSONObject s : baru.values()) {
            JSONObject l = lama.get(s.optString("id"));
            String o = s.optString("owner");
            if (l == null || !l.toString().equals(s.toString())) kabar(o, item(s));
            if (l != null && !o.equals(j.aku) && !l.optBoolean("viewed") && s.optBoolean("viewed")) {
                TL_stories.TL_updateReadStories u = new TL_stories.TL_updateReadStories();
                u.peer = j.peer(o); u.max_id = terbaca(milik(o));
                j.kabarkan(u, Collections.singleton(o));
            }
        }
    }

    private void kabar(String pemilik, TL_stories.StoryItem isi) {
        TL_stories.TL_updateStory u = new TL_stories.TL_updateStory();
        u.peer = j.peer(pemilik);
        u.story = isi;
        HashSet<String> s = new HashSet<>();
        s.add(pemilik);
        j.kabarkan(u, s);
    }

    private static int terbaca(List<JSONObject> isi) {
        int r = 0;
        for (JSONObject s : isi) { if (!s.optBoolean("viewed")) break; r = nomor(s); }
        return r;
    }

    // ---------- bentuk ----------
    private TL_stories.StoryItem item(JSONObject s) {
        TL_stories.TL_storyItem r = new TL_stories.TL_storyItem();
        boolean punyaku = s.optString("owner").equals(j.aku);
        r.id = nomor(s);
        r.date = (int) (s.optLong("ts") / 1000);
        r.expire_date = r.date + 86400;
        r.out = punyaku;
        r.dialogId = j.no(s.optString("owner"));
        String jenis = s.optString("kind"), media = s.optString("media");
        try {
            if (jenis.equals("text")) {
                File f = gambar(s);
                TLRPC.TL_messageMediaPhoto m = new TLRPC.TL_messageMediaPhoto();
                m.photo = Berkas.foto(TEKS + s.optString("id"), j.no("m:" + TEKS + s.optString("id")), r.date, 720, 1280, (int) f.length());
                m.flags |= 1;
                r.media = m;
            } else {
                r.media = j.berkas.media(Jembatan.o("kind", jenis, "text", media, "ts", s.optLong("ts")), j.no("m:" + media), true, new String[1]);
                String ket = Tebal.urai(s.optString("text"), r.entities);
                if (!ket.isEmpty()) { r.caption = ket; r.flags |= 1; }
                if (!r.entities.isEmpty()) r.flags |= 2;
            }
        } catch (Exception e) { FileLog.e(e); }
        if (r.media == null) r.media = new TLRPC.TL_messageMediaEmpty();
        JSONObject untuk = s.optJSONObject("untuk");
        String mode = untuk == null ? "contacts" : untuk.optString("mode");
        r.selected_contacts = mode.equals("only");
        r.contacts = !r.selected_contacts;
        if (s.optString("owner").equals("resmi@appakabar")) { r.selected_contacts = r.contacts = false; r.isPublic = true; } // untuk semua pengguna
        if (punyaku) {
            r.flags |= 4 | 8;
            ArrayList<Long> daftar = new ArrayList<>();
            JSONArray l = untuk == null ? null : untuk.optJSONArray("list");
            for (int i = 0; l != null && i < l.length(); i++) daftar.add(j.no(l.optString(i)));
            if (mode.equals("only")) {
                TLRPC.TL_privacyValueAllowUsers p = new TLRPC.TL_privacyValueAllowUsers();
                p.users.addAll(daftar);
                r.privacy.add(p);
            } else {
                r.privacy.add(new TLRPC.TL_privacyValueAllowContacts());
                if (!daftar.isEmpty()) { TLRPC.TL_privacyValueDisallowUsers p = new TLRPC.TL_privacyValueDisallowUsers(); p.users.addAll(daftar); r.privacy.add(p); }
            }
            r.views = lihat(s);
        } else if (s.optBoolean("liked")) { r.sent_reaction = hati(); r.flags |= TLObject.FLAG_15; }
        return r;
    }

    private static TLRPC.Reaction hati() {
        TLRPC.TL_reactionEmoji h = new TLRPC.TL_reactionEmoji();
        h.emoticon = "\u2764";
        return h;
    }

    private TL_stories.StoryViews lihat(JSONObject s) {
        TL_stories.TL_storyViews v = new TL_stories.TL_storyViews();
        JSONArray a = s.optJSONArray("views");
        int n = a == null ? 0 : a.length();
        for (int i = n - 1; i >= 0; i--) {
            JSONObject x = a.optJSONObject(i);
            if (x.optBoolean("like")) v.reactions_count++;
            if (v.recent_viewers.size() < 3) v.recent_viewers.add(j.no(x.optString("email")));
        }
        v.views_count = n;
        v.has_viewers = true;
        v.flags |= 16 | (n > 0 ? 1 : 0);
        return v;
    }

    private TL_stories.PeerStories orang(String email) {
        List<JSONObject> isi = milik(email);
        TL_stories.TL_peerStories p = new TL_stories.TL_peerStories();
        p.peer = j.peer(email);
        p.max_read_id = terbaca(isi);
        p.flags |= 1;
        for (JSONObject s : isi) p.stories.add(item(s));
        return p;
    }

    // ---------- status teks ----------
    private File berkas(String id) {
        File d = new File(ApplicationLoader.applicationContext.getCacheDir(), "status");
        d.mkdirs();
        return new File(d, id.replaceAll("[^0-9a-f]", "") + ".jpg");
    }

    private static int warna(String s) {
        try {
            if (s.length() == 4) s = "#" + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2) + s.charAt(3) + s.charAt(3);
            return android.graphics.Color.parseColor(s) | 0xff000000;
        } catch (Exception e) { return 0xff4b6b12; }
    }

    private synchronized File gambar(JSONObject s) throws IOException {
        File f = berkas(s.optString("id"));
        if (f.length() > 0) return f;
        Bitmap b = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(warna(s.optString("bg")));
        TextPaint p = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        p.setColor(0xffffffff);
        p.setTypeface(AndroidUtilities.bold());
        String t = Tebal.urai(s.optString("text"), new ArrayList<>());
        StaticLayout l;
        int besar = 72;
        do {
            p.setTextSize(besar);
            l = new StaticLayout(t, p, 600, Layout.Alignment.ALIGN_CENTER, 1.15f, 0, false);
            besar -= 4;
        } while (l.getHeight() > 860 && besar > 20);
        c.translate(60, (1280 - l.getHeight()) / 2f);
        l.draw(c);
        File x = new File(f.getPath() + ".x");
        try (OutputStream o = new FileOutputStream(x)) { b.compress(Bitmap.CompressFormat.JPEG, 92, o); }
        b.recycle();
        if (!x.renameTo(f)) throw new IOException("STATUS_IMAGE");
        return f;
    }

    /** Isi gambar status teks untuk pengunduh Appakabar. */
    TLRPC.TL_upload_file unduh(String nama, long dari, int banyak) throws Exception {
        String id = nama.substring(TEKS.length());
        JSONObject s;
        synchronized (kunci) { s = semua.get(id); }
        File f = s != null ? gambar(s) : berkas(id);
        byte[] b;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            b = new byte[(int) Math.max(0, Math.min(banyak, r.length() - dari))];
            r.seek(dari);
            r.readFully(b);
        }
        TLRPC.TL_upload_file r = new TLRPC.TL_upload_file();
        r.type = new TLRPC.TL_storage_filePartial();
        r.bytes = new NativeByteBuffer(b.length);
        r.bytes.writeBytes(b);
        r.bytes.rewind();
        return r;
    }

    // ---------- permintaan ----------
    /** null = bukan urusan status. */
    TLObject jawab(TLObject q) throws Exception {
        if (q instanceof TL_stories.TL_stories_getAllStories) return semua((TL_stories.TL_stories_getAllStories) q);
        if (q instanceof TL_stories.TL_stories_canSendStory) {
            if (!j.aku.equals(j.kunciDari(((TL_stories.TL_stories_canSendStory) q).peer))) throw new Jembatan.Gagal(400, "PEER_ID_INVALID");
            TL_stories.canSendStoryCount r = new TL_stories.canSendStoryCount();
            r.count_remains = 100;
            return r;
        }
        if (q instanceof TL_stories.TL_stories_sendStory) return kirim((TL_stories.TL_stories_sendStory) q);
        if (q instanceof TL_stories.TL_stories_deleteStories) {
            TL_stories.TL_stories_deleteStories h = (TL_stories.TL_stories_deleteStories) q;
            Vector<Vector.Int> r = new Vector<>(Vector.Int::TLDeserialize);
            for (int id : h.id) {
                JSONObject s = cari(j.aku, id);
                if (s == null) continue;
                j.api("/api/status/delete", Jembatan.o("id", s.optString("id")));
                synchronized (kunci) { semua.remove(s.optString("id")); }
                r.objects.add(new Vector.Int(id));
            }
            return r;
        }
        if (q instanceof TL_stories.TL_stories_getPeerStories) {
            String k = j.kunciDari(((TL_stories.TL_stories_getPeerStories) q).peer);
            muat();
            TL_stories.TL_stories_peerStories r = new TL_stories.TL_stories_peerStories();
            r.stories = orang(k == null ? "" : k);
            if (k != null) j.sertakan(Collections.singleton(k), r.users, r.chats);
            return r;
        }
        if (q instanceof TL_stories.TL_stories_getStoriesByID) {
            TL_stories.TL_stories_getStoriesByID g = (TL_stories.TL_stories_getStoriesByID) q;
            String k = j.kunciDari(g.peer);
            muat();
            TL_stories.TL_stories_stories r = new TL_stories.TL_stories_stories();
            for (int id : g.id) { JSONObject s = k == null ? null : cari(k, id); if (s != null) r.stories.add(item(s)); }
            r.count = r.stories.size();
            if (k != null) j.sertakan(Collections.singleton(k), r.users, r.chats);
            return r;
        }
        if (q instanceof TL_stories.TL_stories_readStories) {
            TL_stories.TL_stories_readStories b = (TL_stories.TL_stories_readStories) q;
            String k = j.kunciDari(b.peer);
            Vector<Vector.Int> r = new Vector<>(Vector.Int::TLDeserialize);
            if (k != null) for (JSONObject s : milik(k)) if (nomor(s) <= b.max_id && dilihat(s)) r.objects.add(new Vector.Int(nomor(s)));
            return r;
        }
        if (q instanceof TL_stories.TL_stories_incrementStoryViews) {
            TL_stories.TL_stories_incrementStoryViews b = (TL_stories.TL_stories_incrementStoryViews) q;
            String k = j.kunciDari(b.peer);
            if (k != null) for (int id : b.id) { JSONObject s = cari(k, id); if (s != null) dilihat(s); }
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TL_stories.TL_stories_getStoriesViews) {
            TL_stories.TL_stories_storyViews r = new TL_stories.TL_stories_storyViews();
            HashSet<String> pihak = new HashSet<>();
            for (int id : ((TL_stories.TL_stories_getStoriesViews) q).id) {
                JSONObject s = cari(j.aku, id);
                r.views.add(s == null ? new TL_stories.TL_storyViews() : lihat(s));
                JSONArray a = s == null ? null : s.optJSONArray("views");
                for (int i = 0; a != null && i < a.length(); i++) pihak.add(a.optJSONObject(i).optString("email"));
            }
            j.sertakan(pihak, r.users, new ArrayList<>());
            return r;
        }
        if (q instanceof TL_stories.TL_stories_getStoryViewsList) return penonton((TL_stories.TL_stories_getStoryViewsList) q);
        if (q instanceof TL_stories.TL_stories_sendReaction) {
            TL_stories.TL_stories_sendReaction b = (TL_stories.TL_stories_sendReaction) q;
            String k = j.kunciDari(b.peer);
            JSONObject s = k == null ? null : cari(k, b.story_id);
            if (s == null) throw new Jembatan.Gagal(400, "STORY_ID_INVALID");
            boolean suka = b.reaction != null && !(b.reaction instanceof TLRPC.TL_reactionEmpty);
            j.api("/api/status/like", Jembatan.o("id", s.optString("id"), "on", suka));
            synchronized (kunci) { s.put("liked", suka); }
            return kosong();
        }
        if (q instanceof TL_stories.TL_stories_getAllReadPeerStories) return kosong();
        if (q instanceof TL_stories.TL_stories_getChatsToSend) return new TLRPC.TL_messages_chats();
        if (q instanceof TL_stories.TL_stories_getPinnedStories || q instanceof TL_stories.TL_stories_getStoriesArchive) return new TL_stories.TL_stories_stories();
        if (q instanceof TL_stories.TL_stories_getPeerMaxIDs) {
            Vector<TLRPC.TL_recentStory> r = new Vector<>(TLRPC.TL_recentStory::TLdeserialize);
            for (TLRPC.InputPeer p : ((TL_stories.TL_stories_getPeerMaxIDs) q).id) {
                String k = j.kunciDari(p);
                List<JSONObject> isi = k == null ? new ArrayList<>() : milik(k);
                TLRPC.TL_recentStory x = new TLRPC.TL_recentStory();
                if (!isi.isEmpty()) { x.max_id = nomor(isi.get(isi.size() - 1)); x.flags |= 2; }
                r.objects.add(x);
            }
            return r;
        }
        return null;
    }

    private void muat() throws Exception { if (!dimuat || perlu) segarkan(); }

    private static TLRPC.TL_updates kosong() {
        TLRPC.TL_updates r = new TLRPC.TL_updates();
        r.date = (int) (System.currentTimeMillis() / 1000);
        return r;
    }

    private boolean dilihat(JSONObject s) throws Exception {
        synchronized (kunci) {
            if (s.optBoolean("viewed") || s.optString("owner").equals(j.aku)) return false;
            s.put("viewed", true);
        }
        try { j.api("/api/status/view", Jembatan.o("id", s.optString("id"))); }
        catch (Exception e) { synchronized (kunci) { s.put("viewed", false); } throw e; }
        return true;
    }

    private TLObject semua(TL_stories.TL_stories_getAllStories q) throws Exception {
        TL_stories.TL_stories_allStories r = new TL_stories.TL_stories_allStories();
        r.state = Long.toString(System.currentTimeMillis());
        r.stealth_mode = new TL_stories.TL_storiesStealthMode();
        if (q.include_hidden || q.next) return r; // tidak ada status tersembunyi, dan semuanya terkirim sekaligus
        j.tungguTerisi();
        muat();
        HashMap<String, Long> akhir = new HashMap<>();
        HashSet<String> belum = new HashSet<>();
        long batas = System.currentTimeMillis() - SEHARI;
        synchronized (kunci) {
            for (JSONObject s : semua.values()) {
                if (s.optLong("ts") <= batas) continue;
                akhir.put(s.optString("owner"), s.optLong("ts"));
                if (!s.optBoolean("viewed")) belum.add(s.optString("owner"));
            }
        }
        ArrayList<String> urut = new ArrayList<>(akhir.keySet());
        final String RESMI = "resmi@appakabar"; // status resmi selalu paling depan
        Collections.sort(urut, (a, b) -> a.equals(RESMI) != b.equals(RESMI) ? (a.equals(RESMI) ? -1 : 1) : belum.contains(a) != belum.contains(b) ? (belum.contains(a) ? -1 : 1) : Long.compare(akhir.get(b), akhir.get(a)));
        for (String k : urut) r.peer_stories.add(orang(k));
        r.count = urut.size();
        j.sertakan(urut, r.users, r.chats);
        return r;
    }

    private TLObject penonton(TL_stories.TL_stories_getStoryViewsList q) throws Exception {
        JSONObject s = cari(j.aku, q.id);
        TL_stories.TL_storyViewsList r = new TL_stories.TL_storyViewsList();
        JSONArray a = s == null ? null : s.optJSONArray("views");
        ArrayList<TL_stories.StoryView> suka = new ArrayList<>(), lain = new ArrayList<>();
        HashSet<String> pihak = new HashSet<>();
        for (int i = a == null ? -1 : a.length() - 1; i >= 0; i--) {
            JSONObject x = a.getJSONObject(i);
            String e = x.optString("email");
            r.views_count++;
            if (x.optBoolean("like")) r.reactions_count++;
            TLRPC.User u = j.user(e);
            if (!TextUtils.isEmpty(q.q) && !u.first_name.toLowerCase().contains(q.q.toLowerCase()) || q.just_contacts && !u.contact) continue;
            TL_stories.TL_storyView v = new TL_stories.TL_storyView();
            v.user_id = u.id;
            v.date = (int) (x.optLong("ts") / 1000);
            if (x.optBoolean("like")) { v.reaction = hati(); v.flags |= 4; }
            (q.reactions_first && x.optBoolean("like") ? suka : lain).add(v);
            pihak.add(e);
        }
        r.views.addAll(suka);
        r.views.addAll(lain);
        r.count = r.views.size();
        j.sertakan(pihak, r.users, r.chats);
        return r;
    }

    /** Pilihan penonton Appakabar -> {mode, list} server. */
    private JSONObject untuk(ArrayList<TLRPC.InputPrivacyRule> aturan) throws Exception {
        HashSet<String> hanya = new HashSet<>(), kecuali = new HashSet<>();
        boolean khusus = false, umum = false;
        for (TLRPC.InputPrivacyRule x : aturan) {
            if (x instanceof TLRPC.TL_inputPrivacyValueAllowAll || x instanceof TLRPC.TL_inputPrivacyValueAllowContacts) umum = true;
            else if (x instanceof TLRPC.TL_inputPrivacyValueAllowUsers) { khusus = true; orang(((TLRPC.TL_inputPrivacyValueAllowUsers) x).users, hanya); }
            else if (x instanceof TLRPC.TL_inputPrivacyValueDisallowUsers) orang(((TLRPC.TL_inputPrivacyValueDisallowUsers) x).users, kecuali);
            else if (x instanceof TLRPC.TL_inputPrivacyValueAllowChatParticipants) { khusus = true; for (long g : ((TLRPC.TL_inputPrivacyValueAllowChatParticipants) x).chats) hanya.addAll(j.anggota(g)); }
            else if (x instanceof TLRPC.TL_inputPrivacyValueDisallowChatParticipants) for (long g : ((TLRPC.TL_inputPrivacyValueDisallowChatParticipants) x).chats) kecuali.addAll(j.anggota(g));
            else throw new Jembatan.Gagal(400, "PRIVACY_VALUE_INVALID"); // jangan sampai terkirim lebih luas dari yang dipilih
        }
        if (khusus == umum) throw new Jembatan.Gagal(400, "PRIVACY_VALUE_INVALID");
        hanya.removeAll(kecuali);
        return khusus ? Jembatan.o("mode", "only", "list", new JSONArray(hanya)) : Jembatan.o("mode", kecuali.isEmpty() ? "contacts" : "except", "list", new JSONArray(kecuali));
    }

    private void orang(ArrayList<TLRPC.InputUser> dari, HashSet<String> ke) throws Exception {
        for (TLRPC.InputUser u : dari) {
            String k = j.kunciDari(u);
            if (k == null) throw new Jembatan.Gagal(400, "USER_ID_INVALID");
            ke.add(k);
        }
    }

    private TLObject kirim(TL_stories.TL_stories_sendStory q) throws Exception {
        if (!j.aku.equals(j.kunciDari(q.peer))) throw new Jembatan.Gagal(400, "PEER_ID_INVALID");
        JSONObject untuk = untuk(q.privacy_rules);
        String[] isi = j.berkas.kiriman(q.media);
        if (isi == null || !isi[0].equals("img") && !isi[0].equals("video")) throw new Jembatan.Gagal(400, "MEDIA_INVALID");
        String ket = TextUtils.isEmpty(q.caption) ? "" : Tebal.tulis(q.caption, q.entities);
        JSONObject s = j.api("/api/status", Jembatan.o("kind", isi[0], "media", isi[1], "text", ket, "untuk", untuk));
        JSONObject u = s.optJSONObject("untuk");
        if (u == null || !u.optString("mode").equals(untuk.optString("mode"))) {
            // server lama tidak mengenal penonton per status: tarik lagi daripada terlihat semua kontak
            j.api("/api/status/delete", Jembatan.o("id", s.optString("id")));
            throw new Jembatan.Gagal(400, "SERVER_LAMA");
        }
        s.put("viewed", true);
        s.put("views", new JSONArray());
        synchronized (kunci) { if (!semua.containsKey(s.optString("id"))) semua.put(s.optString("id"), s); }
        TL_stories.TL_updateStory x = new TL_stories.TL_updateStory();
        x.peer = j.peer(j.aku);
        x.story = item(s);
        TLRPC.TL_updates r = kosong();
        r.updates.add(x);
        j.sertakan(Collections.singleton(j.aku), r.users, r.chats);
        return r;
    }
}
