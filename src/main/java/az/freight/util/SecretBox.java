package az.freight.util;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bazada saxlanan sirlər (məs. 2FA açarı) üçün AES-GCM. Açar APP_SECRET_KEY-dən (SHA-256) alınır.
 * Açar verilməyibsə dəyər "plain:" önəki ilə saxlanır (lokal/dev); prod-da APP_SECRET_KEY təyin edin.
 * Açarı dəyişsəniz köhnə 2FA açarları oxunmaz: işçilər 2FA-nı yenidən quraşdırmalıdır.
 */
@Component
public class SecretBox {

    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public SecretBox(@Value("${app.secret-key:}") String secret) {
        this.key = secret == null || secret.isBlank() ? null : new SecretKeySpec(sha256(secret), "AES");
    }

    public String seal(String plain) {
        if (plain == null) return null;
        if (key == null) return "plain:" + plain;
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return "gcm:" + Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array());
        } catch (Exception e) {
            throw new IllegalStateException("Şifrələmə alınmadı", e);
        }
    }

    public String open(String sealed) {
        if (sealed == null) return null;
        if (sealed.startsWith("plain:")) return sealed.substring(6);
        if (!sealed.startsWith("gcm:") || key == null) return null;
        try {
            byte[] all = Base64.getDecoder().decode(sealed.substring(4));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;   // açar dəyişib və ya qeyd korlanıb
        }
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
