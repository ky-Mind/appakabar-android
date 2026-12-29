/*
 * Appakabar, berdasarkan kode sumber Appakabar untuk Android.
 * Berlisensi GNU GPL v. 2 atau yang lebih baru (lihat LICENSE).
 */
package id.appakabar;

import org.appakabar.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Appakabar menulis *tebal*, _miring_, ~coret~ di dalam teks; Appakabar memakai daftar entitas terpisah. */
final class Tebal {
    private static final Pattern POLA = Pattern.compile("(?<![\\p{L}\\p{N}*_~])([*_~])(?=\\S)([^\\n]*?\\S)\\1(?![\\p{L}\\p{N}*_~])");

    static String urai(String t, ArrayList<TLRPC.MessageEntity> e) {
        Matcher m = POLA.matcher(t);
        StringBuilder b = new StringBuilder();
        int akhir = 0;
        while (m.find()) {
            b.append(t, akhir, m.start());
            TLRPC.MessageEntity x = m.group(1).equals("*") ? new TLRPC.TL_messageEntityBold() : m.group(1).equals("_") ? new TLRPC.TL_messageEntityItalic() : new TLRPC.TL_messageEntityStrike();
            x.offset = b.length();
            b.append(m.group(2));
            x.length = m.group(2).length();
            e.add(x);
            akhir = m.end();
        }
        return b.append(t, akhir, t.length()).toString();
    }

    static String tulis(String t, ArrayList<TLRPC.MessageEntity> e) {
        if (e == null || e.isEmpty()) return t;
        String[] sisip = new String[t.length() + 1];
        for (TLRPC.MessageEntity x : e) {
            String s = x instanceof TLRPC.TL_messageEntityBold ? "*" : x instanceof TLRPC.TL_messageEntityItalic ? "_" : x instanceof TLRPC.TL_messageEntityStrike ? "~" : null;
            int z = x.offset + x.length;
            if (s == null || x.length <= 0 || x.offset < 0 || z > t.length()) continue;
            sisip[x.offset] = (sisip[x.offset] == null ? "" : sisip[x.offset]) + s;
            sisip[z] = s + (sisip[z] == null ? "" : sisip[z]);
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i <= t.length(); i++) {
            if (sisip[i] != null) b.append(sisip[i]);
            if (i < t.length()) b.append(t.charAt(i));
        }
        return b.toString();
    }
}
