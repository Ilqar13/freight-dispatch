package az.freight.service.assistant;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Müştərinin son mesajı SADƏ razılıqdırmı ("bəli", "hə, təsdiq edirəm", "ok"). Mesajda razılıq sözlərindən başqa
 * hər hansı söz və ya rəqəm varsa ("hə, amma 8 ton", "bəli, saat 10-da") — razılıq sayılmır: müştəri dəyişiklik
 * istəyir və model layihəni yeniləməlidir. Səhv "xeyr" ucuzdur (model yenidən soruşur), səhv "bəli" baha.
 */
public final class Confirmation {

    private static final Set<String> YES_WORDS = Set.of(
            "bəli", "beli", "hə", "he", "ha", "həə", "hee", "ok", "okay", "okey", "oldu", "olsun", "yaxşı", "yaxsi",
            "təsdiq", "tesdiq", "təsdiqləyirəm", "təsdiqlə", "təsdiqləyin", "edirəm", "edirem", "edin", "et", "elə", "eləyin",
            "göndər", "göndərin", "gonder", "gonderin", "yarat", "yaradın", "yaradin", "razıyam", "raziyam", "razı",
            "düzdür", "duzdur", "düzgündür", "duzgundur", "doğrudur", "dogrudur", "doğru", "düz",
            "hər", "şey", "her", "sey", "zəhmət", "olmasa", "lütfən",
            "xahiş", "sağ", "olun", "çox", "da", "də",
            "да", "подтверждаю", "отправьте", "отправь", "отправляйте", "давай", "хорошо", "ок", "всё", "все", "верно", "правильно",
            "yes", "yep", "sure", "confirm", "confirmed", "go", "ahead", "please", "send", "it", "correct", "all", "good");

    /** "Ləğv edin" yalnız ləğv layihəsinə razılıqdır; sifariş layihəsində bu, imtinadır. */
    private static final Set<String> CANCEL_WORDS = Set.of("ləğv", "legv", "отмени", "отменить", "отменяй", "cancel");

    private static final Set<String> POLITE = Set.of("zəhmət", "olmasa", "lütfən", "xahiş", "sağ", "olun", "çox", "da", "də",
            "please", "hər", "şey", "her", "sey", "edin", "et", "elə", "eləyin", "edirəm", "edirem", "всё", "все", "it", "all");

    private static final Pattern SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final int MAX_WORDS = 8;

    private Confirmation() {
    }

    public static boolean isPlainYes(String message, PendingAction.Kind kind) {
        if (message == null) return false;
        // "TƏSDİQ" → "təsdiq": Locale.ROOT "İ"-ni "i" + birləşən nöqtəyə (U+0307) çevirir, nöqtəni atırıq
        String s = Normalizer.normalize(message, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replace("\u0307", "").trim();
        if (s.isEmpty() || s.length() > 80) return false;
        String[] words = SPLIT.split(s);
        int count = 0;
        boolean affirmative = false;
        for (String w : words) {
            if (w.isEmpty()) continue;
            boolean cancelWord = CANCEL_WORDS.contains(w);
            if (cancelWord && kind != PendingAction.Kind.CANCEL_ORDER) return false;
            if (!cancelWord && !YES_WORDS.contains(w)) return false;
            if (++count > MAX_WORDS) return false;
            // "zəhmət olmasa", "çox sağ olun" kimi nəzakət sözləri tək başına razılıq deyil
            if (!POLITE.contains(w)) affirmative = true;
        }
        return affirmative;
    }
}
