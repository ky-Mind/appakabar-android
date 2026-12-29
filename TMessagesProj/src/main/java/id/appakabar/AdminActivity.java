package id.appakabar;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.appakabar.messenger.LocaleController;
import org.appakabar.messenger.R;
import org.appakabar.messenger.UserConfig;
import org.appakabar.ui.ActionBar.Theme;

/** Halaman admin yang sama dengan versi web. Server memeriksa hak akses pada setiap permintaan. */
public class AdminActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> pilih;
    private Jembatan jembatan;
    private Intent pemilih;
    private boolean langganan;

    /** Halaman Subscribe, sama dengan versi web: harga, cara bayar, dan bukti pembayaran. */
    public static boolean langganan(android.content.Context c) {
        Activity a = org.appakabar.messenger.AndroidUtilities.findActivity(c);
        if (a == null) a = org.appakabar.ui.LaunchActivity.instance;
        if (a == null) return false;
        a.startActivity(new Intent(a, AdminActivity.class).putExtra("langganan", true));
        return true;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        jembatan = Jembatan.get(UserConfig.selectedAccount);
        langganan = getIntent().getBooleanExtra("langganan", false);
        if (!jembatan.masuk() || !langganan && !jembatan.admin()) { finish(); return; }
        final boolean gelap = Theme.isCurrentThemeDark();
        final int latar = gelap ? 0xff1c2119 : 0xffffffff;
        FrameLayout kotak = new FrameLayout(this);
        kotak.setBackgroundColor(latar);
        web = new WebView(this);
        web.setBackgroundColor(latar);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Pintu(gelap), "AdminApp");
        web.setWebChromeClient(new WebChromeClient() { // juga menampilkan kotak konfirmasi
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pilih != null) pilih.onReceiveValue(null);
                pilih = cb;
                pemilih = p.createIntent();
                if (bolehGaleri()) lembarFoto();
                else requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO} : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 72);
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (milikKita(r.getUrl())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) { }
                return true; // halaman lain tidak pernah dibuka di sini: Pintu hanya untuk halaman kita
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (!r.isForMainFrame()) return;
                Toast.makeText(AdminActivity.this, LocaleController.getString(R.string.AdminTakTersambung), Toast.LENGTH_LONG).show();
                finish();
            }
        });
        kotak.addView(web, new FrameLayout.LayoutParams(-1, -1));
        kotak.setOnApplyWindowInsetsListener((v, i) -> { // jangan tertutup bilah sistem atau keyboard
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets t = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(t.left, t.top, t.right, t.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(), i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        setContentView(kotak);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            int l = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (getWindow().getInsetsController() != null) getWindow().getInsetsController().setSystemBarsAppearance(gelap ? 0 : l, l);
        }
        getWindow().setStatusBarColor(latar);
        getWindow().setNavigationBarColor(latar);
        web.loadUrl(jembatan.alamat() + (langganan ? "/langganan.html" : "/admin.html"));
    }

    private boolean izin(String i) { return checkSelfPermission(i) == PackageManager.PERMISSION_GRANTED; }
    private boolean bolehGaleri() {
        return Build.VERSION.SDK_INT >= 33 ? izin(Manifest.permission.READ_MEDIA_IMAGES) && izin(Manifest.permission.READ_MEDIA_VIDEO) : izin(Manifest.permission.READ_EXTERNAL_STORAGE);
    }
    @Override public void onRequestPermissionsResult(int req, String[] p, int[] h) {
        if (req != 72 || pilih == null) return;
        if (bolehGaleri()) lembarFoto(); else pemilihSistem(); // pemilih bawaan Android tidak butuh izin
    }

    private void lembarFoto() {
        new PilihFoto(this).tampil(new PilihFoto.Hasil() {
            @Override public void jadi(Uri u) { kirim(new Uri[]{u}); }
            @Override public void lain() { pemilihSistem(); }
            @Override public void batal() { kirim(null); }
        });
    }
    private void pemilihSistem() {
        try { startActivityForResult(pemilih, 71); } catch (Exception e) { kirim(null); }
    }
    private void kirim(Uri[] u) { ValueCallback<Uri[]> c = pilih; pilih = null; if (c != null) c.onReceiveValue(u); }

    @Override protected void onActivityResult(int req, int res, Intent d) {
        if (req != 71 || pilih == null) return;
        kirim(WebChromeClient.FileChooserParams.parseResult(res, d));
    }

    private boolean milikKita(Uri u) {
        Uri h = Uri.parse(jembatan.alamat());
        return String.valueOf(h.getScheme()).equals(u.getScheme()) && String.valueOf(h.getAuthority()).equals(u.getAuthority());
    }

    @Override public void onBackPressed() { if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed(); }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (web != null) web.destroy();
        if (langganan && jembatan != null) jembatan.segarkan(); // Premium bisa baru saja aktif
    }

    private final class Pintu {
        private final boolean gelap;
        Pintu(boolean gelap) { this.gelap = gelap; }
        @JavascriptInterface public String token() { return jembatan.token(); }
        @JavascriptInterface public String tema() { return gelap ? "dark" : "light"; }
        @JavascriptInterface public void tutup() { runOnUiThread(AdminActivity.this::finish); }
    }
}
