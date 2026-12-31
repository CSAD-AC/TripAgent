package uno.zhuchen.workflow.run;

import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class NodeFingerprintServiceTest {

    private final NodeFingerprintService service = new NodeFingerprintService();

    @Test
    void fingerprintIsStableAcrossMapInsertionOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("b", 2);
        first.put("a", Map.of("z", 1, "x", 3));
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", Map.of("x", 3, "z", 1));
        second.put("b", 2);

        assertEquals(
                service.fingerprint("route", first, List.of("fact-b", "fact-a")),
                service.fingerprint("route", second, List.of("fact-a", "fact-b"))
        );
    }

    @Test
    void fingerprintChangesWithNodeVersionFactsAndInputs() {
        Map<String, Object> input = Map.of("destination", "北京");
        String base = service.fingerprint("route", input, List.of("fact-1"));

        assertNotEquals(base, service.fingerprint("itinerary", input, List.of("fact-1")));
        assertNotEquals(base, service.fingerprint("route", input, List.of("fact-2")));
        assertNotEquals(base, service.fingerprint("route", Map.of("destination", "上海"), List.of("fact-1")));
    }

    @Test
    void budgetChangesOnlyChangeBudgetProjection() {
        Constraints before = constraints(5000);
        Constraints after = constraints(4000);
        NodeFingerprintService fingerprint = new NodeFingerprintService();

        assertEquals(
                fingerprint.projectInputs("route", Map.of("constraints", before)),
                fingerprint.projectInputs("route", Map.of("constraints", after))
        );
        assertEquals(
                fingerprint.projectInputs("itinerary", Map.of("constraints", before)),
                fingerprint.projectInputs("itinerary", Map.of("constraints", after))
        );
        assertNotEquals(
                fingerprint.projectInputs("budget", Map.of("constraints", before)),
                fingerprint.projectInputs("budget", Map.of("constraints", after))
        );
    }

    @Test
    void preferenceChangesInvalidateItineraryButNotRoute() {
        Constraints before = constraints(5000);
        Constraints after = constraints(5000);
        after.setPreferences(new ArrayList<>(List.of("文化")));

        NodeFingerprintService fingerprint = new NodeFingerprintService();
        assertEquals(
                fingerprint.projectInputs("route", Map.of("constraints", before)),
                fingerprint.projectInputs("route", Map.of("constraints", after))
        );
        assertNotEquals(
                fingerprint.projectInputs("itinerary", Map.of("constraints", before)),
                fingerprint.projectInputs("itinerary", Map.of("constraints", after))
        );
    }

    @Test
    void managerFallbackFingerprintIncludesValidationFeedback() {
        Constraints constraints = constraints(5000);
        Map<String, Object> first = new LinkedHashMap<>();
        first.put(TripPlanningStateKeys.CONSTRAINTS, constraints);
        first.put(TripPlanningStateKeys.CONTROL_ITERATION_COUNT, 1);
        first.put(TripPlanningStateKeys.VALIDATION_REPORT,
                ValidationReport.builder().passed(false).failures(List.of()).warnings(List.of("a")).build());
        Map<String, Object> second = new LinkedHashMap<>(first);
        second.put(TripPlanningStateKeys.VALIDATION_REPORT,
                ValidationReport.builder().passed(false).failures(List.of()).warnings(List.of("b")).build());

        assertNotEquals(
                service.fingerprintForState("manager", first, List.of()),
                service.fingerprintForState("manager", second, List.of())
        );
    }

    private static Constraints constraints(int budget) {
        Constraints constraints = new Constraints();
        constraints.setDestination("北京");
        constraints.setDays(3);
        constraints.setBudget(budget);
        constraints.setCompanions(2);
        constraints.setPreferences(new ArrayList<>(List.of("美食")));
        constraints.setSoftRequirements(new ArrayList<>(List.of("必须去环球影城")));
        return constraints;
    }
}
