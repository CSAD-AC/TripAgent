package uno.zhuchen.agent.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GraphRunDetailVO {

    private String runId;
    private String planId;
    private String basePlanVersionId;
    private String parentRunId;
    private String conversationId;
    private String purpose;
    private String status;
    private String graphVersion;
    private LocalDateTime createdAt;
    private LocalDateTime finishedAt;
    private List<Map<String, Object>> nodes;
}
