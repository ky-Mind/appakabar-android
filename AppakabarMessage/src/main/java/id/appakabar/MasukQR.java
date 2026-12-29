package id.appakabar;

import android.net.Uri;

import org.json.JSONObject;
import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.messenger.Utilities;
import org.appakabar.ui.ActionBar.AlertDialog;
import org.appakabar.ui.ActionBar.BaseFragment;
import org.appakabar.ui.Components.BulletinFactory;
import org.appakabar.ui.SessionsActivity;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masuk di web lewat kode QR: aplikasi memindai kodenya, menampilkan perangkat yang meminta, lalu pengguna menyetujui.
 * Hanya dipanggil dari pemindai kamera. Tautan yang diketuk di chat sengaja tidak pernah sampai ke sini,
 * supaya orang lain tidak bisa meminta persetujuan dengan mengirim tautan.
 */
public final class MasukQR {
    private static final Pattern POLA = Pattern.compile("^/qr/([0-9a-f]{24})$");

    private static String id(Jembatan j, String teks) {
        try {
            Uri u = Uri.parse(teks.trim());
            String h = u.getHost();
            if (h == null || !h.equals(Uri.parse(Aksi.SITUS).getHost()) && !h.equals(Uri.parse(j.alamat()).getHost())) return null;
            Matcher m = POLA.matcher(u.getPath() == null ? "" : u.getPath());
            return m.find() ? m.group(1) : null;
        } catch (Exception e) { return null; }
    }

    /** Teks ini kode untuk masuk di komputer, bukan profil atau undangan. */
    public static boolean kodeMasuk(BaseFragment f, String teks) { return id(Jembatan.get(f.getCurrentAccount()), teks) != null; }

    /** true bila teks adalah kode QR masuk; dialog persetujuannya ditampilkan di layar f. */
    public static boolean coba(BaseFragment f, String teks, Runnable ulang) {
        Jembatan j = Jembatan.get(f.getCurrentAccount());
        String id = id(j, teks);
        if (id == null) return false;
        kirim(j, f, ulang, "/api/qr/info", d -> {
            String kota = d.optString("kota"), model = d.optString("model");
            String siapa = kota.isEmpty() ? model : LocaleController.formatString(R.string.MasukQrDekat, model, kota);
            new AlertDialog.Builder(f.getParentActivity(), f.getResourceProvider())
                .setTitle(LocaleController.getString(R.string.MasukQrJudul))
                .setMessage(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.MasukQrIsi, siapa.replace("*", ""), j.aku)))
                .setPositiveButton(LocaleController.getString(R.string.MasukQrSetuju), (x, w) -> kirim(j, f, ulang, "/api/qr/ok", r -> {
                    BulletinFactory.of(f).createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.MasukQrBeres)).show();
                    // browser mengambil sesinya dalam 2 detik; sesudah itu perangkatnya ada di daftar
                    if (f instanceof SessionsActivity) AndroidUtilities.runOnUIThread(((SessionsActivity) f)::muatUlang, 4000);
                }, "id", id))
                .setNegativeButton(LocaleController.getString(R.string.MasukQrTolak), (x, w) -> kirim(j, f, null, "/api/qr/ok", r -> {}, "id", id, "tolak", true))
                .show();
        }, "id", id);
        return true;
    }

    /** Kode yang dipindai bukan kode masuk maupun profil Appakabar. */
    public static void tidakCocok(BaseFragment f, boolean masuk, Runnable ulang) { peringatan(f, R.string.QrTidakCocokJudul, masuk ? R.string.QrTidakCocokMasuk : R.string.QrTidakCocokKontak, ulang); }

    /** Kodenya benar, tetapi dipindai di pemindai yang salah. */
    public static void salahTempat(BaseFragment f, boolean kodeMasuk, Runnable buka) {
        peringatan(f, kodeMasuk ? R.string.QrIniMasukJudul : R.string.QrIniProfilJudul, kodeMasuk ? R.string.QrIniMasuk : R.string.QrIniProfil, kodeMasuk ? R.string.QrBukaPerangkat : R.string.Open, buka);
    }

    private static void peringatan(BaseFragment f, int judul, int isi, Runnable ulang) { peringatan(f, judul, isi, R.string.QrPindaiLagi, ulang); }

    private static void peringatan(BaseFragment f, int judul, int isi, int tombol, Runnable aksi) {
        if (f.getParentActivity() == null) return;
        new AlertDialog.Builder(f.getParentActivity(), f.getResourceProvider())
            .setTitle(LocaleController.getString(judul))
            .setMessage(LocaleController.getString(isi))
            .setPositiveButton(LocaleController.getString(tombol), (x, w) -> aksi.run())
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show();
    }

    private interface Hasil { void terima(JSONObject r); }

    private static void kirim(Jembatan j, BaseFragment f, Runnable ulang, String jalur, Hasil h, Object... isi) {
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null;
            String galat = null;
            boolean basi = false;
            try { r = j.api(jalur, Jembatan.o(isi)); }
            catch (Jembatan.Gagal e) { basi = e.kode == 410; galat = LocaleController.getString(basi ? R.string.MasukQrBasi : R.string.MasukTakTerhubung); }
            catch (Exception e) { galat = LocaleController.getString(R.string.MasukTakTerhubung); }
            final JSONObject hasil = r;
            final String g = galat;
            final boolean kedaluwarsa = basi;
            AndroidUtilities.runOnUIThread(() -> {
                if (f.getParentActivity() == null || f.isFinished) return;
                if (kedaluwarsa && ulang == null) return; // menolak kode yang sudah hangus: tidak ada yang perlu dikabarkan
                if (kedaluwarsa) peringatan(f, R.string.MasukQrBasiJudul, R.string.MasukQrBasi, ulang);
                else if (g != null) BulletinFactory.of(f).createErrorBulletin(g).show();
                else h.terima(hasil);
            });
        });
    }
}
