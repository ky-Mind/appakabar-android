package id.appakabar;

import android.text.TextUtils;
import android.util.Base64;

import org.appakabar.messenger.FileLog;
import org.appakabar.tgnet.SerializedData;
import org.appakabar.tgnet.TLRPC;
import org.appakabar.tgnet.tl.TL_iv;
import org.appakabar.ui.iv.BlockRow;
import org.appakabar.ui.iv.RichEditorListView;
import org.appakabar.ui.iv.RichHtml;
import org.appakabar.ui.iv.RichMessageConvert;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pesan berformat kaya: judul, tabel, daftar, dan media di dalam satu pesan. Nomor foto dan orang sama di semua perangkat, jadi isinya dikirim utuh. */
final class Kaya {
    private static final Pattern SUMBER = Pattern.compile("src=\"(-?\\d+)\"");
    private final Jembatan j;
    /** Media yang pernah lewat, supaya bisa disusun kembali dari nomornya. */
    private final HashMap<Long, TLRPC.Document> dokumen = new HashMap<>();

    Kaya(Jembatan j) { this.j = j; }

    void ingat(TLRPC.Document d) { if (d != null) synchronized (dokumen) { dokumen.put(d.id, d); } }

    /** Isian kiriman diubah lagi menjadi pesan utuh lengkap dengan medianya. */
    TL_iv.RichMessage utuh(TL_iv.TL_inputRichMessage q) throws Exception {
        TL_iv.RichMessage r = new TL_iv.RichMessage();
        r.rtl = q.rtl;
        for (TL_iv.PageBlock b : q.blocks) r.blocks.add(peta(b));
        for (TLRPC.InputPhoto p : q.photos) {
            String n = Berkas.nama(p.file_reference);
            if (!TextUtils.isEmpty(n)) r.photos.add(j.berkas.media(Jembatan.o("kind", "img", "text", n, "ts", System.currentTimeMillis()), j.no("m:" + n), true, new String[1]).photo);
        }
        for (TLRPC.InputDocument d : q.documents) {
            TLRPC.Document x;
            synchronized (dokumen) { x = dokumen.get(d.id); }
            if (x == null) throw new Jembatan.Gagal(400, "Lampirkan ulang berkasnya");
            r.documents.add(x);
        }
        return r;
    }

    private static TL_iv.PageBlock peta(TL_iv.PageBlock b) {
        if (!(b instanceof TL_iv.inputPageBlockMap)) return b;
        TL_iv.inputPageBlockMap a = (TL_iv.inputPageBlockMap) b;
        TL_iv.pageBlockMap m = new TL_iv.pageBlockMap();
        m.zoom = a.zoom; m.w = a.w; m.h = a.h; m.caption = a.caption;
        if (a.geo instanceof TLRPC.TL_inputGeoPoint) { m.geo = new TLRPC.TL_geoPoint(); m.geo.lat = a.geo.lat; m.geo._long = a.geo._long; }
        else m.geo = new TLRPC.TL_geoPointEmpty();
        return m;
    }

    /** Ditambahkan ke isi /api/send atau /api/edit: isi asli, HTML untuk web, nama berkas, dan teks biasa untuk versi lama. */
    void isi(JSONObject v, TL_iv.TL_inputRichMessage q) throws Exception {
        TL_iv.RichMessage r = utuh(q);
        String h = html(r), t = RichMessageConvert.toCharSequence(r).toString().trim();
        if (t.isEmpty()) t = "Pesan berformat kaya";
        SerializedData s = new SerializedData();
        r.serializeToStream(s);
        v.put("kaya", Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP));
        s.cleanup();
        v.put("text", t.length() > 4000 ? t.substring(0, 4000) : t);
        HashMap<String, String> nama = new HashMap<>();
        JSONArray berkas = new JSONArray();
        for (TLRPC.Photo p : r.photos) nama.put("" + p.id, Berkas.nama(p.file_reference));
        for (TLRPC.Document d : r.documents) nama.put("" + d.id, Berkas.nama(d.file_reference));
        for (String n : nama.values()) berkas.put(n);
        Matcher m = SUMBER.matcher(h);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement("src=\"" + (nama.containsKey(m.group(1)) ? nama.get(m.group(1)) : "") + "\""));
        m.appendTail(b);
        if (b.length() <= 150000) v.put("html", b.toString());
        v.put("berkas", berkas);
    }

    static String html(TL_iv.RichMessage r) {
        HashMap<Long, TL_iv.RichText> penulis = new HashMap<>();
        List<BlockRow> l = RichEditorListView.flattenForCopy(r, penulis);
        return l.isEmpty() ? "" : RichHtml.serialize(l, 0, l.size() - 1, 0, Integer.MAX_VALUE, penulis);
    }

    /** Isi dari server; null bila rusak, supaya pesannya tampil sebagai teks biasa. */
    TL_iv.RichMessage baca(String kaya) {
        if (TextUtils.isEmpty(kaya)) return null;
        SerializedData s = null;
        try {
            s = new SerializedData(Base64.decode(kaya, Base64.DEFAULT));
            TL_iv.RichMessage r = TL_iv.RichMessage.TLdeserialize(s, s.readInt32(true), true);
            if (r == null || r.blocks.isEmpty()) return null;
            // media harus benar-benar milik nomornya, supaya kiriman orang lain tidak bisa menimpa gambar di HP ini
            ArrayList<TLRPC.Photo> foto = new ArrayList<>();
            for (TLRPC.Photo p : r.photos) if (p != null && p.id == j.no("m:" + nama(p.file_reference))) foto.add(Berkas.foto(nama(p.file_reference), p.id, p.date, lebar(p, true), lebar(p, false), p.sizes.isEmpty() ? 0 : p.sizes.get(0).size));
            r.photos = foto;
            for (int i = r.documents.size() - 1; i >= 0; i--) {
                TLRPC.Document d = r.documents.get(i);
                if (d == null || d.id != j.no("m:" + nama(d.file_reference))) { r.documents.remove(i); continue; }
                d.thumbs.clear(); d.video_thumbs.clear(); d.dc_id = 1; d.localPath = null;
                ingat(d);
            }
            return r;
        } catch (Throwable e) { FileLog.e(e); return null; }
        finally { if (s != null) s.cleanup(); }
    }

    private static int lebar(TLRPC.Photo p, boolean w) { return p.sizes.isEmpty() ? 800 : Math.max(1, Math.min(10000, w ? p.sizes.get(0).w : p.sizes.get(0).h)); }
    private static String nama(byte[] b) { return b == null ? "" : new String(b, StandardCharsets.UTF_8); }
}
