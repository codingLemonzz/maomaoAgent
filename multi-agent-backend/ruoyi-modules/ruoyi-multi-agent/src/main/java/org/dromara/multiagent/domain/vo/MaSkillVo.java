package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaSkill;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_skill 响应视图。 */
@Data
@AutoMapper(target = MaSkill.class)
public class MaSkillVo implements Serializable {

    /** 主键ID */
    private Long id;

    /** 技能唯一标识（kebab-case，符合 dsh-skill 命名规范） */
    private String skillKey;

    /** 技能名称 */
    private String skillName;

    /** 路由描述（给模型判断是否加载） */
    private String description;

    /** 触发时机说明 */
    private String whenToUse;

    /** SKILL.md 正文指令 */
    private String skillMdContent;

    /** 附带脚本/资源压缩包 sys_oss.oss_id */
    private Long packageOssId;

    /** 技能包 SHA-256。 */
    private String packageSha256;

    /** 技能包字节大小。 */
    private Long packageSize;

    /** 是否包含可执行脚本（1是 0否）。 */
    private String hasScripts;

    /** 是否允许使用内置联网抓取 web_fetch（1是 0否）。 */
    private String allowWebFetch;

    /** 技能包文件清单 JSON。 */
    private String fileManifestJson;

    /** 版本号 */
    private String version;

    /** 风险等级: LOW / MEDIUM / HIGH */
    private String riskLevel;

    /** 可见范围: ALL / DEPT / ROLE / PRIVATE */
    private String scopeType;

    /** 状态（0正常 1停用） */
    private String status;

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新者 */
    private Long updateBy;

    /** 更新时间 */
    private LocalDateTime updateTime;

    /** 备注 */
    private String remark;
}
