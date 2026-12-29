/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;
import org.appakabar.messenger.Emoji;
import org.appakabar.tgnet.TLObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.tl.TL_update;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;

/** Reaksi pesan dan polling. */
final class Reaksi {
    /** Nama berkas semu untuk gambar emoji bawaan. */
    static final String GAMBAR = "emoji:";
    private static final String[][] PILIHAN = {{"👍", "Suka"}, {"❤", "Cinta"}, {"😂", "Lucu"}, {"😮", "Kaget"}, {"😢", "Sedih"}, {"🙏", "Terima kasih"}, {"🔥", "Keren"}, {"👏", "Tepuk tangan"},
        {"🎉", "Selamat"}, {"😍", "Suka sekali"}, {"😁", "Senang"}, {"🤔", "Berpikir"}, {"😱", "Takut"}, {"😡", "Marah"}, {"👎", "Tidak suka"}, {"👌", "Oke"}, {"💯", "Seratus"}, {"😭", "Menangis"}};
    private final Jembatan j;

    Reaksi(Jembatan j) { this.j = j; }

    /** Tanpa penanda bentuk emoji, supaya hati dari web dan dari HP terhitung sama. */
    private static String rapi(String e) { return e.replace("\uFE0F", ""); }

    TLObject jawab(TLObject q) throws Exception {
        if (q instanceof TLRPC.TL_messages_getAvailableReactions) {
            TLRPC.TL_messages_availableReactions r = new TLRPC.TL_messages_availableReactions();
            r.hash = 1;
            for (String[] p : PILIHAN) {
                TLRPC.TL_availableReaction a = new TLRPC.TL_availableReaction();
                a.reaction = p[0]; a.title = p[1];
                a.static_icon = a.appear_animation = a.select_animation = a.activate_animation = a.effect_animation = a.center_icon = gambar(p[0]);
                r.reactions.add(a);
            }
            return r;
        }
        if (q instanceof TLRPC.TL_messages_getTopReactions || q instanceof TLRPC.TL_messages_getRecentReactions) {
            TLRPC.TL_messages_reactions r = new TLRPC.TL_messages_reactions();
            r.hash = 1;
            if (q instanceof TLRPC.TL_messages_getTopReactions) for (String[] p : PILIHAN) r.reactions.add(emoji(p[0]));
            return r;
        }
        if (q instanceof TLRPC.TL_messages_setDefaultReaction) return new TLRPC.TL_boolTrue();
        if (q instanceof TLRPC.TL_messages_sendReaction) {
            TLRPC.TL_messages_sendReaction p = (TLRPC.TL_messages_sendReaction) q;
            String e = "";
            for (TLRPC.Reaction x : p.reaction) if (x instanceof TLRPC.TL_reactionEmoji) e = rapi(((TLRPC.TL_reactionEmoji) x).emoticon);
            JSONObject m = j.api("/api/react", Jembatan.o("id", p.msg_id, "emoji", e.equals("❤") ? "❤\uFE0F" : e));
            j.simpan(m);
            return hasil(m, kabarReaksi(m));
        }
        if (q instanceof TLRPC.TL_messages_getMessageReactionsList) {
            TLRPC.TL_messages_getMessageReactionsList p = (TLRPC.TL_messages_getMessageReactionsList) q;
            TLRPC.TL_messages_messageReactionsList r = new TLRPC.TL_messages_messageReactionsList();
            JSONObject m = j.pesan(p.id);
            String mau = p.reaction instanceof TLRPC.TL_reactionEmoji ? rapi(((TLRPC.TL_reactionEmoji) p.reaction).emoticon) : null;
            for (TLRPC.MessagePeerReaction x : m == null ? new ArrayList<TLRPC.MessagePeerReaction>() : orang(m)) {
                if (mau != null && !mau.equals(((TLRPC.TL_reactionEmoji) x.reaction).emoticon)) continue;
                r.reactions.add(x);
                r.users.add(j.user(j.email(x.peer_id.user_id)));
            }
            r.count = r.reactions.size();
            return r;
        }
        if (q instanceof TLRPC.TL_messages_sendVote) {
            TLRPC.TL_messages_sendVote p = (TLRPC.TL_messages_sendVote) q;
            JSONArray pilih = new JSONArray();
            for (byte[] b : p.options) if (b.length > 0) pilih.put(b[0] & 0xff);
            JSONObject m = j.api("/api/vote", Jembatan.o("id", p.msg_id, "picks", pilih));
            j.simpan(m);
            return hasil(m, kabarPolling(m));
        }
        if (q instanceof TLRPC.TL_messages_getMessagesReactions) {
            TLRPC.TL_updates r = new TLRPC.TL_updates();
            r.date = Jembatan.kini();
            ArrayList<String> pihak = new ArrayList<>();
            for (int id : ((TLRPC.TL_messages_getMessagesReactions) q).id) {
                JSONObject m = j.pesan(id);
                if (m == null || m.optJSONObject("react") == null) continue;
                r.updates.add(kabarReaksi(m));
                for (Iterator<String> i = m.optJSONObject("react").keys(); i.hasNext(); ) pihak.add(i.next());
            }
            j.sertakan(pihak, r.users, r.chats);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_getPollResults) {
            JSONObject m = j.pesan(((TLRPC.TL_messages_getPollResults) q).msg_id);
            if (m == null || !m.optString("kind").equals("poll")) throw new Jembatan.Gagal(400, "MESSAGE_ID_INVALID");
            return hasil(m, kabarPolling(m));
        }
        if (q instanceof TLRPC.TL_messages_getPollVotes) {
            TLRPC.TL_messages_getPollVotes p = (TLRPC.TL_messages_getPollVotes) q;
            TLRPC.TL_messages_votesList r = new TLRPC.TL_messages_votesList();
            JSONObject m = j.pesan(p.id), v = m == null ? null : m.optJSONObject("votes");
            if (v != null) for (Iterator<String> i = v.keys(); i.hasNext(); ) {
                String e = i.next();
                JSONArray a = v.optJSONArray(e);
                for (int n = 0; a != null && n < a.length(); n++) {
                    if (p.option != null && p.option.length > 0 && (p.option[0] & 0xff) != a.optInt(n)) continue;
                    TLRPC.TL_messagePeerVote x = new TLRPC.TL_messagePeerVote();
                    x.peer = j.peer(e); x.option = new byte[]{(byte) a.optInt(n)}; x.date = (int) (m.optLong("ts") / 1000);
                    r.votes.add(x);
                    r.users.add(j.user(e));
                }
            }
            r.count = r.votes.size();
            return r;
        }
        return null;
    }

    private TLObject hasil(JSONObject m, TLRPC.Update u) {
        TLRPC.TL_updates r = new TLRPC.TL_updates();
        r.date = Jembatan.kini();
        r.updates.add(u);
        ArrayList<String> pihak = new ArrayList<>();
        pihak.add(m.optString("from"));
        for (String k : new String[]{"react", "votes"}) { JSONObject x = m.optJSONObject(k); if (x != null) for (Iterator<String> i = x.keys(); i.hasNext(); ) pihak.add(i.next()); }
        j.sertakan(pihak, r.users, r.chats);
        return r;
    }

    // ---------- reaksi ----------
    private static TLRPC.TL_reactionEmoji emoji(String e) {
        TLRPC.TL_reactionEmoji r = new TLRPC.TL_reactionEmoji();
        r.emoticon = e;
        return r;
    }

    private ArrayList<TLRPC.MessagePeerReaction> orang(JSONObject m) {
        ArrayList<TLRPC.MessagePeerReaction> r = new ArrayList<>();
        JSONObject a = m.optJSONObject("react");
        if (a != null) for (Iterator<String> i = a.keys(); i.hasNext(); ) {
            String e = i.next();
            TLRPC.TL_messagePeerReaction x = new TLRPC.TL_messagePeerReaction();
            x.peer_id = j.peer(e); x.reaction = emoji(rapi(a.optString(e))); x.date = (int) (m.optLong("ts") / 1000);
            r.add(x);
        }
        return r;
    }

    TLRPC.TL_messageReactions reaksi(JSONObject m) {
        TLRPC.TL_messageReactions r = new TLRPC.TL_messageReactions();
        r.can_see_list = true;
        LinkedHashMap<String, TLRPC.TL_reactionCount> n = new LinkedHashMap<>();
        long aku = j.no(j.aku);
        for (TLRPC.MessagePeerReaction x : orang(m)) {
            String e = ((TLRPC.TL_reactionEmoji) x.reaction).emoticon;
            TLRPC.TL_reactionCount c = n.get(e);
            if (c == null) { c = new TLRPC.TL_reactionCount(); c.reaction = emoji(e); n.put(e, c); }
            c.count++;
            if (x.peer_id.user_id == aku) { c.chosen = true; c.flags |= 1; }
            if (r.recent_reactions.size() < 3) r.recent_reactions.add(x);
        }
        r.results.addAll(n.values());
        if (!r.recent_reactions.isEmpty()) r.flags |= 2;
        return r;
    }

    TLRPC.Update kabarReaksi(JSONObject m) {
        TL_update.TL_updateMessageReactions u = new TL_update.TL_updateMessageReactions();
        u.peer = j.peer(j.chatDari(m)); u.msg_id = m.optInt("id"); u.reactions = reaksi(m);
        return u;
    }

    /** Gambar emoji bawaan, dibungkus sebagai stiker diam. */
    private TLRPC.Document gambar(String e) {
        TLRPC.TL_document d = new TLRPC.TL_document();
        d.id = j.no("emoji:" + e); d.access_hash = 1; d.dc_id = 1; d.mime_type = "image/webp";
        d.file_reference = (GAMBAR + e).getBytes(StandardCharsets.UTF_8);
        d.size = isi(e).length;
        TLRPC.TL_documentAttributeImageSize z = new TLRPC.TL_documentAttributeImageSize();
        z.w = z.h = 128;
        d.attributes.add(z);
        return d;
    }

    static byte[] isi(String e) {
        Bitmap b = Emoji.gambar(e);
        if (b == null) return new byte[0];
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Bitmap.createScaledBitmap(b, 128, 128, true).compress(Bitmap.CompressFormat.WEBP, 100, o);
        return o.toByteArray();
    }

    static TLRPC.TL_upload_file potong(byte[] b, long dari, int banyak) throws Exception {
        int n = (int) Math.max(0, Math.min(banyak, b.length - dari));
        TLRPC.TL_upload_file r = new TLRPC.TL_upload_file();
        r.type = new TLRPC.TL_storage_filePartial();
        r.bytes = new org.appakabar.tgnet.NativeByteBuffer(n);
        if (n > 0) r.bytes.writeBytes(java.util.Arrays.copyOfRange(b, (int) dari, (int) dari + n));
        r.bytes.rewind();
        return r;
    }

    // ---------- polling ----------
    private static TLRPC.TL_textWithEntities teks(String s) {
        TLRPC.TL_textWithEntities t = new TLRPC.TL_textWithEntities();
        t.text = s;
        return t;
    }

    TLRPC.TL_messageMediaPoll polling(JSONObject m) {
        TLRPC.TL_messageMediaPoll r = new TLRPC.TL_messageMediaPoll();
        JSONObject p;
        try { p = new JSONObject(m.optString("text")); } catch (Exception e) { return null; }
        TLRPC.TL_poll a = new TLRPC.TL_poll();
        a.id = j.no("poll:" + m.optInt("id"));
        a.question = teks(p.optString("q")); a.public_voters = true; a.multiple_choice = p.optBoolean("multi");
        a.creator = m.optString("from").equals(j.aku);
        JSONArray o = p.optJSONArray("opts");
        JSONObject v = m.optJSONObject("votes");
        TLRPC.TL_pollResults h = new TLRPC.TL_pollResults();
        for (int i = 0; o != null && i < o.length(); i++) {
            TLRPC.TL_pollAnswer x = new TLRPC.TL_pollAnswer();
            x.text = teks(o.optString(i)); x.option = new byte[]{(byte) i};
            a.answers.add(x);
            TLRPC.TL_pollAnswerVoters y = new TLRPC.TL_pollAnswerVoters();
            y.flags |= 4; // tanpa ini jumlah suara hilang saat pesan disimpan di HP
            y.option = x.option; y.recent_voters = new ArrayList<>(); // wajib ada: tanpa ini penyimpanan pesan di HP macet
            if (v != null) for (Iterator<String> k = v.keys(); k.hasNext(); ) {
                String e = k.next();
                JSONArray w = v.optJSONArray(e);
                for (int n = 0; w != null && n < w.length(); n++) if (w.optInt(n) == i) { y.voters++; if (e.equals(j.aku)) y.chosen = true; if (y.recent_voters.size() < 3) y.recent_voters.add(j.peer(e)); }
            }
            h.results.add(y);
        }
        if (v != null) for (Iterator<String> k = v.keys(); k.hasNext(); ) { TLRPC.Peer e = j.peer(k.next()); if (h.recent_voters.size() < 3) h.recent_voters.add(e); }
        h.total_voters = v == null ? 0 : v.length();
        h.flags |= 2 | 4 | (h.recent_voters.isEmpty() ? 0 : 8);
        r.poll = a; r.results = h;
        return r;
    }

    TLRPC.Update kabarPolling(JSONObject m) {
        TLRPC.TL_messageMediaPoll p = polling(m);
        TL_update.TL_updateMessagePoll u = new TL_update.TL_updateMessagePoll();
        u.poll_id = p.poll.id; u.poll = p.poll; u.results = p.results; u.flags |= 1;
        return u;
    }

    /** Polling baru dari layar buat polling: [jenis, isi]. */
    static String[] kiriman(TLRPC.TL_inputMediaPoll q) throws Exception {
        JSONArray o = new JSONArray();
        for (TLRPC.PollAnswer a : q.poll.answers) o.put(a.text.text);
        return new String[]{"poll", Jembatan.o("q", q.poll.question.text, "opts", o, "multi", q.poll.multiple_choice).toString()};
    }
}
