package uno.zhuchen.workflow.run.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GraphMutation {

    private GraphMutationType type;
    private String targetEntityId;
    @Builder.Default
    private Map<String, Object> changes = new LinkedHashMap<>();
    private String reason;
}
