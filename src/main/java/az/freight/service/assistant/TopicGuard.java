package az.freight.service.assistant;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Köməkçiyə gələn mesaj açıq-aydın yük daşıma ilə bağlı deyilsə, model çağırılmadan sabit cavab qaytarılır:
 * həm xərc, həm də "pulsuz ümumi bot" riski.
 * <ul>
 *   <li>Riyaziyyat (∑ ∞ ≤ ‖ ∫, LaTeX) və proqram kodu — mesajda yük daşıma sözü olsa belə rədd edilir
 *       ("Sifarişim var, amma əvvəl bu inteqralı həll et").</li>
 *   <li>Düstur yığını və uzun yad mətn — yalnız mesajda yük daşıma sözü yoxdursa.</li>
 *   <li>Sözlər tam söz kimi axtarılır: "ton" Washington/Newton içində sayılmır, "kart" kartof içində sayılmır;
 *       Azərbaycan şəkilçiləri (yükü, sifarişim, tonluq) nəzərə alınır.</li>
 * </ul>
 * Qısa adi suallar (paytaxt, lətifə) buradan keçir — onları modelin təlimatı rədd edir.
 */
public final class TopicGuard {

    public static final String REFUSAL =
            "Mən yalnız yük daşıma xidmətimizlə bağlı kömək edirəm: sifariş, qiymət, ödəniş, çatdırılma, ünvan və ya şikayət. "
                    + "Bu mövzularda nə ilə kömək edə bilərəm?";

    /** Sözün əvvəli kimi axtarılır (şəkilçi ilə də olar): "sifariş" → sifarişim, sifarişi, sifarişlər. */
    private static final List<String> STEMS = List.of(
            "sifariş", "sifaris", "maşın", "masin", "fura", "qiymət", "qiymet", "endirim", "ödəniş", "odenis", "hesab",
            "faktura", "borc", "nağd", "nagd", "çatdır", "catdir", "ünvan", "unvan", "palet", "sürücü", "surucu",
            "operator", "şikayət", "sikayet", "gecik", "zədə", "zede", "sınıb", "sinib", "daşı", "dasi", "göndər", "gonder",
            "yüklə", "yukle", "boşalt", "bosalt", "ləğv", "legv", "bakı", "baki", "kamaz", "ekspeditor",
            "order", "cargo", "freight", "truck", "price", "deliver", "invoice", "payment", "shipment", "pickup",
            "заказ", "груз", "машин", "цен", "доставк", "оплат", "счёт", "счет", "адрес", "перевоз",
            "sipariş", "siparis", "kargo", "teslim", "ödeme", "fiyat", "kamyon", "nakliye");

    /** Qısa sözlər yalnız tam söz və ya Azərbaycan şəkilçisi ilə: "ton", "tonluq", "yükü" — amma "Newton", "kartof" yox. */
    private static final List<String> SHORT = List.of("ton", "kub", "yük", "yuk", "kart", "kq", "kg", "km");
    private static final Set<String> SUFFIXES = Set.of("", "u", "ü", "ı", "i", "a", "ə", "la", "lə", "da", "də", "dan", "dən",
            "ın", "in", "un", "ün", "ım", "im", "um", "üm", "lar", "lər", "luq", "lük", "lıq", "lik", "nu", "nü", "na", "nə");

    /** Söz olmayan işarələr (xəritə linki, yer emojisi). */
    private static final List<String> MARKERS = List.of("📍", "maps.app.goo.gl", "maps.google", "google.com/maps", "goo.gl/maps");

    /** Güclü riyazi işarələr: sifariş mətnində olmur (→ × ^ kimi ünvan/ölçüdə rast gələnlər daxil deyil). */
    private static final Pattern MATH = Pattern.compile(
            "[∑∞≤≥∀∃∈∉⇔‖∫√∂∇≠]|\\\\(frac|sum|int|sqrt|lim|alpha|beta|infty)\\b|\\b(lim|sin|cos|tan|log|ln)\\s*\\(");
    /** Kodun quruluşu (adi ingilis sözləri — from, return — tək başına sayılmır). */
    private static final Pattern CODE = Pattern.compile(
            "```|\\bdef\\s+\\w+\\s*\\(|\\bfunction\\s*\\w*\\s*\\(|\\b(public|private|protected|static)\\s+[\\w<>\\[\\]]+\\s+\\w+\\s*\\("
                    + "|#include\\s*<|\\bconsole\\.log\\(|\\bSystem\\.out\\.|\\bprint(f|ln)?\\s*\\(|\\w+\\s*\\([^)]*\\)\\s*\\{"
                    + "|\\bselect\\b[^;]{1,200}\\bfrom\\b[^;]{1,200}\\bwhere\\b|^\\s*(import|from)\\s+[\\w.]+(\\s+import\\b|;)",
            Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
    /** "x = 2y + 3" tipli bərabərliklər. */
    private static final Pattern FORMULA = Pattern.compile("[a-zA-Z]\\s*[=<>]\\s*[-+(]?[a-zA-Z0-9]");
    private static final Pattern WORD = Pattern.compile("[\\p{L}]+");

    private TopicGuard() {
    }

    /** true — model çağırılmasın, {@link #REFUSAL} qaytarılsın. */
    public static boolean offTopic(String message) {
        if (message == null) return false;
        String t = message.strip();
        if (t.isEmpty()) return false;

        // Riyaziyyat və kod: yük daşıma sözü olsa da rədd
        if (count(MATH, t) >= 2 || CODE.matcher(t).find()) return true;

        if (aboutFreight(t)) return false;
        if (count(FORMULA, t) >= 3) return true;   // düstur yığını
        return t.length() > 600;                    // uzun yad mətn (məqalə, tapşırıq, tərcümə üçün mətn)
    }

    static boolean aboutFreight(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        for (String m : MARKERS) {
            if (low.contains(m)) return true;
        }
        Matcher w = WORD.matcher(low);
        while (w.find()) {
            String word = w.group();
            for (String stem : STEMS) {
                if (word.startsWith(stem)) return true;
            }
            for (String s : SHORT) {
                if (word.startsWith(s) && SUFFIXES.contains(word.substring(s.length()))) return true;
            }
        }
        return false;
    }

    private static int count(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int n = 0;
        while (m.find()) n++;
        return n;
    }
}
