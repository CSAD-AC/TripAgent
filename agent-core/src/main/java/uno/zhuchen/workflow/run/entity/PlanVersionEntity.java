package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("plan_version")
public class PlanVersionEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String planId;
    private String userId;
    private Integer versionNo;
    private String parentVersionId;
    private String createdByRunId;
    private String artifactRefsJson;
    private String summaryJson;
    private String status;
    private LocalDateTime createdAt;
}
