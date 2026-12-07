package az.freight.exceptionHandler;

import java.io.IOException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientGoneTest {

    @Test
    void recognisesDisconnects() {
        assertThat(GlobalExceptionHandler.clientGone(
                new IOException("An established connection was aborted by the software in your host machine"))).isTrue();
        assertThat(GlobalExceptionHandler.clientGone(new RuntimeException(new IOException("Broken pipe")))).isTrue();
        assertThat(GlobalExceptionHandler.clientGone(new IOException("Disk full"))).isFalse();
        assertThat(GlobalExceptionHandler.clientGone(new IllegalStateException("x"))).isFalse();
    }
}
