package org.dromara.multiagent.domain.vo;

import java.util.List;

/** IDE 文件树及当前包版本。 */
public record SkillFileTreeVo(Long skillId, String skillKey, String packageSha256, long packageSize,
                              boolean hasScripts, List<String> requirements, List<SkillPackageFileVo> files) {
}
