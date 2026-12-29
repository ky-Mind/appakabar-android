/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;

import org.json.JSONObject;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.tgnet.NativeByteBuffer;
import org.appakabar.tgnet.TLRPC;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

/** Media: Appakabar menyebut berkas dengan nama, Appakabar dengan nomor. Nama aslinya dititipkan di file_reference. */
final class Berkas {
    interface Server { String alamat(); String token(); }

    private static final class Ukuran { int w, h; long besar; double lama; }

    private final SQLiteDatabase db;
    private final Server server;
    private final HashMap<String, Ukuran> ingat = new HashMap<>();
    private final File unggahan;

    Berkas(SQLiteDatabase db, Server server, int akun) {
        this.db = db;
        this.server = server;
        db.execSQL("CREATE TABLE IF NOT EXISTS media(nama TEXT PRIMARY KEY, w INTEGER, h INTEGER, besar INTEGER, lama REAL)");
        unggahan = new File(ApplicationLoader.applicationContext.getCacheDir(), "unggah" + akun);
    }

    private String url(String nama) throws IOException {
        return server.alamat() + "/media/" + URLEncoder.encode(nama, "UTF-8") + "?t=" + URLEncoder.encode(server.token(), "UTF-8");
    }

    // ---------- unduh ----------
    /** Potongan berkas; total[0] diisi besar seluruh berkas. */
    private byte[] potong(String nama, long dari, int banyak, long[] total) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url(nama)).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("Range", "bytes=" + dari + "-" + (dari + banyak - 1));
            int kode = c.getResponseCode();
            if (kode == 416) return new byte[0];
            if (kode == 404) throw new IOException("LOCATION_INVALID");
            if (kode != 206 && !(kode == 200 && dari == 0)) throw new IOException("HTTP " + kode);
            if (total != null) {
                String r = c.getHeaderField("Content-Range");
                total[0] = r != null && r.contains("/") ? Long.parseLong(r.substring(r.indexOf('/') + 1).trim()) : c.getContentLength();
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream(banyak);
            InputStream in = c.getInputStream();
            byte[] b = new byte[16384];
            int n;
            while (o.size() < banyak && (n = in.read(b, 0, Math.min(b.length, banyak - o.size()))) > 0) o.write(b, 0, n);
            return o.toByteArray();
        } finally { c.disconnect(); }
    }

    TLRPC.TL_upload_file ambil(String nama, long dari, int banyak) throws Exception {
        byte[] b = potong(nama, dari, banyak, null);
        TLRPC.TL_upload_file r = new TLRPC.TL_upload_file();
        r.type = new TLRPC.TL_storage_filePartial();
        r.bytes = new NativeByteBuffer(b.length);
        r.bytes.writeBytes(b);
        r.bytes.rewind();
        return r;
    }

    static String nama(byte[] ref) { return ref == null || ref.length == 0 ? null : new String(ref, StandardCharsets.UTF_8); }

    // ---------- ukuran ----------
    /** Server tidak menyimpan ukuran gambar atau video, jadi awal berkasnya diintip sekali lalu diingat. */
    private Ukuran ukuran(String nama, String jenis, boolean bolehJaringan) {
        synchronized (ingat) {
            Ukuran u = ingat.get(nama);
            if (u != null) return u;
        }
        try (Cursor c = db.rawQuery("SELECT w,h,besar,lama FROM media WHERE nama=?", new String[]{nama})) {
            if (c.moveToNext()) {
                Ukuran u = new Ukuran();
                u.w = c.getInt(0); u.h = c.getInt(1); u.besar = c.getLong(2); u.lama = c.getDouble(3);
                synchronized (ingat) { ingat.put(nama, u); }
                return u;
            }
        }
        Ukuran u = new Ukuran();
        u.w = u.h = jenis.equals("sticker") ? 512 : 800;
        if (!bolehJaringan) return u;
        try {
            boolean gambar = jenis.equals("img") || jenis.equals("sticker");
            long[] total = new long[1];
            byte[] b = potong(nama, 0, gambar ? 131072 : 16, total);
            u.besar = total[0];
            if (gambar) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(b, 0, b.length, o);
                if (o.outWidth > 0) { u.w = o.outWidth; u.h = o.outHeight; }
            } else if (jenis.equals("video")) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(url(nama), new HashMap<>());
                    int w = angka(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)), h = angka(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                    boolean putar = angka(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)) % 180 != 0;
                    if (w > 0 && h > 0) { u.w = putar ? h : w; u.h = putar ? w : h; }
                    u.lama = angka(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) / 1000.0;
                } finally { r.release(); }
            }
            ContentValues v = new ContentValues();
            v.put("nama", nama); v.put("w", u.w); v.put("h", u.h); v.put("besar", u.besar); v.put("lama", u.lama);
            db.insertWithOnConflict("media", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            synchronized (ingat) { ingat.put(nama, u); }
        } catch (Exception e) { FileLog.e(e); }
        return u;
    }

    private static int angka(String s) { try { return s == null ? 0 : (int) Double.parseDouble(s); } catch (Exception e) { return 0; } }

    /** Diintip lebih dulu, di luar kunci sinkron. */
    void siapkan(JSONObject m) {
        String k = m.optString("kind"), t = m.optString("text");
        if (adaMedia(k) && !t.isEmpty()) ukuran(t.split("\\|")[0], k, true);
    }

    static boolean adaMedia(String jenis) {
        switch (jenis) { case "img": case "video": case "audio": case "file": case "music": case "sticker": return true; default: return false; }
    }

    // ---------- pesan Appakabar -> media Appakabar ----------
    /** Mengembalikan media; keterangannya ditaruh di ket[0]. */
    TLRPC.MessageMedia media(JSONObject m, long nomor, boolean bolehJaringan, String[] ket) {
        String jenis = m.optString("kind"), t = m.optString("text");
        ket[0] = "";
        if (t.isEmpty()) return null; // sekali lihat yang sudah dibuka
        String[] a = t.split("\\|", -1);
        String nama = a[0];
        Ukuran u = ukuran(nama, jenis, bolehJaringan);
        int tgl = (int) (m.optLong("ts") / 1000);
        if (jenis.equals("img")) {
            ket[0] = t.substring(Math.min(t.length(), nama.length() + 1));
            TLRPC.TL_messageMediaPhoto r = new TLRPC.TL_messageMediaPhoto();
            r.photo = foto(nama, nomor, tgl, u.w, u.h, (int) u.besar);
            r.flags |= 1;
            return r;
        }
        TLRPC.TL_document d = new TLRPC.TL_document();
        d.id = nomor; d.access_hash = 1; d.file_reference = nama.getBytes(StandardCharsets.UTF_8);
        d.date = tgl; d.dc_id = 1; d.size = u.besar; d.mime_type = mime(nama);
        switch (jenis) {
            case "video": {
                ket[0] = t.substring(Math.min(t.length(), nama.length() + 1));
                TLRPC.TL_documentAttributeVideo v = new TLRPC.TL_documentAttributeVideo();
                v.w = u.w; v.h = u.h; v.duration = u.lama; v.supports_streaming = true; v.round_message = m.optBoolean("bulat");
                d.attributes.add(v);
                break;
            }
            case "audio": case "music": {
                TLRPC.TL_documentAttributeAudio v = new TLRPC.TL_documentAttributeAudio();
                v.voice = jenis.equals("audio");
                v.duration = angka(a.length > 1 ? a[a.length - 1] : "0");
                if (!v.voice && a.length > 2) { v.title = a[1]; v.flags |= 1; }
                if (v.voice) d.mime_type = "audio/ogg";
                d.attributes.add(v);
                if (!v.voice && a.length > 1) namai(d, a[1]);
                break;
            }
            case "sticker": {
                TLRPC.TL_documentAttributeSticker s = new TLRPC.TL_documentAttributeSticker();
                s.alt = ""; s.stickerset = new TLRPC.TL_inputStickerSetEmpty();
                d.attributes.add(s);
                TLRPC.TL_documentAttributeImageSize z = new TLRPC.TL_documentAttributeImageSize();
                z.w = u.w; z.h = u.h;
                d.attributes.add(z);
                break;
            }
            default: namai(d, a.length > 1 ? a[1] : nama);
        }
        TLRPC.TL_messageMediaDocument r = new TLRPC.TL_messageMediaDocument();
        r.document = d;
        r.flags |= 1;
        return r;
    }

    /** Pesan sekali lihat yang isinya sudah tidak ada. */
    static TLRPC.MessageMedia kedaluwarsa(JSONObject m) {
        String jenis = m.optString("kind");
        if (jenis.equals("img")) {
            TLRPC.TL_messageMediaPhoto r = new TLRPC.TL_messageMediaPhoto();
            r.photo = new TLRPC.TL_photoEmpty();
            return r;
        }
        TLRPC.TL_messageMediaDocument r = new TLRPC.TL_messageMediaDocument();
        r.document = new TLRPC.TL_documentEmpty();
        r.voice = jenis.equals("audio");
        r.round = m.optBoolean("bulat");
        r.video = jenis.equals("video") && !r.round;
        return r;
    }

    private static void namai(TLRPC.TL_document d, String nama) {
        TLRPC.TL_documentAttributeFilename f = new TLRPC.TL_documentAttributeFilename();
        f.file_name = nama;
        d.attributes.add(f);
    }

    static TLRPC.TL_photo foto(String nama, long nomor, int tgl, int w, int h, int besar) {
        TLRPC.TL_photo p = new TLRPC.TL_photo();
        p.id = nomor; p.access_hash = 1; p.file_reference = nama.getBytes(StandardCharsets.UTF_8); p.date = tgl; p.dc_id = 1;
        TLRPC.TL_photoSize s = new TLRPC.TL_photoSize();
        s.type = "y"; s.w = w; s.h = h; s.size = besar;
        s.location = lokasi(nomor, 'y');
        p.sizes.add(s);
        return p;
    }

    private static TLRPC.FileLocation lokasi(long nomor, int jenis) {
        TLRPC.FileLocation l = new TLRPC.TL_fileLocationToBeDeprecated();
        l.volume_id = -nomor;
        l.local_id = jenis;
        return l;
    }

    static TLRPC.UserProfilePhoto profil(long nomor) {
        TLRPC.TL_userProfilePhoto p = new TLRPC.TL_userProfilePhoto();
        p.photo_id = nomor; p.dc_id = 1; p.photo_small = lokasi(nomor, 'a'); p.photo_big = lokasi(nomor, 'c');
        return p;
    }

    static TLRPC.Photo fotoProfil(long nomor, int tgl) {
        TLRPC.TL_photo p = new TLRPC.TL_photo();
        p.id = nomor; p.access_hash = 1; p.file_reference = new byte[0]; p.date = tgl; p.dc_id = 1;
        for (char j : new char[]{'a', 'c'}) {
            TLRPC.TL_photoSize s = new TLRPC.TL_photoSize();
            s.type = String.valueOf(j); s.w = s.h = j == 'a' ? 160 : 640; s.location = lokasi(nomor, j);
            p.sizes.add(s);
        }
        return p;
    }

    static TLRPC.ChatPhoto profilGrup(long nomor) {
        TLRPC.TL_chatPhoto p = new TLRPC.TL_chatPhoto();
        p.photo_id = nomor; p.dc_id = 1; p.photo_small = lokasi(nomor, 'a'); p.photo_big = lokasi(nomor, 'c');
        return p;
    }

    private static String mime(String nama) {
        String e = nama.substring(nama.lastIndexOf('.') + 1);
        switch (e) {
            case "jpg": return "image/jpeg";
            case "png": case "webp": case "gif": return "image/" + e;
            case "mp4": case "webm": return "video/" + e;
            case "mov": return "video/quicktime";
            case "3gp": return "video/3gpp";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "ogg": case "opus": return "audio/ogg";
            case "wav": case "aac": case "flac": return "audio/" + e;
            case "pdf": case "zip": return "application/" + e;
            case "txt": return "text/plain";
            case "csv": return "text/csv";
            case "apk": return "application/vnd.android.package-archive";
            default: return "application/octet-stream";
        }
    }

    // ---------- unggah ----------
    void bagian(long id, int ke, NativeByteBuffer isi) throws IOException {
        unggahan.mkdirs();
        isi.rewind();
        byte[] b = new byte[isi.limit()];
        isi.buffer.get(b);
        try (OutputStream o = new FileOutputStream(new File(unggahan, id + "." + ke))) { o.write(b); }
    }

    /** Potongan disambung menjadi satu kiriman ke server; hasilnya nama berkas di server. */
    String unggah(TLRPC.InputFile f, String nama, String mime) throws Exception {
        File[] bagian = new File[f.parts];
        long besar = 0;
        for (int i = 0; i < f.parts; i++) {
            bagian[i] = new File(unggahan, f.id + "." + i);
            if (!bagian[i].exists()) throw new IOException("FILE_PART_" + i + "_MISSING");
            besar += bagian[i].length();
        }
        HttpURLConnection c = (HttpURLConnection) new URL(server.alamat() + "/api/upload").openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(120000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + server.token());
            c.setRequestProperty("Content-Type", mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
            if (nama != null && !nama.isEmpty()) c.setRequestProperty("X-Filename", URLEncoder.encode(nama, "UTF-8").replace("+", "%20"));
            c.setFixedLengthStreamingMode(besar);
            byte[] b = new byte[32768];
            int n;
            try (OutputStream o = c.getOutputStream()) {
                for (File x : bagian) try (InputStream in = new FileInputStream(x)) { while ((n = in.read(b)) > 0) o.write(b, 0, n); }
            }
            boolean gagal = c.getResponseCode() >= 400;
            InputStream in = gagal ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            while (in != null && (n = in.read(b)) > 0) o.write(b, 0, n);
            JSONObject r = new JSONObject(o.toString("UTF-8"));
            if (gagal) throw new IOException(r.optString("error", "UPLOAD"));
            for (File x : bagian) x.delete();
            return r.getString("name");
        } finally { c.disconnect(); }
    }

    /** Kiriman Appakabar -> {jenis, isi} Appakabar, tanpa keterangan. */
    String[] kiriman(TLRPC.InputMedia q) throws Exception {
        if (q instanceof TLRPC.TL_inputMediaUploadedPhoto) return new String[]{"img", unggah(q.file, "foto.jpg", "image/jpeg")};
        if (q instanceof TLRPC.TL_inputMediaPhoto) return new String[]{"img", nama(((TLRPC.TL_inputMediaPhoto) q).id.file_reference)};
        if (q instanceof TLRPC.TL_inputMediaPoll) return Reaksi.kiriman((TLRPC.TL_inputMediaPoll) q);
        if (!(q instanceof TLRPC.TL_inputMediaUploadedDocument)) return null;
        String berkas = q.file.name, jenis = "file", judul = "";
        int lama = 0;
        for (TLRPC.DocumentAttribute a : q.attributes) {
            if (a instanceof TLRPC.TL_documentAttributeFilename) berkas = a.file_name;
            else if (a instanceof TLRPC.TL_documentAttributeVideo) jenis = a.round_message ? "bulat" : "video";
            else if (a instanceof TLRPC.TL_documentAttributeSticker) jenis = "sticker";
            else if (a instanceof TLRPC.TL_documentAttributeAudio) { jenis = a.voice ? "audio" : "music"; lama = (int) Math.round(a.duration); judul = a.title == null ? "" : a.title; }
        }
        if (q.force_file) jenis = "file";
        berkas = (berkas == null || berkas.isEmpty() ? "berkas" : berkas).replace('|', ' ');
        long besar = 0;
        for (int i = 0; i < q.file.parts; i++) besar += new File(unggahan, q.file.id + "." + i).length();
        String n = unggah(q.file, jenis.equals("audio") ? "suara.ogg" : berkas, q.mime_type);
        switch (jenis) {
            case "audio": return new String[]{jenis, n + "|" + lama};
            case "music": return new String[]{jenis, n + "|" + (judul.isEmpty() ? berkas : judul.replace('|', ' ')) + "|" + lama};
            case "file": return new String[]{jenis, n + "|" + berkas + "|" + besar};
            default: return new String[]{jenis, n};
        }
    }
}
