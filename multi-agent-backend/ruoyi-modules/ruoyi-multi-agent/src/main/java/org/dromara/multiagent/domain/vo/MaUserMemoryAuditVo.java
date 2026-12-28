package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaUserMemoryAudit;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 个人记忆响应视图。 */
@Data
@AutoMapper(target = MaUserMemoryAudit.class)
public class MaUserMemoryAuditVo implements Serializable {
    /** 主键ID。 */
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

    /** 创建时间。 */
    private LocalDateTime createTime;

}
