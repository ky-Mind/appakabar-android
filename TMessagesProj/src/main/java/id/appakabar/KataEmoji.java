package id.appakabar;

import org.appakabar.messenger.ApplicationLoader;
import org.appakabar.messenger.Emoji;
import org.appakabar.messenger.FileLog;
import org.appakabar.messenger.MediaDataController;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Pencarian emoji dengan kata Indonesia dan Inggris, dari daftar di dalam aplikasi (assets/emoji-kata.txt). */
public class KataEmoji {
    private static final class Baris {
        final String emoji; final String[] kata;
        Baris(String emoji, String[] kata) { this.emoji = emoji; this.kata = kata; }
    }
    private static ArrayList<Baris> semua;

    private static synchronized List<Baris> semua() {
        if (semua != null) return semua;
        ArrayList<Baris> r = new ArrayList<>();
        try (BufferedReader b = new BufferedReader(new InputStreamReader(ApplicationLoader.applicationContext.getAssets().open("emoji-kata.txt"), StandardCharsets.UTF_8))) {
            for (String l; (l = b.readLine()) != null; ) {
                int t = l.indexOf('\t');
                if (t <= 0) continue;
                String e = l.substring(0, t), polos = e.replace("\uFE0F", "");
                if (Emoji.isValidEmoji(e) || Emoji.isValidEmoji(polos)) r.add(new Baris(polos, l.substring(t + 1).trim().split("\\s+")));
            }
        } catch (Exception x) {
            FileLog.e(x);
            return r;
        }
        return semua = r;
    }

    /** Setiap kata yang dicari harus cocok: seluruhnya bila utuh, atau cukup awalannya. */
    public static ArrayList<MediaDataController.KeywordResult> cari(String cari, boolean utuh) {
        ArrayList<MediaDataController.KeywordResult> r = new ArrayList<>();
        String q = cari == null ? "" : cari.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return r;
        String[] kata = q.split("\\s+");
        for (Baris b : semua()) {
            StringBuilder cocok = new StringBuilder();
            for (String k : kata) {
                String dapat = null;
                for (String w : b.kata) if ((utuh ? w.equals(k) : w.startsWith(k)) && (dapat == null || w.length() < dapat.length())) dapat = w;
                if (dapat == null) { cocok = null; break; }
                cocok.append(dapat);
            }
            if (cocok != null) r.add(new MediaDataController.KeywordResult(b.emoji, cocok.toString()));
        }
        return r;
    }
}
