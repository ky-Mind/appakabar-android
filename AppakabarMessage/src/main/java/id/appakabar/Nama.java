/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import org.appakabar.messenger.AndroidUtilities;

/** Tulisan "Appakabar" putih sebagai gambar, supaya bisa diwarnai seperti logo. */
public final class Nama {
    public static Drawable gambar(Resources r) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setColor(0xffffffff);
        p.setTypeface(AndroidUtilities.bold());
        p.setTextSize(AndroidUtilities.dp(20));
        Paint.FontMetricsInt m = p.getFontMetricsInt();
        Bitmap b = Bitmap.createBitmap((int) Math.ceil(p.measureText("Appakabar")), m.descent - m.ascent, Bitmap.Config.ARGB_8888);
        b.setDensity(r.getDisplayMetrics().densityDpi);
        new Canvas(b).drawText("Appakabar", 0, -m.ascent, p);
        return new BitmapDrawable(r, b);
    }
}
