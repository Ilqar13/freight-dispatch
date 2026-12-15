package az.freight.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AuditEntityListenerTest {

    private static final String[] NAMES = {"plate", "lat", "lon", "version", "passwordHash", "insuranceExpiry", "notes"};

    @Test
    void recordsOnlyMeaningfulChangesAndHidesSecrets() {
        Object[] before = {"10-AA-100", 40.1, 49.1, 3L, "hash-old", LocalDate.of(2026, 1, 1), "köhnə"};
        Object[] after = {"10-AA-101", 40.2, 49.2, 4L, "hash-new", LocalDate.of(2027, 1, 1), "köhnə"};
        Map<String, Map<String, Object>> d = AuditEntityListener.diff(NAMES, before, after, new int[]{0, 1, 2, 3, 4, 5});

        assertThat(d).containsOnlyKeys("plate", "passwordHash", "insuranceExpiry");
        assertThat(d.get("plate")).containsEntry("from", "10-AA-100").containsEntry("to", "10-AA-101");
        assertThat(d.get("insuranceExpiry")).containsEntry("to", "2027-01-01");
        assertThat(d.get("passwordHash").values()).allMatch(v -> String.valueOf(v).startsWith("***"));
    }

    @Test
    void gpsOnlyUpdateProducesNoEntry() {
        Object[] before = {"10-AA-100", 40.1, 49.1, 3L, "h", null, null};
        Object[] after = {"10-AA-100", 40.5, 49.5, 3L, "h", null, null};
        assertThat(AuditEntityListener.diff(NAMES, before, after, new int[]{1, 2})).isEmpty();
    }

    @Test
    void withoutDirtyIndexesComparesEverything() {
        Object[] before = {"A", 0.0, 0.0, 1L, "h", null, "x"};
        Object[] after = {"A", 0.0, 0.0, 1L, "h", null, "y"};
        assertThat(AuditEntityListener.diff(NAMES, before, after, null)).containsOnlyKeys("notes");
    }
}
