package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_skill 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_skill")
public class MaSkill extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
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

    /** 私有技能包存储定位符，仅供后端使用。 */
    private String packageStoragePath;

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

    /** 删除标志（0正常 1删除） */
    @TableLogic
    private String delFlag;

    /** 备注 */
    private String remark;
}
