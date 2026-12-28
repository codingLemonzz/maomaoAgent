package org.dromara.multiagent.domain.vo;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class MaDefaultMainAgentVo {
    private Long id;
    private String targetType;
    private Long targetId;
    private Long agentId;
    private Integer priority;
    private String remark;
    private String targetName;
    private String agentName;
    private String agentCode;
    private LocalDateTime updateTime;
    private String visibleWarning;
}
