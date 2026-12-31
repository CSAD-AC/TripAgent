package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_run")
public class GraphRunEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String userId;
    private String planId;
    private String basePlanVersionId;
    private String conversationId;
    private String parentRunId;
    private Long forkAfterSeq;
    private String purpose;
    private String graphVersion;
    private String status;
    private String factPolicySnapshotJson;
    private String contextSnapshotJson;
    private String inputJson;
    private String reusePlanJson;
    private String idempotencyKey;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime createdAt;
    private LocalDateTime finishedAt;
}
