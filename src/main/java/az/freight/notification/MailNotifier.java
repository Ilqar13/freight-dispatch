package az.freight.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Müştəriyə e-poçt. Yalnız notifications.mail.enabled=true və SMTP (MAIL_HOST...) verilibsə göndərir,
 * yoxsa sakitcə keçir. Göndərmə xətası bildirişi dayandırmır, yalnız log-a düşür.
 */
@Component
public class MailNotifier {

    private static final Logger log = LoggerFactory.getLogger(MailNotifier.class);

    private final ObjectProvider<JavaMailSender> sender;
    private final boolean enabled;
    private final String from;

    public MailNotifier(ObjectProvider<JavaMailSender> sender,
                        @Value("${notifications.mail.enabled:false}") boolean enabled,
                        @Value("${notifications.mail.from:no-reply@freight.local}") String from) {
        this.sender = sender;
        this.enabled = enabled;
        this.from = from;
    }

    public boolean enabled() {
        return enabled && sender.getIfAvailable() != null;
    }

    public void send(String to, String subject, String text) {
        if (!enabled() || to == null || to.isBlank()) return;
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(to);
            m.setSubject(subject);
            m.setText(text);
            sender.getObject().send(m);
        } catch (RuntimeException e) {
            log.warn("E-poçt göndərilmədi ({}): {}", to, e.getMessage());
        }
    }
}
