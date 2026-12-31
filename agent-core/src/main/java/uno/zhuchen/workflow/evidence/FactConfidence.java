package uno.zhuchen.workflow.evidence;

public enum FactConfidence {
    VERIFIED,
    ESTIMATED,
    UNKNOWN;

    public String value() {
        return name().toLowerCase();
    }
}
