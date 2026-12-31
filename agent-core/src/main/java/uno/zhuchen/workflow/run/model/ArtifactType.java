package uno.zhuchen.workflow.run.model;

public enum ArtifactType {
    CONSTRAINTS("constraints"),
    ROUTE("route"),
    ITINERARY("itinerary"),
    BUDGET("budget"),
    VALIDATION("validation"),
    REPORT("report");

    private final String value;

    ArtifactType(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static ArtifactType fromValue(String value) {
        for (ArtifactType type : values()) {
            if (type.value.equals(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("未知 artifactType: " + value);
    }
}
