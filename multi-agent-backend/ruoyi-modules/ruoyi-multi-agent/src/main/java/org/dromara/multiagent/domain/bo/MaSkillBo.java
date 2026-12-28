package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaSkill;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_skill 写入及查询参数。 */
@Data
@AutoMapper(target = MaSkill.class, reverseConvertGenerate = false)
public class MaSkillBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 技能唯一标识（kebab-case，符合 dsh-skill 命名规范） */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String skillKey;

    /** 技能名称 */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    private String skillName;

    /** 路由描述（给模型判断是否加载） */
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String description;

    /** 触发时机说明 */
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String whenToUse;

    /** SKILL.md 正文指令 */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    private String skillMdContent;

    /** 附带脚本/资源压缩包 sys_oss.oss_id */
    private Long packageOssId;

    /** 版本号 */
    @Size(max = 32, groups = {AddGroup.class, EditGroup.class})
    private String version;

    /** 风险等级: LOW / MEDIUM / HIGH */
    @Pattern(regexp = "LOW|MEDIUM|HIGH", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String riskLevel;

    /** 可见范围: ALL / DEPT / ROLE / PRIVATE */
    @Pattern(regexp = "ALL|DEPT|ROLE|PRIVATE", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String scopeType;

    /** 是否允许使用内置联网抓取 web_fetch（1是 0否） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String allowWebFetch;

    /** 可选的同步授权列表（编辑/新增时与可见范围原子保存） */
    private java.util.List<@Valid MaResourceAuthBo> authGrants;

    /** 状态（0正常 1停用） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String status;

    /** 备注 */
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String remark;

    /** 扩展查询参数。 */
    private java.util.Map<String, Object> params = new java.util.HashMap<>();
}
