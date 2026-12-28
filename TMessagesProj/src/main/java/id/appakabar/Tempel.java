/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import static org.appakabar.messenger.AndroidUtilities.dp;
import static org.appakabar.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.Emoji;
import org.appakabar.messenger.EmojiData;
import org.appakabar.messenger.NotificationCenter;
import org.appakabar.messenger.R;
import org.appakabar.messenger.Utilities;
import org.appakabar.ui.ActionBar.BottomSheet;
import org.appakabar.ui.ActionBar.Theme;
import org.appakabar.ui.Components.LayoutHelper;
import org.appakabar.ui.Components.Paint.Views.TextPaintView;
import org.appakabar.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.Collections;

/** Lembar "Stiker" di penyunting: audio, foto, dan emoji bawaan. Paket stiker dan GIF Appakabar tidak ada di server Appakabar. */
public final class Tempel {
    private static final int KOLOM = 7;

    /** audio boleh null. "tutup" menerima true bila sudah ada yang dipilih. */
    public static void buka(Context c, Theme.ResourcesProvider rp, Runnable audio, Runnable foto, Utilities.Callback<String> emoji, Utilities.Callback<Boolean> tutup) {
        BottomSheet lembar = new BottomSheet(c, false, rp);
        lembar.fixNavigationBar(0xFF1F1F1F);
        lembar.setBackgroundColor(0xFF1F1F1F);
        boolean[] dipilih = new boolean[1];
        LinearLayout isi = new LinearLayout(c);
        isi.setOrientation(LinearLayout.VERTICAL);
        LinearLayout baris = new LinearLayout(c);
        baris.setGravity(Gravity.CENTER);
        if (audio != null) baris.addView(tombol(c, R.drawable.filled_widget_music, getString(R.string.StoryWidgetAudio), v -> { dipilih[0] = true; lembar.dismiss(); audio.run(); }), LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 40, 6, 0, 6, 0));
        baris.addView(tombol(c, R.drawable.filled_premium_camera, getString(R.string.StoryWidgetPhoto), v -> { dipilih[0] = true; lembar.dismiss(); foto.run(); }), LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 40, 6, 0, 6, 0));
        isi.addView(baris, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 40, 0, 16, 0, 8));

        ArrayList<String> semua = new ArrayList<>();
        for (String[] k : EmojiData.data) Collections.addAll(semua, k);
        RecyclerListView daftar = new RecyclerListView(c, rp) {
            @Override protected void onMeasure(int w, int h) { // lebar pasti, supaya kolom tidak dihitung dari isi yang masih kosong
                super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w), MeasureSpec.EXACTLY), h);
            }
        };
        daftar.setLayoutManager(new GridLayoutManager(c, KOLOM));
        daftar.setPadding(dp(8), 0, dp(8), dp(8));
        daftar.setClipToPadding(false);
        daftar.setAdapter(new RecyclerListView.SelectionAdapter() {
            @Override public boolean isEnabled(RecyclerView.ViewHolder h) { return true; }
            @Override public int getItemCount() { return semua.size(); }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
                ImageView v = new ImageView(c);
                v.setScaleType(ImageView.ScaleType.FIT_CENTER);
                v.setPadding(dp(8), dp(8), dp(8), dp(8));
                v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));
                NotificationCenter.listenEmojiLoading(v);
                return new RecyclerListView.Holder(v);
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
                ((ImageView) h.itemView).setImageDrawable(Emoji.getEmojiBigDrawable(semua.get(i)));
                h.itemView.setContentDescription(semua.get(i));
            }
        });
        daftar.setOnItemClickListener((v, i) -> { dipilih[0] = true; lembar.dismiss(); tutup.run(false); emoji.run(semua.get(i)); });
        isi.addView(daftar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 380));
        lembar.setCustomView(isi);
        lembar.setOnDismissListener(d -> { if (!dipilih[0]) tutup.run(false); });
        lembar.show();
    }

    private static View tombol(Context c, int ikon, String nama, View.OnClickListener k) {
        TextView t = new TextView(c);
        Drawable d = c.getResources().getDrawable(ikon).mutate();
        d.setColorFilter(new PorterDuffColorFilter(0xFFFFFFFF, PorterDuff.Mode.SRC_IN));
        d.setBounds(0, 0, dp(22), dp(22));
        t.setCompoundDrawables(d, null, null, null);
        t.setCompoundDrawablePadding(dp(6));
        t.setText(nama);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(15);
        t.setTypeface(AndroidUtilities.bold());
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), 0, dp(14), 0);
        t.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(10), 0x22FFFFFF, 0x44FFFFFF));
        t.setOnClickListener(k);
        return t;
    }

    /** Emoji ditempel sebagai tulisan tanpa bingkai, jadi bisa digeser, diputar, dan dibesarkan. */
    public static void pasang(TextPaintView v, String emoji) {
        v.setType(3);
        CharSequence t = Emoji.replaceEmoji(emoji, v.getFontMetricsInt(), false);
        v.setText(t);
        v.setScale(2f);
    }
}
