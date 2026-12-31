package uno.zhuchen.workflow.evidence;

import java.util.Locale;

public enum FactKind {
    WEATHER("weather"),
    ROUTE_DURATION("route_duration"),
    TICKET_AVAILABILITY("ticket_availability"),
    OPENING_HOURS("opening_hours"),
    PRICE("price"),
    GENERAL("general");

    private final String value;

    FactKind(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static FactKind from(String value) {
        if (value == null || value.isBlank()) {
            return GENERAL;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (FactKind kind : values()) {
            if (kind.value.equals(normalized) || kind.name().equalsIgnoreCase(normalized)) {
                return kind;
            }
        }
        return GENERAL;
    }
}
