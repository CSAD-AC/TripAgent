package uno.zhuchen.workflow.evidence;

public enum FactValidityStatus {
    FRESH,
    STALE,
    CONFLICTING,
    UNAVAILABLE;

    public String value() {
        return name().toLowerCase();
    }
}
