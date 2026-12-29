package id.appakabar;

import android.app.ActivityManager;
import android.content.Context;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLoader;
import org.appakabar.messenger.ImageLoader;
import org.appakabar.messenger.UserConfig;
import org.appakabar.messenger.Utilities;

import java.io.File;

/** Akun yang dihapus permanen oleh admin tidak meninggalkan data di HP ini. */
final class Hapus {
    private static final int[] FOLDER = {FileLoader.MEDIA_DIR_CACHE, FileLoader.MEDIA_DIR_IMAGE, FileLoader.MEDIA_DIR_AUDIO, FileLoader.MEDIA_DIR_VIDEO, FileLoader.MEDIA_DIR_DOCUMENT, FileLoader.MEDIA_DIR_FILES, FileLoader.MEDIA_DIR_STORIES};

    static void jejak(int akun) {
        // menunggu akunnya keluar dan layar berpindah ke akun lain bila ada
        AndroidUtilities.runOnUIThread(() -> {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) if (a != akun && UserConfig.getInstance(a).isClientActivated()) {
                ImageLoader.getInstance().clearMemory();
                Utilities.globalQueue.postRunnable(Hapus::berkas); // berkas akun lain diunduh lagi saat dibuka
                return;
            }
            // tidak ada akun lain: aplikasi kembali seperti baru dipasang
            ActivityManager m = (ActivityManager) ApplicationLoader.applicationContext.getSystemService(Context.ACTIVITY_SERVICE);
            if (m == null || !m.clearApplicationUserData()) Utilities.globalQueue.postRunnable(Hapus::berkas);
        }, 2500);
    }

    private static void berkas() {
        for (int f : FOLDER) {
            File d = FileLoader.checkDirectory(f);
            File[] isi = d == null ? null : d.listFiles();
            if (isi != null) for (File x : isi) if (x.isFile() && !x.getName().equals(".nomedia")) x.delete();
        }
    }
}
