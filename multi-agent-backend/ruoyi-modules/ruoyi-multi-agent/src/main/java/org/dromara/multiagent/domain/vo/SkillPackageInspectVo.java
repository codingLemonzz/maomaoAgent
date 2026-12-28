package org.dromara.multiagent.domain.vo;

import lombok.Data;
import java.util.List;

/** 导入预览与从 SKILL.md 提取的元数据。 */
@Data
public class SkillPackageInspectVo {
    /** 规范化的技能唯一标识。 */
    private String skillKey;
    /** 技能显示名称。 */
    private String skillName;
    /** 包版本。 */
    private String version;
    /** 路由描述。 */
    private String description;
    /** 触发时机。 */
    private String whenToUse;
    /** 完整 SKILL.md 文本。 */
    private String skillMdContent;
    /** 根据脚本文件推断的风险等级。 */
    private String suggestedRiskLevel;
    /** 是否包含脚本。 */
    private boolean hasScripts;
    /** 规范化 ZIP 字节数。 */
    private long packageSize;
    /** 规范化 ZIP 摘要。 */
    private String packageSha256;
    /** 同标识已有技能的 ID。 */
    private Long existingSkillId;
    /** 同标识已有技能的版本。 */
    private String existingVersion;
    /** 根目录及 scripts 下的依赖声明。 */
    private List<String> requirements;
    /** 规范化文件清单。 */
    private List<SkillPackageFileVo> files;
}
