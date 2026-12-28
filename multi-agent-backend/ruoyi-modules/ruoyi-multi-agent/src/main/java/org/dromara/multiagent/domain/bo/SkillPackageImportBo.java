package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.*;
import lombok.Data;

/** 单技能包导入的可选表单覆盖项。 */
@Data
public class SkillPackageImportBo {
    /** 覆盖技能标识。 */
    @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$")
    @Size(max = 64)
    private String skillKey;
    /** 覆盖技能名称。 */
    @Size(max = 100)
    private String skillName;
    /** 覆盖版本。 */
    @Size(max = 32)
    private String version;
    /** 覆盖路由描述。 */
    @Size(max = 1000)
    private String description;
    /** 覆盖触发时机。 */
    @Size(max = 1000)
    private String whenToUse;
    /** 覆盖风险等级。 */
    @Pattern(regexp = "LOW|MEDIUM|HIGH")
    private String riskLevel;
    /** 覆盖可见范围，升级时默认保留。 */
    @Pattern(regexp = "ALL|DEPT|ROLE|PRIVATE")
    private String scopeType;
    /** 覆盖启用状态，升级时默认保留。 */
    @Pattern(regexp = "0|1")
    private String status;
    /** 可选备注。 */
    @Size(max = 500)
    private String remark;
    /** 是否允许原地覆盖已有技能。 */
    private boolean overwrite;
}
