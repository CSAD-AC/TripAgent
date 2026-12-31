package uno.zhuchen.workflow.run;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.state.BudgetPlan;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphArtifactCodecTest {

    private ObjectMapper objectMapper;
    private GraphArtifactCodec codec;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        codec = new GraphArtifactCodec(
                objectMapper,
                new NodeFingerprintService(),
                new PlanEntityIdentityService()
        );
    }

    @Test
    void roundTripsAllTypedNodeOutputs() throws Exception {
        Constraints constraints = constraints();
        RouteResult route = route();
        List<DayPlan> days = List.of(day());
        BudgetPlan budget = BudgetPlan.of(new LinkedHashMap<>(Map.of("交通", 553)), 5000);
        ValidationReport validation = ValidationReport.builder()
                .passed(true).failures(List.of()).warnings(List.of("预算充足")).build();

        Map<String, Object> manager = codec.decode("manager",
                codec.encode("manager", Map.of(TripPlanningStateKeys.CONSTRAINTS, constraints)));
        assertInstanceOf(Constraints.class, manager.get(TripPlanningStateKeys.CONSTRAINTS));

        Map<String, Object> routeOut = codec.decode("route",
                codec.encode("route", Map.of(TripPlanningStateKeys.WORKER_ROUTE, route)));
        assertInstanceOf(RouteResult.class, routeOut.get(TripPlanningStateKeys.WORKER_ROUTE));

        Map<String, Object> itineraryOut = codec.decode("itinerary",
                codec.encode("itinerary", Map.of(TripPlanningStateKeys.WORKER_ITINERARY, days)));
        assertInstanceOf(List.class, itineraryOut.get(TripPlanningStateKeys.WORKER_ITINERARY));
        assertInstanceOf(DayPlan.class,
                ((List<?>) itineraryOut.get(TripPlanningStateKeys.WORKER_ITINERARY)).get(0));

        Map<String, Object> budgetOut = codec.decode("budget",
                codec.encode("budget", Map.of(TripPlanningStateKeys.WORKER_BUDGET, budget)));
        assertInstanceOf(BudgetPlan.class, budgetOut.get(TripPlanningStateKeys.WORKER_BUDGET));

        Map<String, Object> validationOut = codec.decode("validation",
                codec.encode("validation", Map.of(TripPlanningStateKeys.VALIDATION_REPORT, validation)));
        assertInstanceOf(ValidationReport.class,
                validationOut.get(TripPlanningStateKeys.VALIDATION_REPORT));
    }

    @Test
    void encodedItineraryContainsStableEntityIds() throws Exception {
        Map<String, Object> output = Map.of(TripPlanningStateKeys.WORKER_ITINERARY, List.of(day()));
        JsonNode first = objectMapper.readTree(codec.encode("itinerary", output));
        JsonNode second = objectMapper.readTree(codec.encode("itinerary", output));
        JsonNode dayFirst = first.path(TripPlanningStateKeys.WORKER_ITINERARY).get(0);
        JsonNode daySecond = second.path(TripPlanningStateKeys.WORKER_ITINERARY).get(0);

        assertTrue(dayFirst.path("dayId").asText().startsWith("day-"));
        assertEquals(dayFirst.path("dayId").asText(), daySecond.path("dayId").asText());
        assertEquals(
                dayFirst.path("pois").get(0).path("activityId").asText(),
                daySecond.path("pois").get(0).path("activityId").asText()
        );
    }

    @Test
    void fingerprintIgnoresRuntimeMetadataButChangesWithTypedInput() {
        Constraints before = constraints();
        Constraints after = constraints();
        after.setBudget(4000);

        Map<String, Object> first = new LinkedHashMap<>();
        first.put(TripPlanningStateKeys.INPUT_RAW_REQUEST, "plan");
        first.put(TripPlanningStateKeys.CONSTRAINTS, before);
        first.put("generatedAt", "2026-12-18T10:00:00");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put(TripPlanningStateKeys.INPUT_RAW_REQUEST, "plan");
        second.put(TripPlanningStateKeys.CONSTRAINTS, after);
        second.put("generatedAt", "2026-12-18T11:00:00");

        assertEquals(
                codec.fingerprintForState("route", first),
                codec.fingerprintForState("route", second)
        );
        after.setDestination("上海");
        Map<String, Object> third = new LinkedHashMap<>(second);
        third.put(TripPlanningStateKeys.CONSTRAINTS, after);
        org.junit.jupiter.api.Assertions.assertNotEquals(
                codec.fingerprintForState("route", first),
                codec.fingerprintForState("route", third)
        );
    }

    private static Constraints constraints() {
        Constraints constraints = new Constraints();
        constraints.setDestination("北京");
        constraints.setDays(3);
        constraints.setBudget(5000);
        constraints.setCompanions(2);
        constraints.setPreferences(new ArrayList<>(List.of("文化")));
        constraints.setSoftRequirements(new ArrayList<>(List.of("去故宫")));
        return constraints;
    }

    private static RouteResult route() {
        RouteResult route = new RouteResult();
        RouteResult.RouteSegment segment = new RouteResult.RouteSegment();
        segment.setMode("train");
        segment.setFrom("北京南");
        segment.setTo("上海虹桥");
        segment.setCost(553);
        segment.setDurationMin(276);
        segment.setDescription("G1234 参考价");
        route.setSegments(List.of(segment));
        route.setTotalCost(553);
        route.setTotalDurationMin(276);
        route.setSummary("高铁");
        return route;
    }

    private static DayPlan day() {
        DayPlan day = new DayPlan();
        day.setDayIndex(1);
        day.setPois(List.of(
                new DayPlan.PoiActivity("故宫", "attraction", 180, 60, "参考价")));
        return day;
    }
}
