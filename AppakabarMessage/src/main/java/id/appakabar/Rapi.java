package id.appakabar;

import org.json.JSONArray;
import org.json.JSONObject;
import org.appakabar.tgnet.TLObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.tl.TL_account;
import org.appakabar.tgnet.tl.TL_update;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;

/** Arsip, sematan chat, dan bisukan: disimpan di server supaya sama di HP, web, dan aplikasi lama. */
class Rapi {
    private static final Object KUNCI = new Object();

    static LinkedHashSet<String> daftar(Jembatan j, String nama) { return daftar(j.pribadi(), nama); }

    private static LinkedHashSet<String> daftar(JSONObject s, String nama) {
        LinkedHashSet<String> r = new LinkedHashSet<>();
        JSONArray a = s.optJSONArray(nama);
        for (int i = 0; a != null && i < a.length(); i++) r.add(a.optString(i));
        return r;
    }

    static boolean ada(Jembatan j, String nama, String k) { return daftar(j, nama).contains(k); }

    static TLRPC.TL_peerNotifySettings bisu(Jembatan j, String k) { return bisu(j.pribadi(), k); }

    private static TLRPC.TL_peerNotifySettings bisu(JSONObject s, String k) {
        TLRPC.TL_peerNotifySettings r = new TLRPC.TL_peerNotifySettings();
        JSONObject m = s.optJSONObject("muted");
        long t = m == null ? 0 : m.optLong(k);
        if (t > System.currentTimeMillis()) { r.mute_until = (int) Math.min(Integer.MAX_VALUE, t / 1000); r.flags |= 4; }
        return r;
    }

    private static void simpan(Jembatan j, String nama, LinkedHashSet<String> isi) throws Exception {
        j.simpanPribadi(nama, new JSONArray(new ArrayList<>(isi)));
    }

    static TLObject jawab(Jembatan j, TLObject q) throws Exception {
        if (q instanceof TLRPC.TL_folders_editPeerFolders) {
            synchronized (KUNCI) {
                LinkedHashSet<String> a = daftar(j, "archived");
                for (TLRPC.TL_inputFolderPeer p : ((TLRPC.TL_folders_editPeerFolders) q).folder_peers) {
                    String k = j.kunciDari(p.peer);
                    if (k == null) continue;
                    if (p.folder_id == 1) a.add(k); else a.remove(k);
                }
                simpan(j, "archived", a);
            }
            TLRPC.TL_updates r = new TLRPC.TL_updates();
            r.date = Jembatan.kini();
            return r;
        }
        if (q instanceof TLRPC.TL_messages_toggleDialogPin) {
            TLRPC.TL_messages_toggleDialogPin p = (TLRPC.TL_messages_toggleDialogPin) q;
            String k = kunci(j, p.peer);
            if (k != null) synchronized (KUNCI) {
                LinkedHashSet<String> a = new LinkedHashSet<>();
                if (p.pinned) a.add(k);
                for (String x : daftar(j, "pins")) if (!x.equals(k)) a.add(x);
                simpan(j, "pins", a);
            }
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_messages_reorderPinnedDialogs) {
            TLRPC.TL_messages_reorderPinnedDialogs p = (TLRPC.TL_messages_reorderPinnedDialogs) q;
            if (p.folder_id == 0) synchronized (KUNCI) {
                LinkedHashSet<String> a = new LinkedHashSet<>();
                for (TLRPC.InputDialogPeer x : p.order) { String k = kunci(j, x); if (k != null) a.add(k); }
                simpan(j, "pins", a);
            }
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TL_account.setGlobalPrivacySettings) {
            j.simpanPribadi("arsipKeluar", ((TL_account.setGlobalPrivacySettings) q).settings.keep_archived_unmuted ? 0 : 1);
            return umum(j);
        }
        if (q instanceof TL_account.getGlobalPrivacySettings) return umum(j);
        if (q instanceof TL_account.updateNotifySettings) {
            TL_account.updateNotifySettings p = (TL_account.updateNotifySettings) q;
            // bunyi dan pratinjau disimpan aplikasi di HP; lama bisu per chat ikut ke server supaya push-nya senyap
            String k = p.peer instanceof TLRPC.TL_inputNotifyPeer ? j.kunciDari(((TLRPC.TL_inputNotifyPeer) p.peer).peer) : null;
            if (k != null) synchronized (KUNCI) {
                JSONObject m = j.pribadi().optJSONObject("muted");
                m = m == null ? new JSONObject() : new JSONObject(m.toString());
                if (p.settings.mute_until > Jembatan.kini()) m.put(k, p.settings.mute_until * 1000L); else m.remove(k);
                j.simpanPribadi("muted", m);
            }
            return new TLRPC.TL_boolTrue();
        }
        return null;
    }

    /** Bawaan Appakabar: chat tetap diarsipkan saat ada pesan baru. */
    private static TLRPC.TL_globalPrivacySettings umum(Jembatan j) {
        TLRPC.TL_globalPrivacySettings r = new TLRPC.TL_globalPrivacySettings();
        r.keep_archived_unmuted = r.keep_archived_folders = j.pribadi().optInt("arsipKeluar") == 0;
        return r;
    }

    /** Pesan baru mengeluarkan chat dari arsip hanya bila pengguna memilihnya. */
    static void pesanMasuk(Jembatan j, String k) {
        if (j.pribadi().optInt("arsipKeluar") == 0 || !ada(j, "archived", k) || bisu(j, k).mute_until != 0) return;
        new Thread(() -> {
            try {
                synchronized (KUNCI) { LinkedHashSet<String> a = daftar(j, "archived"); if (a.remove(k)) simpan(j, "archived", a); }
            } catch (Exception e) { org.appakabar.messenger.FileLog.e(e); }
        }).start();
    }

    private static String kunci(Jembatan j, TLRPC.InputDialogPeer p) {
        return p instanceof TLRPC.TL_inputDialogPeer ? j.kunciDari(((TLRPC.TL_inputDialogPeer) p).peer) : null;
    }

    /** Perubahan dari perangkat lain ditampilkan langsung. */
    static void samakan(Jembatan j, JSONObject dulu, JSONObject kini) {
        LinkedHashSet<String> a = daftar(dulu, "archived"), b = daftar(kini, "archived"), beda = new LinkedHashSet<>(a);
        beda.addAll(b);
        TL_update.TL_updateFolderPeers u = new TL_update.TL_updateFolderPeers();
        for (String k : beda) if (a.contains(k) != b.contains(k)) {
            TLRPC.TL_folderPeer f = new TLRPC.TL_folderPeer();
            f.peer = j.peer(k); f.folder_id = b.contains(k) ? 1 : 0;
            u.folder_peers.add(f);
        }
        if (!u.folder_peers.isEmpty()) { u.pts = j.maju(0); u.pts_count = 1; j.kabarkan(u, beda); }
        ArrayList<String> p = new ArrayList<>(daftar(dulu, "pins")), t = new ArrayList<>(daftar(kini, "pins"));
        if (!p.equals(t)) {
            TL_update.TL_updatePinnedDialogs s = new TL_update.TL_updatePinnedDialogs();
            s.flags |= 1;
            for (String k : t) { TLRPC.TL_dialogPeer d = new TLRPC.TL_dialogPeer(); d.peer = j.peer(k); s.order.add(d); }
            j.kabarkan(s, t);
        }
        JSONObject x = dulu.optJSONObject("muted"), y = kini.optJSONObject("muted");
        LinkedHashSet<String> semua = new LinkedHashSet<>();
        for (JSONObject o : new JSONObject[]{x, y}) if (o != null) for (Iterator<String> i = o.keys(); i.hasNext(); ) semua.add(i.next());
        for (String k : semua) if ((x == null ? 0 : x.optLong(k)) != (y == null ? 0 : y.optLong(k))) {
            TL_update.TL_updateNotifySettings n = new TL_update.TL_updateNotifySettings();
            TLRPC.TL_notifyPeer w = new TLRPC.TL_notifyPeer();
            w.peer = j.peer(k); n.peer = w; n.notify_settings = bisu(kini, k);
            j.kabarkan(n, Collections.singletonList(k));
        }
    }
}
