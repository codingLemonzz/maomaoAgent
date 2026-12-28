package org.dromara.multiagent.domain.vo;

import lombok.Data;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.List;

@Data
public class MaAgentPublishVo {
    private String enabled;
    private List<String> protocols;
    private Long runAsUserId;
    private Integer rateLimitRpm;
    private LocalDateTime expireTime;
    private String remark;
    private Long agentId;
    private String agentCode;
    private String agentName;
    private String agentType;
    private Boolean hasApiKey;
    private String apiKeyPrefix;
    private String plainApiKey;
    private String runAsUserName;
    private Map<String, String> endpoints;
}
