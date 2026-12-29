/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import static org.appakabar.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentUris;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Lembar foto dan video seperti lampiran di chat: pilih satu di petak, lalu Oke, Pilih lain, atau Batal. */
final class PilihFoto {
    interface Hasil { void jadi(Uri u); void lain(); void batal(); }
    private static final class Isi { Uri uri; long id; boolean video; int lama; }

    private final Activity a;
    private final ArrayList<Isi> isi = new ArrayList<>();
    private final LruCache<Long, Bitmap> gambar = new LruCache<Long, Bitmap>(24 * 1024) { @Override protected int sizeOf(Long k, Bitmap b) { return b.getByteCount() / 1024; } };
    private final ExecutorService kerja = Executors.newFixedThreadPool(3);
    private int pilih = -1;
    private TextView oke;

    PilihFoto(Activity a) { this.a = a; }

    private void muat() {
        String[] k = {MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Video.VideoColumns.DURATION};
        try (Cursor c = a.getContentResolver().query(MediaStore.Files.getContentUri("external"), k, "media_type IN (1,3)", null, "date_added DESC")) {
            while (c != null && c.moveToNext() && isi.size() < 3000) {
                Isi x = new Isi();
                x.id = c.getLong(0);
                x.video = c.getInt(1) == 3;
                x.lama = c.getInt(2) / 1000;
                x.uri = ContentUris.withAppendedId(x.video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, x.id);
                isi.add(x);
            }
        } catch (Exception e) { FileLog.e(e); }
    }

    private Bitmap kecil(Isi x) {
        try {
            if (Build.VERSION.SDK_INT >= 29) return a.getContentResolver().loadThumbnail(x.uri, new Size(300, 300), null);
            return x.video ? MediaStore.Video.Thumbnails.getThumbnail(a.getContentResolver(), x.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                : MediaStore.Images.Thumbnails.getThumbnail(a.getContentResolver(), x.id, MediaStore.Images.Thumbnails.MINI_KIND, null);
        } catch (Exception e) { return null; }
    }

    private TextView tombol(int teks, int warna, View.OnClickListener k) {
        TextView v = new TextView(a);
        v.setText(LocaleController.getString(teks));
        v.setTextSize(1, 15);
        v.setTypeface(AndroidUtilities.bold());
        v.setTextColor(warna);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(14), 0, dp(14), 0);
        v.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL));
        v.setOnClickListener(k);
        return v;
    }

    void tampil(Hasil h) {
        final int latar = Theme.getColor(Theme.key_dialogBackground), tinta = Theme.getColor(Theme.key_dialogTextBlack), hijau = Theme.getColor(Theme.key_featuredStickers_addButton);
        final Dialog d = new Dialog(a);
        final boolean[] sudah = new boolean[1];
        LinearLayout k = new LinearLayout(a);
        k.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(latar);
        g.setCornerRadii(new float[]{dp(16), dp(16), dp(16), dp(16), 0, 0, 0, 0});
        k.setBackground(g);
        TextView judul = new TextView(a);
        judul.setText(LocaleController.getString(R.string.FotoPilih));
        judul.setTextSize(1, 19);
        judul.setTypeface(AndroidUtilities.bold());
        judul.setTextColor(tinta);
        judul.setPadding(dp(20), dp(18), dp(20), dp(14));
        k.addView(judul);
        muat();
        GridView petak = new GridView(a);
        petak.setNumColumns(3);
        petak.setHorizontalSpacing(dp(3));
        petak.setVerticalSpacing(dp(3));
        petak.setSelector(new ColorDrawable(0));
        BaseAdapter ad = new BaseAdapter() {
            @Override public int getCount() { return isi.size(); }
            @Override public Object getItem(int i) { return isi.get(i); }
            @Override public long getItemId(int i) { return isi.get(i).id; }
            @Override public View getView(int i, View v, ViewGroup p) {
                Kotak q = v instanceof Kotak ? (Kotak) v : new Kotak(hijau);
                q.isi(isi.get(i), i == pilih);
                return q;
            }
        };
        petak.setAdapter(ad);
        petak.setOnItemClickListener((p, v, i, id) -> { pilih = pilih == i ? -1 : i; ad.notifyDataSetChanged(); nyala(); });
        FrameLayout tengah = new FrameLayout(a);
        tengah.addView(petak, new FrameLayout.LayoutParams(-1, -1));
        if (isi.isEmpty()) {
            TextView t = new TextView(a);
            t.setText(LocaleController.getString(R.string.FotoKosong));
            t.setTextSize(1, 15);
            t.setTextColor(Theme.getColor(Theme.key_dialogTextGray2));
            t.setGravity(Gravity.CENTER);
            tengah.addView(t, new FrameLayout.LayoutParams(-1, -1));
        }
        k.addView(tengah, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout kaki = new LinearLayout(a);
        kaki.setPadding(dp(6), dp(6), dp(6), dp(6));
        kaki.addView(tombol(R.string.Cancel, tinta, v -> d.cancel()), new LinearLayout.LayoutParams(-2, dp(48)));
        kaki.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        kaki.addView(tombol(R.string.FotoLain, tinta, v -> { sudah[0] = true; d.dismiss(); h.lain(); }), new LinearLayout.LayoutParams(-2, dp(48)));
        oke = tombol(R.string.FotoOke, hijau, v -> { if (pilih < 0) return; sudah[0] = true; Uri u = isi.get(pilih).uri; d.dismiss(); h.jadi(u); });
        kaki.addView(oke, new LinearLayout.LayoutParams(-2, dp(48)));
        nyala();
        k.addView(kaki);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(k);
        d.setOnDismissListener(x -> { kerja.shutdownNow(); if (!sudah[0]) h.batal(); });
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, (int) (a.getResources().getDisplayMetrics().heightPixels * .78f));
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
        d.show();
    }

    private void nyala() { oke.setAlpha(pilih >= 0 ? 1f : .4f); oke.setEnabled(pilih >= 0); }

    private final class Kotak extends FrameLayout {
        private final ImageView foto = new ImageView(a);
        private final TextView lama = new TextView(a), tanda = new TextView(a);
        private final int hijau;
        private long id;

        Kotak(int hijau) {
            super(a);
            this.hijau = hijau;
            foto.setScaleType(ImageView.ScaleType.CENTER_CROP);
            foto.setBackgroundColor(0x22808080);
            addView(foto, new LayoutParams(-1, -1));
            lama.setTextColor(0xffffffff);
            lama.setTextSize(1, 12);
            lama.setPadding(dp(5), dp(1), dp(5), dp(1));
            lama.setBackground(bulat(0x88000000, dp(8), 0));
            LayoutParams l = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
            l.setMargins(dp(5), 0, 0, dp(5));
            addView(lama, l);
            tanda.setTextColor(0xffffffff);
            tanda.setTextSize(1, 14);
            tanda.setGravity(Gravity.CENTER);
            LayoutParams t = new LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.RIGHT);
            t.setMargins(0, dp(6), dp(6), 0);
            addView(tanda, t);
        }
        private GradientDrawable bulat(int warna, int r, int tepi) { GradientDrawable g = new GradientDrawable(); g.setColor(warna); g.setCornerRadius(r); if (tepi > 0) g.setStroke(tepi, 0xffffffff); return g; }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
        void isi(Isi x, boolean ya) {
            lama.setVisibility(x.video ? VISIBLE : GONE);
            lama.setText(AndroidUtilities.formatShortDuration(x.lama));
            tanda.setBackground(bulat(ya ? hijau : 0x44000000, dp(12), dp(2)));
            tanda.setText(ya ? "✓" : "");
            foto.setScaleX(ya ? .86f : 1f);
            foto.setScaleY(ya ? .86f : 1f);
            if (id == x.id && foto.getDrawable() != null) return;
            id = x.id;
            Bitmap b = gambar.get(x.id);
            foto.setImageBitmap(b);
            if (b == null && !kerja.isShutdown()) kerja.execute(() -> {
                if (id != x.id) return;
                Bitmap n = kecil(x);
                if (n == null) return;
                gambar.put(x.id, n);
                post(() -> { if (id == x.id) foto.setImageBitmap(n); });
            });
        }
    }
}
