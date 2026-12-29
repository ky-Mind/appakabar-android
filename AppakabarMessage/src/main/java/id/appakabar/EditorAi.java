package id.appakabar;

import android.graphics.drawable.Drawable;
import android.text.TextUtils;

import org.appakabar.messenger.Emoji;
import org.appakabar.messenger.EmojiData;
import org.appakabar.tgnet.TLObject;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.tl.TL_aicompose;
import org.appakabar.tgnet.tl.TL_iv;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** Editor AI: terjemahkan, ganti gaya, perbaiki, dan tulis dari perintah. Semuanya dikerjakan server Appakabar. */
public final class EditorAi {
    private EditorAi() { }

    // ---------- gambar gaya: emoji bawaan yang disimpan sebagai nomor ----------
    private static final long DASAR = 0x41A1L << 32;
    private static ArrayList<String> semua;

    /** Semua emoji bawaan, berurutan seperti di papan ketik emoji. */
    public static synchronized ArrayList<String> emoji() {
        if (semua == null) {
            semua = new ArrayList<>();
            for (String[] k : EmojiData.dataColored) java.util.Collections.addAll(semua, k);
        }
        return semua;
    }
    private static String rapi(String e) { return e.replace("\uFE0F", ""); }
    public static long nomor(String e) {
        ArrayList<String> l = emoji();
        for (int i = 0; i < l.size(); i++) if (rapi(l.get(i)).equals(rapi(e))) return DASAR + i;
        return e.equals("✨") ? DASAR : nomor("✨");
    }
    /** Emoji dari nomornya; null bila nomor itu bukan emoji bawaan. */
    public static String emoji(Long n) {
        long i = n == null ? -1 : n - DASAR;
        return i < 0 || i >= emoji().size() ? null : emoji().get((int) i);
    }
    public static Drawable gambar(Long n) { return gambar(emoji(n)); }
    static Drawable gambar(String e) {
        if (e == null) return null;
        android.graphics.Bitmap b = Emoji.gambar(e);
        if (b == null) b = Emoji.gambar(rapi(e));
        return b != null ? new Gambar(b) : Emoji.getEmojiBigDrawable(e);
    }

    /** Emoji yang langsung utuh (tidak dimuat belakangan) dan selalu persegi di tengah tempatnya. */
    private static final class Gambar extends Drawable {
        private final android.graphics.Bitmap b;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();

        Gambar(android.graphics.Bitmap b) { this.b = b; }
        @Override public void draw(@androidx.annotation.NonNull android.graphics.Canvas c) {
            float s = Math.min(getBounds().width(), getBounds().height()) / 2f, x = getBounds().exactCenterX(), y = getBounds().exactCenterY();
            r.set(x - s, y - s, x + s, y + s);
            c.drawBitmap(b, null, r, p);
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return b.getWidth(); }
        @Override public int getIntrinsicHeight() { return b.getHeight(); }
    }

    // ---------- permintaan ----------
    static TLObject jawab(Jembatan j, TLObject q) throws Exception {
        if (q instanceof TL_aicompose.getTones) {
            JSONObject d = j.api("/api/ai/gaya", null);
            TL_aicompose.TL_tones r = new TL_aicompose.TL_tones();
            r.hash = d.toString().hashCode();
            if (r.hash == ((TL_aicompose.getTones) q).hash) return new TL_aicompose.TL_tonesNotModified();
            JSONArray a = d.getJSONArray("gaya");
            for (int i = 0; i < a.length(); i++) r.tones.add(gaya(a.getJSONObject(i)));
            a = d.getJSONArray("bawaan");
            for (int i = 0; i < a.length(); i++) {
                JSONObject g = a.getJSONObject(i);
                TL_aicompose.TL_aiComposeToneDefault t = new TL_aicompose.TL_aiComposeToneDefault();
                t.tone = g.getString("id"); t.title = g.getString("judul"); t.emoji_id = nomor(g.getString("emo"));
                r.tones.add(t);
            }
            return r;
        }
        if (q instanceof TL_aicompose.createTone) {
            TL_aicompose.createTone t = (TL_aicompose.createTone) q;
            return gaya(j.api("/api/ai/gaya", Jembatan.o("judul", t.title, "perintah", t.prompt, "emo", gambarTeks(t.emoji_id))));
        }
        if (q instanceof TL_aicompose.updateTone) {
            TL_aicompose.updateTone t = (TL_aicompose.updateTone) q;
            return gaya(j.api("/api/ai/gaya", Jembatan.o("id", (int) nomorGaya(t.tone), "judul", t.title, "perintah", t.prompt, "emo", gambarTeks(t.emoji_id))));
        }
        if (q instanceof TL_aicompose.deleteTone || q instanceof TL_aicompose.saveTone && ((TL_aicompose.saveTone) q).unsave) {
            j.api("/api/ai/gaya", Jembatan.o("hapus", (int) nomorGaya(q instanceof TL_aicompose.deleteTone ? ((TL_aicompose.deleteTone) q).tone : ((TL_aicompose.saveTone) q).tone)));
            return new TLRPC.TL_boolTrue();
        }
        if (q instanceof TL_aicompose.setChatStyle) return new TLRPC.TL_boolTrue(); // "selalu pakai di chat ini" disimpan di HP
        if (q instanceof TLRPC.TL_messages_composeMessageWithAI) {
            TLRPC.TL_messages_composeMessageWithAI a = (TLRPC.TL_messages_composeMessageWithAI) q;
            JSONObject v = tugas(a.proofread, a.translate_to_lang, a.tone, a.emojify, false);
            v.put("teks", Tebal.tulis(a.text.text, a.text.entities));
            TLRPC.TL_composedMessageWithAI r = new TLRPC.TL_composedMessageWithAI();
            r.result_text = new TLRPC.TL_textWithEntities();
            r.result_text.text = Tebal.urai(j.api("/api/ai", v, 60000).getString("hasil"), r.result_text.entities);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_composeRichMessageWithAI) {
            TLRPC.TL_messages_composeRichMessageWithAI a = (TLRPC.TL_messages_composeRichMessageWithAI) q;
            TL_iv.RichMessage asal = a.text == null ? null : j.kaya.utuh(a.text);
            JSONObject v = tugas(a.proofread, a.translate_to_lang, a.tone, a.emojify, asal == null);
            v.put("html", true);
            if (asal != null) v.put("teks", Kaya.html(asal));
            TLRPC.TL_composedRichMessageWithAI r = new TLRPC.TL_composedRichMessageWithAI();
            r.result = org.appakabar.ui.iv.RichEditorListView.dariHtml(j.api("/api/ai", v, 60000).getString("hasil"), asal);
            return r;
        }
        if (q instanceof TLRPC.TL_messages_translateRichMessage) {
            TLRPC.TL_messages_translateRichMessage a = (TLRPC.TL_messages_translateRichMessage) q;
            TLRPC.TL_messages_translatedRichMessage r = new TLRPC.TL_messages_translatedRichMessage();
            for (int id : a.id) {
                TL_iv.RichMessage asal = j.kaya.baca(pesan(j, id).optString("kaya"));
                JSONObject v = tugas(false, a.to_lang, null, false, false);
                v.put("html", true).put("teks", Kaya.html(asal));
                r.result.add(org.appakabar.ui.iv.RichEditorListView.dariHtml(j.api("/api/ai", v, 60000).getString("hasil"), asal));
            }
            return r;
        }
        if (q instanceof TLRPC.TL_messages_translateText) {
            TLRPC.TL_messages_translateText a = (TLRPC.TL_messages_translateText) q;
            ArrayList<String> teks = new ArrayList<>();
            for (int id : a.id) teks.add(pesan(j, id).optString("text"));
            for (TLRPC.TL_textWithEntities t : a.text) teks.add(Tebal.tulis(t.text, t.entities));
            TLRPC.TL_messages_translateResult r = new TLRPC.TL_messages_translateResult();
            for (String t : teks) {
                TLRPC.TL_textWithEntities h = new TLRPC.TL_textWithEntities();
                h.text = Tebal.urai(j.api("/api/ai", tugas(false, a.to_lang, null, false, false).put("teks", t), 60000).getString("hasil"), h.entities);
                r.result.add(h);
            }
            return r;
        }
        return null;
    }

    private static JSONObject pesan(Jembatan j, int id) throws Exception {
        JSONObject m = j.pesan(id);
        if (m == null) throw new Jembatan.Gagal(404, "Pesan ini sudah tidak ada");
        return m;
    }

    /** Sebab kegagalan untuk ditampilkan: kalimat dari server, atau tulisan umum bila hanya kode. */
    public static String sebab(TLRPC.TL_error e, String umum) {
        if (e == null || e.text == null) return umum;
        if (e.text.equals("AICOMPOSE_FLOOD_PREMIUM")) return "Jatah Editor AI hari ini sudah habis. Premium mendapat 10 kali lebih banyak.";
        return e.text.indexOf(' ') > 0 ? e.text : umum;
    }

    private static String gambarTeks(long n) { String e = emoji(n); return e == null ? "✨" : e; }
    private static long nomorGaya(TL_aicompose.InputAiComposeTone t) throws Exception {
        if (t instanceof TL_aicompose.inputAiComposeToneID) return ((TL_aicompose.inputAiComposeToneID) t).id;
        throw new Jembatan.Gagal(400, "Gaya bawaan tidak bisa diubah");
    }

    private static TL_aicompose.TL_aiComposeTone gaya(JSONObject g) throws Exception {
        TL_aicompose.TL_aiComposeTone t = new TL_aicompose.TL_aiComposeTone();
        t.id = g.getInt("id"); t.access_hash = 1; t.slug = ""; t.creator = true;
        t.title = g.getString("judul"); t.prompt = g.getString("perintah"); t.emoji_id = nomor(g.optString("emo", "✨"));
        t.flags = 1 | 2 | 16;
        return t;
    }

    private static JSONObject tugas(boolean perbaiki, String bahasa, TL_aicompose.InputAiComposeTone gaya, boolean emoji, boolean tulis) throws Exception {
        JSONObject v = Jembatan.o("emoji", emoji, "mode", tulis ? "tulis" : perbaiki ? "perbaiki" : !TextUtils.isEmpty(bahasa) ? "terjemah" : "gaya");
        if (!TextUtils.isEmpty(bahasa)) v.put("bahasa", bahasa.replace('_', '-'));
        if (gaya instanceof TL_aicompose.inputAiComposeToneID) v.put("gaya", (int) ((TL_aicompose.inputAiComposeToneID) gaya).id);
        else if (gaya instanceof TL_aicompose.inputAiComposeToneDefault && !TextUtils.isEmpty(((TL_aicompose.inputAiComposeToneDefault) gaya).tone)) v.put("gaya", ((TL_aicompose.inputAiComposeToneDefault) gaya).tone);
        else if (gaya instanceof TL_aicompose.inputAiComposeToneSingleUse) v.put("perintah", ((TL_aicompose.inputAiComposeToneSingleUse) gaya).custom_prompt);
        return v;
    }
}
