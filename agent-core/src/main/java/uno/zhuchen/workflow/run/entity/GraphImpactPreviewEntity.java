package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_impact_preview")
public class GraphImpactPreviewEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String userId;
    private String baseRunId;
    private String basePlanVersionId;
    private String mutationJson;
    private String impactJson;
    private String baseFingerprint;
    private String graphVersion;
    private LocalDateTime expiresAt;
    private LocalDateTime consumedAt;
    private String consumedByRunId;
    private LocalDateTime createdAt;
}
