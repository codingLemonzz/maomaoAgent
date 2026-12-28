package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** ma_user_memory 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ma_user_memory")
public class MaUserMemory extends BaseEntity {
    /** 主键ID。 */
    @TableId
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

    /** 逻辑删除：0正常/1删除。 */
    @TableLogic
    private String delFlag;

}
