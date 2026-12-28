package org.dromara.multiagent.domain.bo;

import lombok.Data;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class MaAgentPublishBo {
    private String enabled;
    private List<String> protocols;
    private Long runAsUserId;
    private Integer rateLimitRpm;
    private LocalDateTime expireTime;
    private String remark;
}
