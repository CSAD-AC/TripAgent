package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_node_invocation")
public class GraphNodeInvocationEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String runId;
    private String nodeId;
    private Integer invocationNo;
    private Integer iterationNo;
    private String invocationKey;
    private String nodeVersion;
    private String inputProjectionJson;
    private String inputFingerprint;
    private String status;
    private String sourceArtifactId;
    private String outputArtifactId;
    private String factVersionIdsJson;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
