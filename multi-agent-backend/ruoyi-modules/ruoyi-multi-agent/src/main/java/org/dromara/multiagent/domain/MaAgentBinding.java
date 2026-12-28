package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_agent_binding 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ma_agent_binding", excludeProperty = {"updateBy", "updateTime"})
public class MaAgentBinding extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** 所属Agent ID */
    private Long agentId;

    /** 绑定类型: SKILL / MCP / SUBAGENT */
    private String bindType;

    /** 目标资源ID（ma_skill.id / ma_mcp_server.id / ma_agent.id） */
    private Long targetId;
}
