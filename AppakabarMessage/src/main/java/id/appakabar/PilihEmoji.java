package id.appakabar;

import static org.appakabar.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.messenger.Utilities;
import org.appakabar.ui.ActionBar.BottomSheet;
import org.appakabar.ui.ActionBar.Theme;
import org.appakabar.ui.Components.LayoutHelper;
import org.appakabar.ui.Components.RecyclerListView;

/** Lembar berisi semua emoji bawaan; dipakai untuk memilih gambar gaya Editor AI. */
public final class PilihEmoji {
    private PilihEmoji() { }

    public static BottomSheet buka(Context c, Theme.ResourcesProvider warna, Utilities.Callback<Long> jadi) {
        BottomSheet.Builder b = new BottomSheet.Builder(c, false, warna);
        b.setTitle(LocaleController.getString(R.string.PilihEmojiGaya), true);
        RecyclerListView l = new RecyclerListView(c, warna);
        l.setLayoutManager(new GridLayoutManager(c, 8));
        l.setPadding(dp(8), 0, dp(8), dp(12));
        l.setClipToPadding(false);
        l.setAdapter(new RecyclerListView.SelectionAdapter() {
            @Override public boolean isEnabled(RecyclerView.ViewHolder h) { return true; }
            @Override public int getItemCount() { return EditorAi.emoji().size(); }
            @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup p, int t) {
                ImageView v = new ImageView(c);
                v.setPadding(dp(7), dp(7), dp(7), dp(7));
                v.setLayoutParams(new RecyclerView.LayoutParams(LayoutHelper.MATCH_PARENT, dp(46)));
                return new RecyclerListView.Holder(v);
            }
            @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int i) {
                String e = EditorAi.emoji().get(i);
                ((ImageView) h.itemView).setImageDrawable(EditorAi.gambar(e));
                h.itemView.setContentDescription(e);
            }
        });
        FrameLayout f = new FrameLayout(c);
        f.addView(l, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 380));
        b.setCustomView(f);
        BottomSheet s = b.create();
        s.setCanDismissWithSwipe(false); // menggulir daftar tidak menutup lembarnya
        l.setOnItemClickListener((v, i) -> { s.dismiss(); jadi.run(EditorAi.nomor(EditorAi.emoji().get(i))); });
        s.show();
        return s;
    }
}
