package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("graph_event")
public class GraphEventEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String runId;
    private Long seq;
    private String eventType;
    private String payloadJson;
    private LocalDateTime createdAt;
}
