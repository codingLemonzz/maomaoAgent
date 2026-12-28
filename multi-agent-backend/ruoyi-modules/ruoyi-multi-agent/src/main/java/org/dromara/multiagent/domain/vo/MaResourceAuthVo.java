package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaResourceAuth;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_resource_auth 响应视图。 */
@Data
@AutoMapper(target = MaResourceAuth.class)
public class MaResourceAuthVo implements Serializable {

    /** 主键ID */
    private Long id;

    /** 资源类型: AGENT / SKILL / MCP / MODEL */
    private String resourceType;

    /** 资源ID */
    private Long resourceId;

    /** 授权对象类型: DEPT / ROLE / USER */
    private String targetType;

    /** 授权对象ID（dept_id / role_id / user_id） */
    private Long targetId;

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;
}
