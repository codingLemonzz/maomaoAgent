package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** ma_user_memory_audit 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ma_user_memory_audit", excludeProperty = {"createDept", "createBy", "updateBy", "updateTime"})
public class MaUserMemoryAudit extends BaseEntity {
    /** 主键ID。 */
    @TableId
    private Long id;

    /** 所属员工ID。 */
    private Long userId;

    /** 关联记忆ID。 */
    private Long memoryId;

    /** 动作：ADD/UPDATE/DELETE/ROLLBACK。 */
    private String action;

    /** 变更来源。 */
    private String sourceType;

    /** 关联会话ID。 */
    private Long sourceSessionId;

    /** 变更前内容。 */
    private String beforeContent;

    /** 变更后内容。 */
    private String afterContent;

    /** 变更前分类。 */
    private String beforeCategory;

    /** 变更后分类。 */
    private String afterCategory;

    /** 变更前层级。 */
    private String beforeTier;

    /** 变更后层级。 */
    private String afterTier;

    /** 变更说明。 */
    private String reason;

}
