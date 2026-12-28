package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_resource_auth 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ma_resource_auth", excludeProperty = {"updateBy", "updateTime"})
public class MaResourceAuth extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** 资源类型: AGENT / SKILL / MCP / MODEL */
    private String resourceType;

    /** 资源ID */
    private Long resourceId;

    /** 授权对象类型: DEPT / ROLE / USER */
    private String targetType;

    /** 授权对象ID（dept_id / role_id / user_id） */
    private Long targetId;
}
