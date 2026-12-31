package uno.zhuchen.workflow.run;

import org.springframework.stereotype.Component;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Component
public class PlanEntityIdentityService {

    private static final Pattern SPACE_OR_PUNCTUATION =
            Pattern.compile("[\\s，。！？、；：,.;:!?（）()\\[\\]{}<>《》“”\"'·_-]+");

    public List<Map<String, Object>> enrichItinerary(List<DayPlan> days, List<DayPlan> previous) {
        if (days == null) {
            return List.of();
        }
        List<DayPlan> sorted = new ArrayList<>(days);
        sorted.sort((left, right) -> Integer.compare(
                left.getDayIndex() == null ? 0 : left.getDayIndex(),
                right.getDayIndex() == null ? 0 : right.getDayIndex()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (DayPlan day : sorted) {
            Map<String, Object> dayMap = new LinkedHashMap<>();
            int dayIndex = day.getDayIndex() == null ? 1 : day.getDayIndex();
            dayMap.put("dayId", day.getDayId() == null
                    ? "day-" + stableHash(dayIndex + ":" + value(day.getDate())) : day.getDayId());
            dayMap.put("dayIndex", dayIndex);
            dayMap.put("date", day.getDate());
            dayMap.put("weather", day.getWeather());
            dayMap.put("dining", day.getDining());
            dayMap.put("accommodation", day.getAccommodation());

            List<Map<String, Object>> pois = new ArrayList<>();
            Map<String, Integer> occurrences = new LinkedHashMap<>();
            if (day.getPois() != null) {
                for (DayPlan.PoiActivity poi : day.getPois()) {
                    String baseKey = dayIndex + "|" + normalize(poi.getType())
                            + "|" + normalize(poi.getName());
                    int occurrence = occurrences.merge(baseKey, 1, Integer::sum);
                    Map<String, Object> poiMap = new LinkedHashMap<>();
                    poiMap.put("activityId", poi.getActivityId() == null
                            ? "activity-" + stableHash(baseKey + "#" + occurrence) : poi.getActivityId());
                    poiMap.put("name", poi.getName());
                    poiMap.put("type", poi.getType());
                    poiMap.put("durationMin", poi.getDurationMin());
                    poiMap.put("cost", poi.getCost());
                    poiMap.put("note", poi.getNote());
                    poiMap.put("locked", Boolean.TRUE.equals(poi.getLocked()));
                    poiMap.put("origin", poi.getOrigin() == null ? "model" : poi.getOrigin());
                    pois.add(poiMap);
                }
            }
            dayMap.put("pois", pois);
            result.add(dayMap);
        }
        return result;
    }

    public Map<String, Object> enrichRoute(RouteResult route, RouteResult previous) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> segments = new ArrayList<>();
        Map<String, Integer> occurrences = new LinkedHashMap<>();
        if (route != null && route.getSegments() != null) {
            for (RouteResult.RouteSegment segment : route.getSegments()) {
                String serviceKey = serviceKey(segment.getDescription());
                String baseKey = normalize(segment.getMode()) + "|" + normalize(segment.getFrom())
                        + "|" + normalize(segment.getTo()) + "|" + serviceKey;
                int occurrence = occurrences.merge(baseKey, 1, Integer::sum);
                Map<String, Object> segmentMap = new LinkedHashMap<>();
                segmentMap.put("routeSegmentId", segment.getRouteSegmentId() == null
                        ? "route-" + stableHash(baseKey + "#" + occurrence) : segment.getRouteSegmentId());
                segmentMap.put("mode", segment.getMode());
                segmentMap.put("from", segment.getFrom());
                segmentMap.put("to", segment.getTo());
                segmentMap.put("cost", segment.getCost());
                segmentMap.put("durationMin", segment.getDurationMin());
                segmentMap.put("description", segment.getDescription());
                segmentMap.put("locked", Boolean.TRUE.equals(segment.getLocked()));
                segmentMap.put("origin", segment.getOrigin() == null ? "model" : segment.getOrigin());
                segments.add(segmentMap);
            }
        }
        result.put("segments", segments);
        result.put("totalCost", route == null ? null : route.getTotalCost());
        result.put("totalDurationMin", route == null ? null : route.getTotalDurationMin());
        result.put("summary", route == null ? null : route.getSummary());
        return result;
    }

    public static String projectedDayId(DayPlan day) {
        int index = day.getDayIndex() == null ? 0 : day.getDayIndex();
        return day.getDayId() == null ? "day-" + index : day.getDayId();
    }

    public static String projectedActivityId(DayPlan day, DayPlan.PoiActivity activity, int position) {
        return activity.getActivityId() == null
                ? projectedDayId(day) + "-activity-" + position : activity.getActivityId();
    }

    public static String projectedRouteId(RouteResult.RouteSegment segment, int position) {
        return segment.getRouteSegmentId() == null ? "route-" + position : segment.getRouteSegmentId();
    }

    private static String serviceKey(String description) {
        if (description == null || description.isBlank()) {
            return "";
        }
        return normalize(description.split("[,，;；\\s]+", 2)[0]);
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        return SPACE_OR_PUNCTUATION.matcher(normalized).replaceAll("");
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String stableHash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String full = HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
            return full.substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
