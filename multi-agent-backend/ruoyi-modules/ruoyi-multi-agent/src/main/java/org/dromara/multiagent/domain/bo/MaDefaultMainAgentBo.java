package org.dromara.multiagent.domain.bo;

import lombok.Data;

@Data
public class MaDefaultMainAgentBo {
    private Long id;
    private String targetType;
    private Long targetId;
    private Long agentId;
    private Integer priority;
    private String remark;
}
