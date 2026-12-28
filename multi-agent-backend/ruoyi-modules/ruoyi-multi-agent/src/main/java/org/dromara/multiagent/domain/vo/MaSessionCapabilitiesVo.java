package org.dromara.multiagent.domain.vo;

import java.io.Serializable;
import java.util.List;

/** 当前员工获授权的工作台技能、子 Agent 与可选模型清单。 */
public record MaSessionCapabilitiesVo(List<MaSkillCapabilityVo> skills,
                                      List<MaSubagentCapabilityVo> subagents,
                                      List<String> models,
                                      List<MaModelOptionVo> modelItems) implements Serializable {
}
