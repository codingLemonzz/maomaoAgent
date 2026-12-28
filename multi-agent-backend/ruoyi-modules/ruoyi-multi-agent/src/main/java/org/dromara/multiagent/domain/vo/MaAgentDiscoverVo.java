package org.dromara.multiagent.domain.vo;

import lombok.Data;
import tools.jackson.databind.JsonNode;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 外部服务的发现结果，可用于回填注册表单。 */
@Data
public class MaAgentDiscoverVo implements Serializable {
    /** 建议的服务名称。 */
    private String agentName;
    /** 能力说明。 */
    private String description;
    /** Agent Card 原始 JSON。 */
    private String agentCardJson;
    /** 发现的 MCP 工具。 */
    private JsonNode tools;
    /** 是否通过协议探测。 */
    private boolean reachable;
    /** UP / DOWN。 */
    private String healthStatus;
    /** 最近检查时间。 */
    private LocalDateTime lastCheckTime;
}
