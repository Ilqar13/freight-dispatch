package az.freight.geo;

import java.util.Locale;
import java.util.Set;

/** Azərbaycan dilində ad müqayisəsi: hərf variantları, şəkilçilər və "rayonu/metrosu" kimi sözlər nəzərə alınmır. */
final class Az {

    /** Ad müqayisəsində əhəmiyyətsiz sözlər (hərflər artıq sadələşdirilib). */
    private static final Set<String> NOISE = Set.of("rayonu", "rayon", "r", "qesebesi", "qesebe", "qes", "metrosu", "metro", "m",
            "stansiyasi", "mikrorayonu", "mkr", "massivi", "seheri");

    private Az() {
    }

    static String norm(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT)
                .replace('ə', 'e').replace('ı', 'i').replace('ö', 'o').replace('ü', 'u')
                .replace('ş', 's').replace('ç', 'c').replace('ğ', 'g').replace("\u0307", "");   // İ → i̇ → i
        StringBuilder out = new StringBuilder();
        for (String w : t.replaceAll("[^a-z0-9]+", " ").trim().split(" ")) {
            if (w.isEmpty() || NOISE.contains(w)) continue;
            if (out.length() > 0) out.append(' ');
            out.append(w);
        }
        return out.toString();
    }

    /** "Əhmədlidən", "Gəncliyə", "Bakıxanovda" → kök (yalnız sonuncu söz). */
    static String stem(String s) {
        String n = norm(s);
        int sp = n.lastIndexOf(' ');
        String head = sp < 0 ? "" : n.substring(0, sp + 1);
        String w = sp < 0 ? n : n.substring(sp + 1);
        for (String suf : new String[]{"dan", "den", "nan", "nen", "ya", "ye", "da", "de", "na", "ne", "a", "e"}) {
            if (w.length() > suf.length() + 3 && w.endsWith(suf)) {
                w = w.substring(0, w.length() - suf.length());
                break;
            }
        }
        // Gənclik → genclik, Gəncliyə → gencliy: son "y" bitişdirici samitdir
        if (w.endsWith("y") && w.length() > 4) w = w.substring(0, w.length() - 1);
        return (head + w).trim();
    }
}
