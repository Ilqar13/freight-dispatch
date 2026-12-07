package az.freight.configTest;

import az.freight.config.EnvironmentMarkerAccess;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EnvironmentMarkerTest {

    @Test
    void shortLabels() {
        assertThat(EnvironmentMarkerAccess.label(new String[0])).isEqualTo("default");
        assertThat(EnvironmentMarkerAccess.label(new String[]{"dev", "dev"})).isEqualTo("dev");
    }

    @Test
    void longLabelIsCutButKeepsProd() {
        String[] many = {"dev", "local", "very-long-profile-name-number-one", "another-long-profile-name", "prod"};
        String label = EnvironmentMarkerAccess.label(many);
        assertThat(label.length()).isLessThanOrEqualTo(50);
        assertThat(label).startsWith("prod,");
    }
}
