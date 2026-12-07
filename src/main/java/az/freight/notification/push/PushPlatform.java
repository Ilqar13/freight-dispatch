package az.freight.notification.push;

import java.util.Locale;

/** Cihazın platforması: push mesajının formatını müəyyən edir. */
public enum PushPlatform {
    WEB, ANDROID, IOS;

    /** "android", "Android", null → enum (boş = WEB, köhnə veb klientlər platforma göndərmir). */
    public static PushPlatform parse(String s) {
        if (s == null || s.isBlank()) return WEB;
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new az.freight.exception.ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "platform: WEB, ANDROID və ya IOS olmalıdır");
        }
    }
}
