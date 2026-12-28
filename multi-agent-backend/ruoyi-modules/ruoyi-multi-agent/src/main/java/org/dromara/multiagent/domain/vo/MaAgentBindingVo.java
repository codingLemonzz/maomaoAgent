package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaAgentBinding;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_agent_binding 响应视图。 */
@Data
@AutoMapper(target = MaAgentBinding.class)
public class MaAgentBindingVo implements Serializable {

    /** 主键ID */
    private Long id;

    /** 所属Agent ID */
    private Long agentId;

    /** 绑定类型: SKILL / MCP / SUBAGENT */
    private String bindType;

    /** 目标资源ID（ma_skill.id / ma_mcp_server.id / ma_agent.id） */
    private Long targetId;

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;
}
