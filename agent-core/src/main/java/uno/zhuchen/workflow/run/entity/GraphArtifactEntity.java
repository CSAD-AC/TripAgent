package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_artifact")
public class GraphArtifactEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String runId;
    private String invocationId;
    private String nodeId;
    private String artifactType;
    private String schemaVersion;
    private String contentHash;
    private String payloadJson;
    private String evidenceRefsJson;
    private String assumptionsJson;
    private LocalDateTime createdAt;
}
