package uno.zhuchen.workflow.evidence;

/**
 * Per-node context for the synchronous Graph execution thread. It is opened by
 * BaseAgent and closed in the same try-with-resources block.
 */
public final class GraphToolContext {

    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private GraphToolContext() {
    }

    public static Scope open(String userId, String runId, String nodeId) {
        if (userId == null || userId.isBlank()) {
            return new Scope(null, false);
        }
        return restore(new Context(userId, runId, nodeId));
    }

    /**
     * Restores a captured context on a worker thread. Null means "do not
     * modify the target thread's current context".
     */
    public static Scope restore(Context context) {
        Context previous = CURRENT.get();
        if (context == null) {
            return new Scope(previous, false);
        }
        CURRENT.set(context);
        return new Scope(previous, true);
    }

    public static Context current() {
        return CURRENT.get();
    }

    public record Context(String userId, String runId, String nodeId) {
    }

    public static final class Scope implements AutoCloseable {
        private final Context previous;
        private final boolean changed;
        private boolean closed;

        private Scope(Context previous) {
            this(previous, true);
        }

        private Scope(Context previous, boolean changed) {
            this.previous = previous;
            this.changed = changed;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (!changed) {
                return;
            }
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
