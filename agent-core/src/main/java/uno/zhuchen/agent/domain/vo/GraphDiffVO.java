package uno.zhuchen.agent.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GraphDiffVO {

    private String leftRunId;
    private String rightRunId;
    private boolean equal;
    private Map<String, Object> constraints;
    private Map<String, Object> route;
    private Map<String, Object> itinerary;
    private Map<String, Object> budget;
    private Map<String, Object> validation;
    private Map<String, Object> callStats;
}
