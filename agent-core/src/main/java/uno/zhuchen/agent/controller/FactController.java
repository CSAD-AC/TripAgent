package uno.zhuchen.agent.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uno.zhuchen.agent.common.Result;
import uno.zhuchen.agent.domain.vo.FactRecordVO;
import uno.zhuchen.agent.security.UserPrincipal;
import uno.zhuchen.workflow.evidence.FactService;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/facts")
public class FactController {

    private final FactService factService;
    private final ObjectMapper objectMapper;

    public FactController(FactService factService, ObjectMapper objectMapper) {
        this.factService = factService;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public Result<List<FactRecordVO>> list(
            @RequestParam(required = false) String logicalKey,
            @RequestParam(defaultValue = "50") int limit,
            @AuthenticationPrincipal UserPrincipal user) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit 必须在 1 到 100 之间");
        }
        return Result.success(factService.listFacts(user.userId(), logicalKey, limit)
                .stream()
                .map(this::toVO)
                .toList());
    }

    private FactRecordVO toVO(FactRecordEntity fact) {
        return FactRecordVO.builder()
                .id(fact.getId())
                .logicalKey(fact.getLogicalKey())
                .version(fact.getVersion())
                .factKind(fact.getFactKind())
                .scope(parseMap(fact.getScopeJson()))
                .value(parseObject(fact.getValueJson()))
                .sourceType(fact.getSourceType())
                .sourceRef(fact.getSourceRef())
                .fetchedAt(fact.getFetchedAt())
                .validUntil(fact.getValidUntil())
                .validityStatus(fact.getValidityStatus())
                .confidence(fact.getConfidence())
                .supersedesFactId(fact.getSupersedesFactId())
                .createdAt(fact.getCreatedAt())
                .build();
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private Object parseObject(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return json;
        }
    }
}
