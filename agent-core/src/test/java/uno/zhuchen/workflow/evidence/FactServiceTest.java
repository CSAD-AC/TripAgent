package uno.zhuchen.workflow.evidence;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uno.zhuchen.workflow.run.NodeFingerprintService;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.mapper.FactRecordMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FactServiceTest {

    @Mock
    private FactRecordMapper factMapper;

    private FactService service;
    private List<FactRecordEntity> stored;

    @BeforeEach
    void setUp() {
        stored = new ArrayList<>();
        lenient().when(factMapper.insert(any(FactRecordEntity.class))).thenAnswer(invocation -> {
            FactRecordEntity entity = invocation.getArgument(0);
            stored.add(entity);
            return 1;
        });
        lenient().when(factMapper.selectList(any())).thenAnswer(invocation -> new ArrayList<>(stored));
        service = new FactService(factMapper, new ObjectMapper().findAndRegisterModules(),
                new NodeFingerprintService());
    }

    @Test
    void sameUserAndLogicalKeyAppendVersions() {
        FactRecordEntity first = service.captureToolResult(
                "u-1", "run-1", "route", "amapDrivingRoute",
                "{\"origin\":\"A\",\"destination\":\"B\"}", "{\"duration\":30}");
        FactRecordEntity second = service.captureToolResult(
                "u-1", "run-2", "route", "amapDrivingRoute",
                "{\"origin\":\"A\",\"destination\":\"B\"}", "{\"duration\":35}");

        assertThat(first.getVersion()).isEqualTo(1);
        assertThat(second.getVersion()).isEqualTo(2);
        assertThat(second.getSupersedesFactId()).isEqualTo(first.getId());
        assertThat(second.getLogicalKey()).isEqualTo(first.getLogicalKey());
        assertThat(second.getConfidence()).isEqualTo("verified");
    }

    @Test
    void factsAreInvisibleAcrossUsers() {
        service.captureToolResult("u-1", "run-1", "route", "amapDrivingRoute",
                "{\"origin\":\"A\"}", "{\"duration\":30}");
        service.captureToolResult("u-2", "run-2", "route", "amapDrivingRoute",
                "{\"origin\":\"A\"}", "{\"duration\":99}");

        assertThat(service.listFacts("u-1", null, 20))
                .allMatch(fact -> "u-1".equals(fact.getUserId()));
        assertThat(service.listFacts("u-1", null, 20)).hasSize(1);
    }

    @Test
    void webSearchIsNeverVerified() {
        FactRecordEntity fact = service.captureToolResult(
                "u-1", "run-1", "itinerary", "webSearch",
                "{\"query\":\"opening hours\"}", "[{\"title\":\"unknown source\"}]");

        assertThat(fact.getFactKind()).isEqualTo("general");
        assertThat(fact.getSourceType()).isEqualTo("web_evidence");
        assertThat(fact.getConfidence()).isEqualTo("unknown");
        assertThat(fact.getValidUntil()).isNull();
    }

    @Test
    void staleStatusIsComputedDynamicallyButStableFactStaysFresh() {
        FactRecordEntity expired = service.recordManualFact(
                "u-1", FactKind.PRICE, "price:hotel", Map.of("city", "北京"),
                Map.of("amount", 300), "official_document:hotel-rate",
                LocalDateTime.now().minusMinutes(1));
        FactRecordEntity stable = service.recordManualFact(
                "u-1", FactKind.OPENING_HOURS, "opening:museum", Map.of("city", "北京"),
                Map.of("open", "09:00"), "official_document:museum",
                null);

        List<FactRecordEntity> facts = service.listFacts("u-1", null, 20);

        assertThat(facts).filteredOn(fact -> fact.getId().equals(expired.getId()))
                .singleElement()
                .extracting(FactRecordEntity::getValidityStatus)
                .isEqualTo("stale");
        assertThat(facts).filteredOn(fact -> fact.getId().equals(stable.getId()))
                .singleElement()
                .extracting(FactRecordEntity::getValidityStatus)
                .isEqualTo("fresh");
    }

    @Test
    void policyDistinguishesLiveToolsFromWebEvidence() {
        assertThat(FactPolicy.kindOfTool("amapDrivingRoute"))
                .isEqualTo(FactKind.ROUTE_DURATION);
        assertThat(FactPolicy.confidenceOfTool("amapWeather"))
                .isEqualTo(FactConfidence.VERIFIED);
        assertThat(FactPolicy.confidenceOfTool("ticketQuery"))
                .isEqualTo(FactConfidence.VERIFIED);
        assertThat(FactPolicy.confidenceOfTool("webSearch"))
                .isEqualTo(FactConfidence.UNKNOWN);
        assertThat(FactPolicy.validUntil(FactKind.GENERAL, "webSearch", LocalDateTime.now()))
                .isNull();
    }
}
