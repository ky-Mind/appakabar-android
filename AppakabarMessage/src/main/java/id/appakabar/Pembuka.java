package id.appakabar;

import android.app.Activity;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.appakabar.messenger.AndroidUtilities;
import org.appakabar.messenger.R;
import org.appakabar.messenger.UserConfig;

/** Kentongan diketuk lalu logonya utuh saat aplikasi baru dibuka. Tulisan "KyMind" di bawahnya bisa dimatikan dari halaman admin. */
public final class Pembuka {
    private static boolean sudah;

    public static void tampil(Activity a) {
        if (sudah) return;
        sudah = true;
        final boolean nyala = Jembatan.get(UserConfig.selectedAccount).tanda();
        // layar pembuka Android mengikuti setelan admin mulai pembukaan berikutnya
        if (android.os.Build.VERSION.SDK_INT >= 31) a.getSplashScreen().setSplashScreenTheme(nyala ? R.style.Theme_TMessages_Start : R.style.Theme_TMessages_Start_Polos);
        // warnanya sama dengan layar pembuka Android, yang mengikuti mode gelap HP
        final boolean gelap = (a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        final FrameLayout f = new FrameLayout(a);
        f.setBackgroundColor(gelap ? 0xff1b2017 : 0xffffffff);
        f.setClickable(true);
        final Kentongan logo = new Kentongan(a, gelap ? 0xffaacc18 : 0xff6e9400, gelap ? 0xff1b2017 : 0xffffffff);
        f.setClipChildren(false);
        f.addView(logo, new FrameLayout.LayoutParams(AndroidUtilities.dp(288), AndroidUtilities.dp(288), Gravity.CENTER));
        ImageView t = new ImageView(a);
        t.setImageResource(gelap ? R.drawable.ak_tanda : R.drawable.ak_tanda_terang);
        t.setContentDescription("KyMind");
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(AndroidUtilities.dp(200), AndroidUtilities.dp(80), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        l.bottomMargin = AndroidUtilities.dp(60);
        if (nyala) f.addView(t, l);
        f.setElevation(AndroidUtilities.dp(30));
        final ViewGroup ke = (ViewGroup) a.getWindow().getDecorView();
        ke.addView(f, new ViewGroup.LayoutParams(-1, -1));
        // hitungan dimulai setelah benar-benar tergambar, sebab pembukaan pertama bisa memakan lebih dari sedetik
        f.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                f.getViewTreeObserver().removeOnPreDrawListener(this);
                f.postOnAnimation(() -> logo.mulai(() -> f.animate().alpha(0).setDuration(200).withEndAction(() -> ke.removeView(f)).start()));
                return true;
            }
        });
    }
}
