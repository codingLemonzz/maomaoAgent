package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaUserMemory;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.math.BigDecimal;

/** 个人记忆响应视图。 */
@Data
@AutoMapper(target = MaUserMemory.class)
public class MaUserMemoryVo implements Serializable {
    /** 主键ID。 */
    private Long id;

    /** 所属员工ID，仅由可信身份赋值。 */
    private Long userId;

    /** 所属部门ID。 */
    private Long deptId;

    /** 分类：PROFILE/PREFERENCE/PROJECT/RULE/FACT。 */
    private String category;

    /** 层级：CORE/ARCHIVAL。 */
    private String tier;

    /** 原子记忆内容。 */
    private String content;

    /** 检索关键词。 */
    private String keywords;

    /** 置信度。 */
    private BigDecimal confidence;

    /** 来源：MANUAL/AGENT_TOOL/AUTO_EXTRACT。 */
    private String sourceType;

    /** 来源会话ID。 */
    private Long sourceSessionId;

    /** 是否置顶：0/1。 */
    private String pinned;

    /** 召回次数。 */
    private Integer hitCount;

    /** 最近使用时间。 */
    private LocalDateTime lastUsedTime;

    /** 状态：0启用/1停用。 */
    private String status;

    /** 创建时间。 */
    private LocalDateTime createTime;

    /** 更新时间。 */
    private LocalDateTime updateTime;

}
