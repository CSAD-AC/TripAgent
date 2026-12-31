package uno.zhuchen.workflow.run.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import uno.zhuchen.workflow.state.Constraints;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GraphLaunchContext {

    private String runId;
    private String planId;
    private String conversationId;
    private String traceId;
    private String rawRequest;
    private String parentRunId;
    private String basePlanVersionId;
    private String purpose;
    @Builder.Default
    private List<GraphMutation> mutations = new ArrayList<>();
    @Builder.Default
    private Map<String, GraphReuseBinding> reuseBindings = new LinkedHashMap<>();
    @Builder.Default
    private Map<String, Map<String, Object>> entityRemovalOutputs = new LinkedHashMap<>();
    private Constraints constraintsOverride;
    private boolean replayed;
}
