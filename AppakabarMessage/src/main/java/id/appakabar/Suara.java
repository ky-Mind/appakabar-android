/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import static org.appakabar.messenger.LocaleController.getString;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.media.MediaRecorder;
import android.os.SystemClock;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.R;
import org.appakabar.messenger.Utilities;
import org.appakabar.ui.Stories.recorder.StoryEntry;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;

/** Status suara: rekaman mikrofon di atas kartu bergelombang, dikirim lewat jalur video. */
public final class Suara {
    private static final long PALING_LAMA = 59_000;

    private final int akun;
    private final Utilities.Callback<Integer> detik;
    private final Runnable habis;
    private final ArrayList<Integer> keras = new ArrayList<>();
    private MediaRecorder perekam;
    private File berkas;
    private long mulai;

    public Suara(int akun, Utilities.Callback<Integer> detik, Runnable habis) { this.akun = akun; this.detik = detik; this.habis = habis; }

    private final Runnable detak = new Runnable() {
        @Override public void run() {
            if (perekam == null) return;
            long lama = SystemClock.elapsedRealtime() - mulai;
            try { keras.add(perekam.getMaxAmplitude()); } catch (Exception ignore) {}
            detik.run((int) (lama / 1000));
            if (lama >= PALING_LAMA) habis.run(); else AndroidUtilities.runOnUIThread(this, 100);
        }
    };

    public boolean mulai() {
        try {
            berkas = StoryEntry.makeCacheFile(akun, "m4a");
            perekam = new MediaRecorder();
            perekam.setAudioSource(MediaRecorder.AudioSource.MIC);
            perekam.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            perekam.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            perekam.setAudioSamplingRate(44100);
            perekam.setAudioChannels(1);
            perekam.setAudioEncodingBitRate(96000);
            perekam.setOutputFile(berkas.getAbsolutePath());
            perekam.prepare();
            perekam.start();
        } catch (Exception e) {
            FileLog.e(e);
            batal();
            return false;
        }
        mulai = SystemClock.elapsedRealtime();
        detak.run();
        return true;
    }

    private boolean berhenti() {
        AndroidUtilities.cancelRunOnUIThread(detak);
        MediaRecorder p = perekam;
        perekam = null;
        if (p == null) return false;
        boolean beres = true;
        try { p.stop(); } catch (Exception e) { beres = false; } // terlalu singkat: tidak ada isinya
        p.release();
        return beres;
    }

    public void batal() {
        berhenti();
        if (berkas != null) berkas.delete();
        berkas = null;
    }

    /** null = rekaman terlalu singkat atau gagal. */
    public StoryEntry selesai() {
        long lama = SystemClock.elapsedRealtime() - mulai;
        if (!berhenti() || lama < 1000 || berkas == null) { batal(); return null; }
        try {
            File kartu = StoryEntry.makeCacheFile(akun, "jpg");
            Bitmap b = kartu(lama);
            try (FileOutputStream o = new FileOutputStream(kartu)) { b.compress(Bitmap.CompressFormat.JPEG, 92, o); }
            b.recycle();
            StoryEntry e = StoryEntry.fromPhotoShoot(kartu, 0);
            e.audioPath = berkas.getAbsolutePath();
            e.audioAuthor = "";
            e.audioTitle = getString(R.string.StatusSuara);
            e.audioDuration = lama;
            e.audioOffset = 0;
            e.audioLeft = 0;
            e.audioRight = 1;
            e.audioVolume = 1;
            return e;
        } catch (Exception e) {
            FileLog.e(e);
            batal();
            return null;
        }
    }

    private Bitmap kartu(long lama) {
        Bitmap b = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 720, 1280, 0xFF8DB515, 0xFF1E6B52, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 720, 1280, p);
        p.setShader(null);
        p.setColor(0x33FFFFFF);
        c.drawCircle(360, 500, 130, p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(360, 500, 100, p);
        Drawable mik = ApplicationLoader.applicationContext.getResources().getDrawable(R.drawable.input_mic).mutate();
        mik.setColorFilter(new PorterDuffColorFilter(0xFF1E6B52, PorterDuff.Mode.SRC_IN));
        mik.setBounds(300, 440, 420, 560);
        mik.draw(c);
        final int n = 40;
        int besar = 1;
        for (int k : keras) besar = Math.max(besar, k);
        for (int i = 0; i < n; i++) {
            int dari = i * keras.size() / n, ke = Math.max(dari + 1, (i + 1) * keras.size() / n), k = 0;
            for (int x = dari; x < ke && x < keras.size(); x++) k = Math.max(k, keras.get(x));
            float t = 6 + 64 * (float) Math.sqrt(k / (float) besar), x = 100 + i * 520f / (n - 1);
            c.drawRoundRect(x - 4, 740 - t, x + 4, 740 + t, 4, 4, p);
        }
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(AndroidUtilities.bold());
        p.setTextSize(44);
        c.drawText(AndroidUtilities.formatShortDuration((int) (lama / 1000)), 360, 880, p);
        return b;
    }
}
