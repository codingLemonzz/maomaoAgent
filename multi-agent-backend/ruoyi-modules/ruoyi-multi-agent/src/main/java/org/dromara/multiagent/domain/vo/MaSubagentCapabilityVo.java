package org.dromara.multiagent.domain.vo;

import java.io.Serializable;

/** 员工子 Agent 自动补全条目，不携带模型提示词和鉴权配置。 */
public record MaSubagentCapabilityVo(Long id, String agentCode, String agentName, String agentType,
                                   String protocol, String description) implements Serializable {
}
