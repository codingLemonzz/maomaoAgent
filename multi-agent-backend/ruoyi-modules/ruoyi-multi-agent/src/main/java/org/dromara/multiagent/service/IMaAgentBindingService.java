package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.bo.MaAgentBindingBo;
import org.dromara.multiagent.domain.vo.MaAgentBindingVo;
import java.util.List;

/** Agent 技能、工具及子 Agent 绑定维护。 */
public interface IMaAgentBindingService {
    /** 校验引用并原子替换绑定，空列表清空。 */
    void replaceBindings(Long agentId, List<MaAgentBindingBo> bindings);
    /** 读取 Agent 当前绑定。 */
    List<MaAgentBindingVo> queryByAgent(Long agentId);
}
