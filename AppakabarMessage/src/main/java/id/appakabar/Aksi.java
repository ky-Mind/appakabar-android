/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.tgnet.TLObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.tl.TL_account;
import org.appakabar.tgnet.tl.TL_update;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;

/** Tindakan di luar chat biasa: teruskan, kontak, grup, tautan undangan, sematan, privasi, perangkat, QR, laporan. */
public final class Aksi {
    public static final String SITUS = "https://appakabar.xianzing.my.id/";
    private final Jembatan j;

    Aksi(Jembatan j) { this.j = j; }

    TLObject jawab(TLObject q) throws Exception {
        if (q instanceof TLRPC.TL_messages_forwardMessages) return teruskan((TLRPC.TL_messages_forwardMessages) q);
        // kontak
        if (q instanceof TLRPC.TL_contacts_addContact) return kontak(((TLRPC.TL_contacts_addContact) q).id, true);
        if (q instanceof TLRPC.TL_contacts_deleteContacts) {
            TLObject r = null;
            for (TLRPC.InputUser u : ((TLRPC.TL_contacts_deleteContacts) q).id) r = kontak(u, false);
            return r;
        }
        if (q instanceof TLRPC.TL_contacts_importContacts) { // kolom "phone" berisi email
            TLRPC.TL_contacts_importedContacts r = new TLRPC.TL_contacts_importedContacts();
            for (TLRPC.TL_inputPhoneContact c : ((TLRPC.TL_contacts_importContacts) q).contacts) {
                String e = c.phone == null ? "" : c.phone.trim().toLowerCase();
                if (!e.contains("@") || e.equals(j.aku)) continue;
                JSONArray a = j.api("/api/lookup", Jembatan.o("emails", new JSONArray().put(e))).optJSONArray("found");
                if (a == null || a.length() == 0) continue;
                j.api("/api/contacts", Jembatan.o("email", e));
                j.ambilMeta();
                r.users.add(j.user(e));
            }
            return r;
        }
        // QR
        if (q instanceof TLRPC.TL_contacts_exportContactToken) {
            TLRPC.TL_exportedContactToken r = new TLRPC.TL_exportedContactToken();
            r.url = SITUS + "contact/" + Base64.encodeToString(j.aku.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            r.expires = Jembatan.kini() + 365 * 86400;
            return r;
        }
        if (q instanceof TLRPC.TL_contacts_importContactToken) {
            String e;
            try { e = new String(Base64.decode(((TLRPC.TL_contacts_importContactToken) q).token, Base64.URL_SAFE), StandardCharsets.UTF_8).trim().toLowerCase(); }
            catch (IllegalArgumentException x) { throw new Jembatan.Gagal(400, "IMPORT_TOKEN_INVALID"); }
            if (e.equals(j.aku)) return j.user(e);
            JSONArray a = j.api("/api/lookup", Jembatan.o("emails", new JSONArray().put(e))).optJSONArray("found");
            if (a == null || a.length() == 0) throw new Jembatan.Gagal(400, "IMPORT_TOKEN_INVALID");
            j.kenal(a.getJSONObject(0));
            return j.user(e);
        }
        // grup
        if (q instanceof TLRPC.TL_messages_createChat) {
            TLRPC.TL_messages_createChat c = (TLRPC.TL_messages_createChat) q;
            JSONArray m = new JSONArray();
            for (TLRPC.InputUser u : c.users) { String e = j.kunciDari(u); if (e != null) m.put(e); }
            JSONObject g = j.api("/api/groups", Jembatan.o("name", c.title, "members", m));
            if (c.ttl_period > 0) { j.api("/api/atur", Jembatan.o("chat", "g:" + g.getString("id"), "ttl", lama(c.ttl_period))); j.ambilMeta(); }
            return diundang(segar("g:" + g.getString("id")));
        }
        if (q instanceof TLRPC.TL_messages_editChatTitle) return grup(((TLRPC.TL_messages_editChatTitle) q).chat_id, "name", ((TLRPC.TL_messages_editChatTitle) q).title);
        if (q instanceof TLRPC.TL_messages_editChatAbout) {
            ubahGrup(j.kunciDari(((TLRPC.TL_messages_editChatAbout) q).peer), "about", ((TLRPC.TL_messages_editChatAbout) q).about);
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_messages_editChatPhoto) {
            TLRPC.TL_messages_editChatPhoto p = (TLRPC.TL_messages_editChatPhoto) q;
            return grup(p.chat_id, "avatar", p.photo instanceof TLRPC.TL_inputChatUploadedPhoto && ((TLRPC.TL_inputChatUploadedPhoto) p.photo).file != null ? j.berkas.unggah(((TLRPC.TL_inputChatUploadedPhoto) p.photo).file, "grup.jpg", "image/jpeg") : "");
        }
        if (q instanceof TLRPC.TL_messages_addChatUser) {
            TLRPC.TL_messages_addChatUser p = (TLRPC.TL_messages_addChatUser) q;
            return diundang(grup(p.chat_id, "members", new JSONArray().put(j.kunciDari(p.user_id))));
        }
        if (q instanceof TLRPC.TL_messages_deleteChatUser) {
            TLRPC.TL_messages_deleteChatUser p = (TLRPC.TL_messages_deleteChatUser) q;
            String e = j.kunciDari(p.user_id);
            return j.aku.equals(e) ? grup(p.chat_id, "leave", true) : grup(p.chat_id, "remove", e);
        }
        if (q instanceof TLRPC.TL_messages_editChatAdmin) {
            TLRPC.TL_messages_editChatAdmin p = (TLRPC.TL_messages_editChatAdmin) q;
            grup(p.chat_id, p.is_admin ? "jadiadmin" : "lepasadmin", j.kunciDari(p.user_id));
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_messages_editChatDefaultBannedRights) {
            TLRPC.TL_messages_editChatDefaultBannedRights p = (TLRPC.TL_messages_editChatDefaultBannedRights) q;
            String k = j.kunciDari(p.peer);
            j.api("/api/groups/update", Jembatan.o("id", idGrup(k), "kirim", p.banned_rights.send_messages || p.banned_rights.send_plain ? "admin" : "all",
                "ubah", p.banned_rights.change_info ? "admin" : "all", "tambah", p.banned_rights.invite_users ? "admin" : "all"));
            return segar(k);
        }
        // tautan undangan
        if (q instanceof TLRPC.TL_messages_exportChatInvite) {
            String k = j.kunciDari(((TLRPC.TL_messages_exportChatInvite) q).peer);
            return tautan(j.api("/api/groups/update", Jembatan.o("id", idGrup(k), "undangan", "buat")).optString("kode"), k);
        }
        if (q instanceof TLRPC.TL_messages_getExportedChatInvites) {
            TLRPC.TL_messages_getExportedChatInvites p = (TLRPC.TL_messages_getExportedChatInvites) q;
            TLRPC.TL_messages_exportedChatInvites r = new TLRPC.TL_messages_exportedChatInvites();
            String k = j.kunciDari(p.peer);
            JSONObject g = j.dataGrup(k);
            if (!p.revoked && g != null && g.optString("kode").isEmpty()) { // grup baru: buat tautannya sekarang, seperti Appakabar
                String b = j.api("/api/groups/update", Jembatan.o("id", idGrup(k), "undangan", "buat")).optString("kode");
                j.ambilMeta();
                if (!b.isEmpty()) g = Jembatan.o("kode", b);
            }
            if (!p.revoked && g != null && !g.optString("kode").isEmpty()) { r.invites.add(tautan(g.optString("kode"), k)); r.count = 1; }
            r.users.add(j.user(j.aku));
            return r;
        }
        if (q instanceof TLRPC.TL_messages_checkChatInvite) {
            JSONObject g = j.api("/api/undangan?k=" + Uri.encode(((TLRPC.TL_messages_checkChatInvite) q).hash), null);
            if (g.optBoolean("anggota")) { TLRPC.TL_chatInviteAlready r = new TLRPC.TL_chatInviteAlready(); r.chat = j.chat("g:" + g.getString("id")); return r; }
            TLRPC.TL_chatInvite r = new TLRPC.TL_chatInvite();
            r.title = g.optString("name"); r.about = g.optString("about"); r.participants_count = g.optInt("jumlah");
            r.photo = g.optString("avatar").isEmpty() ? new TLRPC.TL_photoEmpty() : Berkas.fotoProfil(j.no("a:" + g.optString("avatar")), Jembatan.kini());
            return r;
        }
        // sematan: satu per chat, berlaku untuk semua orang di chat itu
        if (q instanceof TLRPC.TL_messages_updatePinnedMessage) {
            TLRPC.TL_messages_updatePinnedMessage p = (TLRPC.TL_messages_updatePinnedMessage) q;
            String k = j.kunciDari(p.peer);
            j.api("/api/atur", Jembatan.o("chat", k, "pin", p.unpin ? 0 : p.id, "lama", 2592000000L));
            j.ambilMeta();
            TL_update.TL_updatePinnedMessages u = new TL_update.TL_updatePinnedMessages();
            u.pinned = !p.unpin; u.peer = j.peer(k); u.messages.add(p.id); u.pts = j.maju(0); u.pts_count = 1;
            TLRPC.TL_updates r = kosong();
            r.updates.add(u);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_setHistoryTTL) {
            TLRPC.TL_messages_setHistoryTTL p = (TLRPC.TL_messages_setHistoryTTL) q;
            long t = lama(p.period);
            j.api("/api/atur", Jembatan.o("chat", j.kunciDari(p.peer), "ttl", t));
            j.ambilMeta();
            return kosong();
        }
        // privasi
        if (q instanceof TL_account.getPrivacy) return privasi(jenis(((TL_account.getPrivacy) q).key));
        if (q instanceof TL_account.setPrivacy) return aturPrivasi((TL_account.setPrivacy) q);
        if (q instanceof TL_account.getAccountTTL) { TLRPC.TL_accountDaysTTL r = new TLRPC.TL_accountDaysTTL(); r.days = 3650; return r; }
        TLObject ai = EditorAi.jawab(j, q);
        if (ai != null) return ai;
        TLObject rapi = Rapi.jawab(j, q);
        if (rapi != null) return rapi;
        if (q instanceof TL_account.getNotifySettings) return new TLRPC.TL_peerNotifySettings();
        // perangkat
        if (q instanceof TL_account.getAuthorizations) return perangkat();
        if (q instanceof TL_account.resetAuthorization) {
            j.api("/api/devices/logout", Jembatan.o("id", String.format("%010x", ((TL_account.resetAuthorization) q).hash)));
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_auth_resetAuthorizations) {
            JSONArray a = j.api("/api/devices", null).getJSONArray("devices");
            for (int i = 0; i < a.length(); i++) if (!a.getJSONObject(i).optBoolean("ini")) j.api("/api/devices/logout", Jembatan.o("id", a.getJSONObject(i).getString("id")));
            return new TLRPC.TL_boolTrue();
        }
        // laporan masuk ke halaman admin
        if (q instanceof TL_account.reportPeer) {
            TL_account.reportPeer p = (TL_account.reportPeer) q;
            lapor(j.kunciDari(p.peer), p.reason.getClass().getSimpleName().replace("TL_inputReportReason", "") + " " + (p.message == null ? "" : p.message));
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TLRPC.TL_messages_reportSpam) { lapor(j.kunciDari(((TLRPC.TL_messages_reportSpam) q).peer), "Spam"); return new TLRPC.TL_boolTrue(); }
        if (q instanceof TLRPC.TL_messages_report) {
            TLRPC.TL_messages_report p = (TLRPC.TL_messages_report) q;
            String[] sebab = {"Spam", "Penipuan", "Kekerasan atau ancaman", "Konten seksual", "Menyamar sebagai orang lain", "Akun diretas", "Lainnya"};
            if (p.option == null || p.option.length == 0) {
                TLRPC.TL_reportResultChooseOption r = new TLRPC.TL_reportResultChooseOption();
                r.title = LocaleController.getString(R.string.LaporSebab);
                String[] tampil = LocaleController.getString(R.string.LaporPilihan).split("\\|");
                for (int i = 0; i < sebab.length; i++) {
                    TLRPC.TL_messageReportOption b = new TLRPC.TL_messageReportOption();
                    b.text = tampil[i]; b.option = new byte[]{(byte) (i + 1)};
                    r.options.add(b);
                }
                return r;
            }
            int n = Math.max(0, Math.min(sebab.length, p.option[0]) - 1);
            lapor(j.kunciDari(p.peer), sebab[n] + (p.id.isEmpty() ? ". " : ". Pesan nomor " + p.id + ". ") + (p.message == null ? "" : p.message));
            return new TLRPC.TL_reportResultReported();
        }
        return null;
    }

    /** Server hanya mengenal 24 jam, 7 hari, dan 90 hari. */
    private static long lama(int detik) { return detik == 0 ? 0 : detik <= 86400 ? 86400000L : detik <= 604800 ? 604800000L : 7776000000L; }

    private void lapor(String k, String isi) throws Exception {
        j.api("/api/report", Jembatan.o("jenis", "Kontak", "pesan", "Laporan: " + isi.trim(), "tentang", k == null ? "" : k, "hal", "aplikasi", "versi", org.appakabar.messenger.BuildVars.BUILD_VERSION_STRING));
    }

    private TLObject kontak(TLRPC.InputUser u, boolean tambah) throws Exception {
        String e = j.kunciDari(u);
        if (e == null) throw new Jembatan.Gagal(400, "CONTACT_ID_INVALID");
        j.api(tambah ? "/api/contacts" : "/api/contacts/delete", Jembatan.o("email", e));
        j.ambilMeta();
        TLRPC.TL_updates r = kosong();
        TL_update.TL_updatePeerSettings s = new TL_update.TL_updatePeerSettings();
        s.peer = j.peer(e); s.settings = new TLRPC.TL_peerSettings();
        r.updates.add(s);
        r.users.add(j.user(e));
        return r;
    }

    private TLObject teruskan(TLRPC.TL_messages_forwardMessages q) throws Exception {
        String k = j.kunciDari(q.to_peer);
        if (k == null) throw new Jembatan.Gagal(400, "PEER_ID_INVALID");
        TLRPC.TL_updates r = kosong();
        HashSet<String> pihak = new HashSet<>();
        for (int i = 0; i < q.id.size(); i++) {
            JSONObject m = j.pesan(q.id.get(i));
            if (m == null || m.optBoolean("once") || m.optString("kind").equals("sys")) throw new Jembatan.Gagal(400, "MESSAGE_ID_INVALID");
            String cid = "t" + Long.toHexString(q.random_id.get(i)), isi = m.optString("text");
            if (q.drop_media_captions && (m.optString("kind").equals("img") || m.optString("kind").equals("video"))) isi = isi.split("\\|")[0];
            j.catatKiriman(cid);
            JSONObject n = j.api("/api/send", Jembatan.o("to", k, "kind", m.optString("kind"), "text", isi, "cid", cid, "fwd", !q.drop_author, "bulat", m.optBoolean("bulat")));
            j.berkas.siapkan(n);
            TL_update.TL_updateMessageID d = new TL_update.TL_updateMessageID();
            d.id = n.optInt("id"); d.random_id = q.random_id.get(i);
            r.updates.add(d);
            r.updates.add(j.pesanBaru(n));
            pihak.add(k); pihak.add(j.aku);
        }
        j.sertakan(pihak, r.users, r.chats);
        return r;
    }

    // ---------- grup ----------
    private static String idGrup(String k) throws Exception {
        if (k == null || !k.startsWith("g:")) throw new Jembatan.Gagal(400, "CHAT_ID_INVALID");
        return k.substring(2);
    }

    private void ubahGrup(String k, String apa, Object isi) throws Exception {
        j.api("/api/groups/update", Jembatan.o("id", idGrup(k), apa, isi));
        j.ambilMeta();
    }

    private TLRPC.TL_updates grup(long id, String apa, Object isi) throws Exception {
        String k = j.kunciNomor(id);
        ubahGrup(k, apa, isi);
        return segar(k);
    }

    private static TLRPC.TL_updates kosong() {
        TLRPC.TL_updates r = new TLRPC.TL_updates();
        r.date = Jembatan.kini();
        return r;
    }

    /** Info grup terbaru, termasuk daftar anggotanya. */
    private TLRPC.TL_updates segar(String k) throws Exception {
        j.ambilMeta();
        TLRPC.TL_updates r = kosong();
        ArrayList<String> pihak = new ArrayList<>();
        pihak.add(k);
        TLRPC.ChatParticipants p = j.peserta(k, pihak);
        if (p != null) { TL_update.TL_updateChatParticipants u = new TL_update.TL_updateChatParticipants(); u.participants = p; r.updates.add(u); }
        j.sertakan(pihak, r.users, r.chats);
        return r;
    }

    private static TLObject diundang(TLRPC.TL_updates u) {
        TLRPC.TL_messages_invitedUsers r = new TLRPC.TL_messages_invitedUsers();
        r.updates = u;
        return r;
    }

    TLRPC.TL_chatInviteExported tautan(String kode, String k) {
        TLRPC.TL_chatInviteExported r = new TLRPC.TL_chatInviteExported();
        JSONObject g = j.dataGrup(k);
        r.permanent = true; r.link = SITUS + "?g=" + kode; r.admin_id = j.no(j.aku);
        r.date = g == null ? Jembatan.kini() : (int) (g.optLong("created") / 1000);
        return r;
    }

    // ---------- privasi ----------
    private static String jenis(TLRPC.InputPrivacyKey k) {
        if (k instanceof TLRPC.TL_inputPrivacyKeyStatusTimestamp) return "seen";
        if (k instanceof TLRPC.TL_inputPrivacyKeyProfilePhoto) return "photo";
        if (k instanceof TLRPC.TL_inputPrivacyKeyAbout) return "about";
        if (k instanceof TLRPC.TL_inputPrivacyKeyChatInvite) return "groups";
        return "";
    }

    private TLObject privasi(String apa) throws Exception {
        TL_account.privacyRules r = new TL_account.privacyRules();
        JSONObject p = j.privasiku();
        String v = apa.isEmpty() ? "all" : p.optString(apa, "all");
        if (v.equals("except")) {
            TLRPC.TL_privacyValueDisallowUsers d = new TLRPC.TL_privacyValueDisallowUsers();
            JSONArray a = p.optJSONArray(apa + "_except");
            for (int i = 0; a != null && i < a.length(); i++) { d.users.add(j.no(a.getString(i))); r.users.add(j.user(a.getString(i))); }
            if (!d.users.isEmpty()) r.rules.add(d);
        }
        r.rules.add(v.equals("all") ? new TLRPC.TL_privacyValueAllowAll() : v.equals("none") ? new TLRPC.TL_privacyValueDisallowAll() : new TLRPC.TL_privacyValueAllowContacts());
        return r;
    }

    private TLObject aturPrivasi(TL_account.setPrivacy q) throws Exception {
        String apa = jenis(q.key), v = "none";
        if (apa.isEmpty()) throw new Jembatan.Gagal(400, "PRIVACY_KEY_INVALID");
        JSONArray kecuali = new JSONArray();
        for (TLRPC.InputPrivacyRule x : q.rules) {
            if (x instanceof TLRPC.TL_inputPrivacyValueAllowAll) v = "all";
            else if (x instanceof TLRPC.TL_inputPrivacyValueAllowContacts) v = "contacts";
            else if (x instanceof TLRPC.TL_inputPrivacyValueDisallowUsers) for (TLRPC.InputUser u : ((TLRPC.TL_inputPrivacyValueDisallowUsers) x).users) { String e = j.kunciDari(u); if (e != null) kecuali.put(e); }
        }
        JSONObject isi = new JSONObject();
        if (!apa.equals("groups") && kecuali.length() > 0 && !v.equals("none")) { v = "except"; isi.put(apa + "_except", kecuali); }
        if (apa.equals("groups") && v.equals("none")) v = "contacts"; // server hanya mengenal semua orang atau kontak
        j.api("/api/privacy", isi.put(apa, v));
        j.ambilMeta();
        return privasi(apa);
    }

    // ---------- perangkat ----------
    private TLObject perangkat() throws Exception {
        TL_account.authorizations r = new TL_account.authorizations();
        r.authorization_ttl_days = 365;
        JSONArray a = j.api("/api/devices", null).getJSONArray("devices");
        for (int i = 0; i < a.length(); i++) {
            JSONObject d = a.getJSONObject(i);
            TLRPC.TL_authorization x = new TLRPC.TL_authorization();
            x.current = d.optBoolean("ini");
            if (x.current) x.flags |= 1;
            x.hash = x.current ? 0 : Long.parseLong(d.getString("id"), 16);
            x.official_app = true;
            x.device_model = d.optString("model").isEmpty() ? "Perangkat" : d.optString("model");
            x.platform = d.optString("jenis"); x.system_version = ""; x.app_name = "Appakabar"; x.app_version = d.optString("versi");
            x.date_created = (int) (d.optLong("made") / 1000); x.date_active = (int) (d.optLong("last") / 1000);
            x.ip = x.country = x.region = "";
            r.authorizations.add(x);
        }
        return r;
    }

    // ---------- tautan ----------
    /** Ajak teman lewat aplikasi apa pun yang dipilih pengguna. */
    public static void undang(android.app.Activity a) {
        if (a == null) return;
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain");
        i.putExtra(android.content.Intent.EXTRA_TEXT, org.appakabar.messenger.LocaleController.getString(org.appakabar.messenger.R.string.AjakanTeman) + " " + SITUS);
        a.startActivity(android.content.Intent.createChooser(i, org.appakabar.messenger.LocaleController.getString(org.appakabar.messenger.R.string.InviteFriends)));
    }

    /** Apakah ini tautan kontak atau undangan grup Appakabar. */
    /** Chat resmi Appakabar hanya mengirim kabar; tidak bisa dibalas atau ditelepon. */
    public static boolean resmi(int akun, TLRPC.User u) { return u != null && resmi(akun, u.id); }
    public static boolean resmi(int akun, long id) { return id > 0 && "resmi@appakabar".equals(Jembatan.get(akun).email(id)); }

    public static boolean milik(String t) {
        try { Uri u = Uri.parse(t.trim()); return ubah(u) != u; } catch (Exception e) { return false; }
    }

    /** Tautan Appakabar diubah ke bentuk yang sudah dikenal pembuka tautan; tautan lain dikembalikan apa adanya. */
    public static Uri ubah(Uri u) {
        if (u == null || !Uri.parse(SITUS).getHost().equals(u.getHost())) return u;
        String p = u.getPath() == null ? "" : u.getPath(), g = u.isHierarchical() ? u.getQueryParameter("g") : null;
        if (g != null && !g.isEmpty()) return Uri.parse("https://t.me/joinchat/" + Uri.encode(g));
        return p.startsWith("/contact/") ? Uri.parse("https://t.me" + p) : u;
    }

    /** Galat saat masuk selalu ditampilkan: tanpa ini tombol lanjut tampak tidak bereaksi. */
    public static void galatMasuk(org.appakabar.ui.ActionBar.BaseFragment f, TLRPC.TL_error e) {
        if (f == null || f.getParentActivity() == null || e == null) return;
        String t = e.text == null ? "" : e.text;
        if (t.isEmpty() || t.equals("NETWORK") || t.equals("SERVER") || t.equals("INTERNAL") || t.equals("BELUM_ADA"))
            t = org.appakabar.messenger.LocaleController.getString(org.appakabar.messenger.R.string.MasukTakTerhubung);
        else if (t.contains("CODE_INVALID")) t = org.appakabar.messenger.LocaleController.getString(org.appakabar.messenger.R.string.InvalidCode);
        else if (t.contains("EXPIRED")) t = org.appakabar.messenger.LocaleController.getString(org.appakabar.messenger.R.string.CodeExpired);
        else t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
        org.appakabar.ui.Components.AlertsCreator.showSimpleAlert(f, t);
    }
}
