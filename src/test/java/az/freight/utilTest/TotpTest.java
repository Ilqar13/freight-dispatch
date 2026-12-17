package az.freight.utilTest;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.util.SecretBox;
import az.freight.util.Totp;
import org.junit.jupiter.api.Test;

class TotpTest {

    /** RFC 6238 test vektoru: sirr "12345678901234567890", T=59 s → 94287082 (son 6 rəqəm). */
    private static final String RFC_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void matchesRfcVector() {
        assertThat(Totp.code(RFC_SECRET, Totp.step(59))).isEqualTo("287082");
        assertThat(Totp.code(RFC_SECRET, Totp.step(1111111109))).isEqualTo("081804");
    }

    @Test
    void acceptsNeighbourStepsAndRejectsReplay() {
        long now = 1_800_000_000L;
        String prev = Totp.code(RFC_SECRET, Totp.step(now) - 1);
        assertThat(Totp.verify(RFC_SECRET, prev, now, null)).isEqualTo(Totp.step(now) - 1);
        assertThat(Totp.verify(RFC_SECRET, prev, now, Totp.step(now) - 1)).isEqualTo(-1);   // eyni kod ikinci dəfə
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, Totp.step(now) - 3), now, null)).isEqualTo(-1);
        assertThat(Totp.verify(RFC_SECRET, "12a456", now, null)).isEqualTo(-1);
    }

    @Test
    void newSecretsAreUsable() {
        String s = Totp.newSecret();
        assertThat(s).hasSize(32).matches("[A-Z2-7]+");
        long now = 1_800_000_000L;
        assertThat(Totp.verify(s, Totp.code(s, Totp.step(now)), now, null)).isEqualTo(Totp.step(now));
        assertThat(Totp.otpauthUrl("Freight Dispatch", "a@b.az", s)).startsWith("otpauth://totp/Freight%20Dispatch:a%40b.az?secret=");
    }

    @Test
    void secretBoxEncryptsWithKeyAndRoundTrips() {
        SecretBox box = new SecretBox("test-key");
        String sealed = box.seal("ABC");
        assertThat(sealed).startsWith("gcm:").doesNotContain("ABC");
        assertThat(box.open(sealed)).isEqualTo("ABC");
        assertThat(new SecretBox("başqa").open(sealed)).isNull();
        assertThat(new SecretBox("").open(new SecretBox("").seal("X"))).isEqualTo("X");
    }
}
