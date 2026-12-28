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

    /** true bila teks adalah kode QR masuk; dialog persetujuannya ditampilkan di layar f. */
    public static boolean coba(BaseFragment f, String teks) {
        Jembatan j = Jembatan.get(f.getCurrentAccount());
        String id = id(j, teks);
        if (id == null) return false;
        kirim(j, f, "/api/qr/info", d -> {
            String kota = d.optString("kota"), model = d.optString("model");
            String siapa = kota.isEmpty() ? model : LocaleController.formatString(R.string.MasukQrDekat, model, kota);
            new AlertDialog.Builder(f.getParentActivity(), f.getResourceProvider())
                .setTitle(LocaleController.getString(R.string.MasukQrJudul))
                .setMessage(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.MasukQrIsi, siapa.replace("*", ""), j.aku)))
                .setPositiveButton(LocaleController.getString(R.string.MasukQrSetuju), (x, w) -> kirim(j, f, "/api/qr/ok", r -> {
                    BulletinFactory.of(f).createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.MasukQrBeres)).show();
                    // browser mengambil sesinya dalam 2 detik; sesudah itu perangkatnya ada di daftar
                    if (f instanceof SessionsActivity) AndroidUtilities.runOnUIThread(((SessionsActivity) f)::muatUlang, 4000);
                }, "id", id))
                .setNegativeButton(LocaleController.getString(R.string.MasukQrTolak), (x, w) -> kirim(j, f, "/api/qr/ok", r -> {}, "id", id, "tolak", true))
                .show();
        }, "id", id);
        return true;
    }

    private interface Hasil { void terima(JSONObject r); }

    private static void kirim(Jembatan j, BaseFragment f, String jalur, Hasil h, Object... isi) {
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null;
            String galat = null;
            try { r = j.api(jalur, Jembatan.o(isi)); }
            catch (Jembatan.Gagal e) { galat = e.kode == 410 ? LocaleController.getString(R.string.MasukQrBasi) : null; if (galat == null) galat = LocaleController.getString(R.string.MasukTakTerhubung); }
            catch (Exception e) { galat = LocaleController.getString(R.string.MasukTakTerhubung); }
            final JSONObject hasil = r;
            final String g = galat;
            AndroidUtilities.runOnUIThread(() -> {
                if (f.getParentActivity() == null || f.isFinished) return;
                if (g != null) BulletinFactory.of(f).createErrorBulletin(g).show();
                else h.terima(hasil);
            });
        });
    }
}
