package id.appakabar;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** Bagikan layar saat panggilan: gambar layar diperkecil (sisi panjang 1280) dan diambil halaman panggilan satu per satu. */
final class Layar {
    private static final int SISI = 1280;
    private MediaProjection mp;
    private VirtualDisplay vd;
    private ImageReader ir;
    private HandlerThread th;
    private Handler h;
    private DisplayManager dm;
    private final Object kunci = new Object();
    private Bitmap bm;
    private byte[] jpg;
    private long baru, diambil;
    private int w, hh;
    private volatile boolean jalan;
    private final Runnable selesai;

    private final DisplayManager.DisplayListener putar = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) { if (id == 0 && jalan) ukur(); }
    };

    Layar(Runnable selesai) { this.selesai = selesai; }

    boolean mulai(Context c, int kode, Intent izin) {
        try {
            mp = ((MediaProjectionManager) c.getSystemService(Context.MEDIA_PROJECTION_SERVICE)).getMediaProjection(kode, izin);
            if (mp == null) return false;
            th = new HandlerThread("layar");
            th.start();
            h = new Handler(th.getLooper());
            jalan = true;
            mp.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { if (jalan) { henti(); org.appakabar.messenger.AndroidUtilities.runOnUIThread(selesai); } }
            }, h);
            dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
            ukur();
            dm.registerDisplayListener(putar, h);
            return true;
        } catch (Exception e) {
            org.appakabar.messenger.FileLog.e(e);
            henti();
            return false;
        }
    }

    /** Pasang atau sesuaikan ukuran saat HP diputar. */
    private void ukur() {
        DisplayMetrics m = new DisplayMetrics();
        dm.getDisplay(0).getRealMetrics(m);
        float k = Math.min(1f, SISI / (float) Math.max(m.widthPixels, m.heightPixels));
        int nw = Math.round(m.widthPixels * k) & ~1, nh = Math.round(m.heightPixels * k) & ~1;
        synchronized (kunci) {
            if (!jalan || nw == w && nh == hh) return;
            w = nw;
            hh = nh;
            ImageReader lama = ir;
            ir = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2);
            ir.setOnImageAvailableListener(this::ambil, h);
            int dpi = Math.max(1, Math.round(m.densityDpi * k));
            if (vd == null) vd = mp.createVirtualDisplay("Appakabar", w, hh, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir.getSurface(), null, h);
            else { vd.resize(w, hh, dpi); vd.setSurface(ir.getSurface()); }
            if (lama != null) lama.close();
        }
    }

    private void ambil(ImageReader r) {
        synchronized (kunci) {
            if (!jalan || r != ir) return;
            try (Image g = r.acquireLatestImage()) {
                if (g == null) return;
                Image.Plane p = g.getPlanes()[0];
                int lebar = p.getRowStride() / p.getPixelStride();
                if (bm == null || bm.getWidth() != lebar || bm.getHeight() != g.getHeight()) bm = Bitmap.createBitmap(lebar, g.getHeight(), Bitmap.Config.ARGB_8888);
                ByteBuffer b = p.getBuffer();
                b.rewind();
                bm.copyPixelsFromBuffer(b);
                jpg = null;
                baru = android.os.SystemClock.uptimeMillis();
                kunci.notifyAll();
            } catch (Exception ignored) { }
        }
    }

    /** Gambar berikutnya; layar yang diam mengirim ulang gambar terakhir sekali sedetik. */
    byte[] gambar() {
        synchronized (kunci) {
            long batas = android.os.SystemClock.uptimeMillis() + 1000;
            while (jalan && baru <= diambil) {
                long sisa = batas - android.os.SystemClock.uptimeMillis();
                if (sisa <= 0) break;
                try { kunci.wait(sisa); } catch (InterruptedException e) { return null; }
            }
            if (!jalan || bm == null) return null;
            if (jpg == null) {
                Bitmap x = bm.getWidth() == w ? bm : Bitmap.createBitmap(bm, 0, 0, Math.min(w, bm.getWidth()), bm.getHeight());
                ByteArrayOutputStream o = new ByteArrayOutputStream(160000);
                x.compress(Bitmap.CompressFormat.JPEG, 72, o);
                jpg = o.toByteArray();
            }
            diambil = baru;
            return jpg;
        }
    }

    void henti() {
        synchronized (kunci) {
            if (!jalan && mp == null) return;
            jalan = false;
            kunci.notifyAll();
            if (vd != null) vd.release();
            if (ir != null) ir.close();
            vd = null;
            ir = null;
            bm = null;
        }
        if (dm != null) dm.unregisterDisplayListener(putar);
        MediaProjection p = mp;
        mp = null;
        if (p != null) try { p.stop(); } catch (Exception ignored) { }
        if (th != null) th.quitSafely();
    }
}
