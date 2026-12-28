package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaAgentBinding;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_agent_binding 写入及查询参数。 */
@Data
@AutoMapper(target = MaAgentBinding.class, reverseConvertGenerate = false)
public class MaAgentBindingBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 所属Agent ID */
    private Long agentId;

    /** 绑定类型: SKILL / MCP / SUBAGENT */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String bindType;

    /** 目标资源ID（ma_skill.id / ma_mcp_server.id / ma_agent.id） */
    private Long targetId;
}
