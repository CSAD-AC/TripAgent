package uno.zhuchen.workflow.run;

import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class PlanEntityIdentityServiceTest {

    private final PlanEntityIdentityService service = new PlanEntityIdentityService();

    @Test
    void activityIdSurvivesTimeCostAndNoteChanges() {
        DayPlan before = day("故宮", 120, 60, "需预约");
        DayPlan after = day("故宮", 150, 80, "建议上午前往");

        Map<String, Object> first = service.enrichItinerary(List.of(before), List.of()).get(0);
        Map<String, Object> second = service.enrichItinerary(List.of(after), List.of()).get(0);

        assertEquals(activityId(first, 0), activityId(second, 0));
    }

    @Test
    void replacingActivityProducesNewStableId() {
        Map<String, Object> first = service.enrichItinerary(
                List.of(day("故宮", 120, 60, "")), List.of()).get(0);
        Map<String, Object> second = service.enrichItinerary(
                List.of(day("天坛", 120, 60, "")), List.of()).get(0);

        assertNotEquals(activityId(first, 0), activityId(second, 0));
        assertEquals(activityId(second, 0),
                activityId(service.enrichItinerary(
                        List.of(day("天坛", 180, 40, "重排")), List.of()).get(0), 0));
    }

    @Test
    void duplicateNamesGetDistinctIdsByOccurrence() {
        DayPlan day = day("故宮", 120, 60, "");
        day.setPois(List.of(
                new DayPlan.PoiActivity("故宮", "attraction", 120, 60, ""),
                new DayPlan.PoiActivity("故宮", "attraction", 90, 0, "")));

        Map<String, Object> enriched = service.enrichItinerary(List.of(day), List.of()).get(0);

        assertNotEquals(activityId(enriched, 0), activityId(enriched, 1));
    }

    @Test
    void routeSegmentIdUsesBusinessKeyNotDescription() {
        RouteResult first = route("G1234", "参考价");
        RouteResult second = route("G1234", "已确认车次");

        assertEquals(
                routeSegmentId(service.enrichRoute(first, null), 0),
                routeSegmentId(service.enrichRoute(second, null), 0)
        );
    }

    private static DayPlan day(String name, int duration, int cost, String note) {
        DayPlan day = new DayPlan();
        day.setDayIndex(1);
        day.setPois(List.of(new DayPlan.PoiActivity(name, "attraction", duration, cost, note)));
        return day;
    }

    private static RouteResult route(String trainNo, String description) {
        RouteResult route = new RouteResult();
        RouteResult.RouteSegment segment = new RouteResult.RouteSegment();
        segment.setMode("train");
        segment.setFrom("北京南");
        segment.setTo("上海虹桥");
        segment.setCost(553);
        segment.setDurationMin(276);
        segment.setDescription(trainNo + "，" + description);
        route.setSegments(List.of(segment));
        route.setTotalCost(553);
        route.setTotalDurationMin(276);
        route.setSummary("高铁");
        return route;
    }

    @SuppressWarnings("unchecked")
    private static String activityId(Map<String, Object> day, int index) {
        List<Map<String, Object>> pois = (List<Map<String, Object>>) day.get("pois");
        return String.valueOf(pois.get(index).get("activityId"));
    }

    @SuppressWarnings("unchecked")
    private static String routeSegmentId(Map<String, Object> route, int index) {
        List<Map<String, Object>> segments = (List<Map<String, Object>>) route.get("segments");
        return String.valueOf(segments.get(index).get("routeSegmentId"));
    }
}
