package uno.zhuchen.workflow.agent;

import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.state.ValidationReport;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ValidationAgentEvidenceTest {

    @Test
    void appendsDeterministicStaleUnverifiedAndConflictWarnings() {
        LocalDateTime now = LocalDateTime.now();
        FactRecordEntity stale = fact("stale-key", 1, "verified", "fresh",
                now.minusMinutes(1));
        FactRecordEntity unverified = fact("web-key", 1, "unknown", "fresh", null);
        FactRecordEntity conflict = fact("conflict-key", 1, "verified", "conflicting",
                now.plusHours(1));

        ValidationReport adjusted = ValidationAgent.applyEvidenceWarnings(
                ValidationReport.builder().passed(true).warnings(List.of("普通提醒")).build(),
                List.of(stale, unverified, conflict),
                now);

        assertThat(adjusted.getPassed()).isTrue();
        assertThat(adjusted.getWarnings()).containsExactly(
                "普通提醒",
                "evidence:stale:stale-key",
                "evidence:unverified:web-key",
                "evidence:conflict:conflict-key");
    }

    @Test
    void onlyLatestVersionOfLogicalKeyIsEvaluated() {
        LocalDateTime now = LocalDateTime.now();
        FactRecordEntity old = fact("price-key", 1, "unknown", "fresh", null);
        FactRecordEntity latest = fact("price-key", 2, "verified", "fresh",
                now.plusHours(1));

        ValidationReport adjusted = ValidationAgent.applyEvidenceWarnings(
                ValidationReport.builder().passed(true).warnings(List.of()).build(),
                List.of(old, latest),
                now);

        assertThat(adjusted.getWarnings()).isEmpty();
    }

    private static FactRecordEntity fact(String key, int version, String confidence,
                                         String status, LocalDateTime validUntil) {
        FactRecordEntity fact = new FactRecordEntity();
        fact.setLogicalKey(key);
        fact.setVersion(version);
        fact.setConfidence(confidence);
        fact.setValidityStatus(status);
        fact.setValidUntil(validUntil);
        return fact;
    }
}
