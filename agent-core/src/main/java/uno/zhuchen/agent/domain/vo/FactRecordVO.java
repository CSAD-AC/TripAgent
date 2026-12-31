package uno.zhuchen.agent.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
public class FactRecordVO {

    private String id;
    private String logicalKey;
    private Integer version;
    private String factKind;
    private Map<String, Object> scope;
    private Object value;
    private String sourceType;
    private String sourceRef;
    private LocalDateTime fetchedAt;
    private LocalDateTime validUntil;
    private String validityStatus;
    private String confidence;
    private String supersedesFactId;
    private LocalDateTime createdAt;
}
