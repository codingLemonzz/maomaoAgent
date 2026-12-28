package org.dromara.multiagent.domain.vo;

import java.io.Serializable;

/** 员工技能自动补全条目，仅包含展示字段。 */
public record MaSkillCapabilityVo(Long id, String skillKey, String skillName, String description) implements Serializable {
}
