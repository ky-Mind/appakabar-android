/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import org.appakabar.messenger.R;

/**
 * Pembuka aplikasi: satu pemukul terbang masuk, mengetuk kentongan dua kali, lalu menempel di tempatnya dalam logo.
 * Ukuran memakai satuan gambar logo (768 = lebar logo).
 */
final class Kentongan extends View {
    static final int LAMA = 1300;
    private static final float KX = 406, KY = 388, EX = 428, EY = 455; // kepala dan ujung gagang pemukul di dalam logo
    private static final RectF KOTAK = new RectF(384, 366, 448, 470);
    private static final int KETUK1 = 600, KETUK2 = 860, TEMPEL = 1130;

    private final Bitmap gelembung, kentongan, pemukul, tepi;
    private final Paint logo = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG), latar = new Paint(logo), garis = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float t; // milidetik

    Kentongan(Context c, int warna, int warnaLatar) {
        super(c);
        gelembung = BitmapFactory.decodeResource(getResources(), R.drawable.ak_gelembung);
        kentongan = BitmapFactory.decodeResource(getResources(), R.drawable.ak_kentongan);
        pemukul = BitmapFactory.decodeResource(getResources(), R.drawable.ak_pemukul);
        tepi = BitmapFactory.decodeResource(getResources(), R.drawable.ak_pemukul_tepi);
        logo.setColorFilter(new PorterDuffColorFilter(warna, PorterDuff.Mode.SRC_IN));
        latar.setColorFilter(new PorterDuffColorFilter(warnaLatar, PorterDuff.Mode.SRC_IN));
        garis.setStyle(Paint.Style.STROKE);
        garis.setStrokeCap(Paint.Cap.ROUND);
        garis.setColor(warna);
    }

    /**
     * Saat baru dibuka aplikasi masih sibuk memuat, jadi pemukul baru masuk setelah layar lancar (paling lama ditunggu 2,5 detik),
     * dan tiap gambar maju paling banyak 34 milidetik supaya ketukannya tidak terlompati ketika HP tersendat.
     * HP yang animasinya dimatikan langsung melihat logo utuh.
     */
    void mulai(Runnable selesai) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) { t = LAMA; invalidate(); postDelayed(selesai, 700); return; }
        final long awal = SystemClock.uptimeMillis();
        postOnAnimation(new Runnable() {
            long lalu = awal; int lancar; boolean jalan;
            @Override public void run() {
                long kini = SystemClock.uptimeMillis(), jeda = kini - lalu;
                lalu = kini;
                if (!jalan) {
                    lancar = jeda <= 50 ? lancar + 1 : 0;
                    jalan = lancar >= 5 || kini - awal > 2500;
                } else {
                    t = Math.min(LAMA, t + Math.min(jeda, 34));
                }
                invalidate();
                if (t < LAMA) postOnAnimation(this); else postDelayed(selesai, 250);
            }
        });
    }

    private static float bagi(float t, float a, float b) { return Math.max(0, Math.min(1, (t - a) / (b - a))); }
    private static float halus(float x) { return x * x * (3 - 2 * x); }
    private static float lambat(float x) { return 1 - (1 - x) * (1 - x) * (1 - x); }
    private static float antara(float a, float b, float x) { return a + (b - a) * x; }

    /** Getaran yang meredam setelah tiap ketukan. */
    private float getar(int saat) { float d = t - saat; return d < 0 || d > 330 ? 0 : (float) (Math.sin(d / 28) * Math.exp(-d / 85)); }

    @Override protected void onDraw(Canvas c) {
        float s = getWidth() / 768f;
        c.save();
        c.scale(s, s);
        float denyut = 1 + .045f * (float) Math.sin(Math.PI * bagi(t, TEMPEL - 30, TEMPEL + 170)); // saat menempel
        c.scale(denyut, denyut, 384, 384);
        r.set(0, 0, 768, 768);
        c.drawBitmap(gelembung, null, r, logo);
        c.save();
        c.rotate(-3.5f * (getar(KETUK1) + getar(KETUK2)), 368, 450);
        c.drawBitmap(kentongan, null, r, logo);
        c.restore();
        gelombang(c, KETUK1);
        gelombang(c, KETUK2);

        if (t <= 0) { c.restore(); return; } // pemukul belum datang
        // masuk: melengkung dari kanan atas, berputar, lalu mengecil sampai siap mengetuk
        float m = lambat(bagi(t, 0, 470));
        float x = antara(560, 34, m), y = antara(-330, -14, m) + 90 * (float) Math.sin(Math.PI * m), putar = antara(400, 34, m), besar = antara(4.2f, 1.55f, m);
        float kena = pukul(KETUK1 - 110, KETUK1, KETUK1 + 130) + pukul(KETUK2 - 110, KETUK2, KETUK2 + 110);
        x = antara(x, 0, kena); y = antara(y, 0, kena); putar = antara(putar, 0, kena);
        float n = halus(bagi(t, KETUK2 + 110, TEMPEL)); // menempel di tempatnya
        x *= 1 - n; y *= 1 - n; putar *= 1 - n; besar = antara(besar, 1, n);
        c.translate(x, y);
        c.rotate(putar, antara(KX, EX, m), antara(KY, EY, m));
        c.scale(besar, besar, KX, KY);
        c.drawBitmap(tepi, null, KOTAK, latar);
        c.drawBitmap(pemukul, null, KOTAK, logo);
        c.restore();
    }

    /** 0 = terangkat, 1 = menyentuh kentongan. */
    private float pukul(int dari, int kena, int balik) {
        if (t < dari || t > balik) return 0;
        if (t <= kena) { float a = bagi(t, dari, kena); return a * a; }
        return 1 - halus(bagi(t, kena, balik));
    }

    private void gelombang(Canvas c, int saat) {
        float d = bagi(t, saat, saat + 420);
        if (d <= 0 || d >= 1) return;
        for (int i = 0; i < 2; i++) {
            float j = 26 + 105 * lambat(d) - i * 26;
            if (j < 20) continue;
            garis.setAlpha((int) (150 * (1 - d) * (i == 0 ? 1 : .6f)));
            garis.setStrokeWidth(7 * (1 - d * .5f));
            r.set(396 - j, 388 - j, 396 + j, 388 + j);
            c.drawArc(r, -52, 62, false, garis);
            c.drawArc(r, 150, 62, false, garis);
        }
    }
}
