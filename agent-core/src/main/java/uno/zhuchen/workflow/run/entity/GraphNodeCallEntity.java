package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_node_call")
public class GraphNodeCallEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String invocationId;
    private String attemptId;
    private Integer callIndex;
    private String callType;
    private String provider;
    private String modelOrToolName;
    private String requestHash;
    private String requestJson;
    private String responseJson;
    private String status;
    private Long durationMs;
    private String tokenUsageJson;
    private String errorCode;
    private LocalDateTime createdAt;
}
