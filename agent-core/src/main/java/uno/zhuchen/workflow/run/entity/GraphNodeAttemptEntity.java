package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_node_attempt")
public class GraphNodeAttemptEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String invocationId;
    private Integer attemptNo;
    private String status;
    private String modelName;
    private String promptVersion;
    private String tokenUsageJson;
    private Long durationMs;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
