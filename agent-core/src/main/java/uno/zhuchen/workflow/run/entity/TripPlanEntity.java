package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("trip_plan")
public class TripPlanEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String userId;
    private String conversationId;
    private String title;
    private String currentVersionId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
}
