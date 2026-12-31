package uno.zhuchen.workflow.evidence;

import java.time.LocalDateTime;
import java.util.Locale;

/**
 * Central policy for tool-backed facts. TTLs intentionally live here instead
 * of being scattered across individual agents.
 */
public final class FactPolicy {

    private FactPolicy() {
    }

    public static boolean shouldCapture(String toolName) {
        String name = normalize(toolName);
        if (name.isBlank()) {
            return false;
        }
        return !name.contains("askuser")
                && !name.contains("calculator")
                && !name.contains("knowledgesearch")
                && !name.contains("knowledgestats");
    }

    public static FactKind kindOfTool(String toolName) {
        String name = normalize(toolName);
        if (containsAny(name, "ticket", "12306", "train", "station")) {
            return FactKind.TICKET_AVAILABILITY;
        }
        if (containsAny(name, "weather", "forecast")) {
            return FactKind.WEATHER;
        }
        if (containsAny(name, "opening", "openhours", "businesshours")) {
            return FactKind.OPENING_HOURS;
        }
        if (containsAny(name, "price", "cost", "fee")) {
            return FactKind.PRICE;
        }
        if (containsAny(name, "route", "driving", "walking", "bicycling", "transit",
                "geocode", "distance", "direction")) {
            return FactKind.ROUTE_DURATION;
        }
        return FactKind.GENERAL;
    }

    public static FactConfidence confidenceOfTool(String toolName) {
        String name = normalize(toolName);
        if (containsAny(name, "amap", "12306", "ticketquery", "stationquery", "trainroutequery")) {
            return FactConfidence.VERIFIED;
        }
        if (containsAny(name, "websearch", "pagefetch", "search")) {
            return FactConfidence.UNKNOWN;
        }
        return FactConfidence.ESTIMATED;
    }

    public static String sourceTypeOfTool(String toolName) {
        String name = normalize(toolName);
        if (containsAny(name, "websearch", "pagefetch")) {
            return "web_evidence";
        }
        return "live_tool";
    }

    public static LocalDateTime validUntil(FactKind kind,
                                           String toolName,
                                           LocalDateTime fetchedAt) {
        if (fetchedAt == null) {
            return null;
        }
        FactKind safeKind = kind == null ? FactKind.GENERAL : kind;
        return switch (safeKind) {
            case WEATHER -> fetchedAt.plusHours(6);
            case ROUTE_DURATION, PRICE -> fetchedAt.plusHours(24);
            case TICKET_AVAILABILITY -> fetchedAt.plusHours(1);
            case OPENING_HOURS -> fetchedAt.plusDays(30);
            case GENERAL -> null;
        };
    }

    public static FactConfidence confidenceOfSource(String sourceType, String sourceRef) {
        String type = normalize(sourceType);
        String ref = normalize(sourceRef);
        if (containsAny(type, "official", "live_tool") || containsAny(ref, "amap", "12306")) {
            return FactConfidence.VERIFIED;
        }
        if (containsAny(type, "web", "knowledge") || containsAny(ref, "web", "http")) {
            return FactConfidence.UNKNOWN;
        }
        return FactConfidence.ESTIMATED;
    }

    private static boolean containsAny(String value, String... needles) {
        for (String needle : needles) {
            if (value.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace("_", "");
    }
}
