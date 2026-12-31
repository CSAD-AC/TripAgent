package uno.zhuchen.workflow.run.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@TableName("fact_record")
public class FactRecordEntity {

    @TableId(type = IdType.INPUT)
    private String id;
    private String userId;
    private String logicalKey;
    private Integer version;
    private String factKind;
    private String scopeJson;
    private String valueJson;
    private String sourceType;
    private String sourceRef;
    private LocalDateTime fetchedAt;
    private LocalDateTime sourceUpdatedAt;
    private LocalDateTime validUntil;
    private String validityStatus;
    private String confidence;
    private String supersedesFactId;
    private LocalDateTime createdAt;
}
