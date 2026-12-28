package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaResourceAuth;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_resource_auth 写入及查询参数。 */
@Data
@AutoMapper(target = MaResourceAuth.class, reverseConvertGenerate = false)
public class MaResourceAuthBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 资源类型: AGENT / SKILL / MCP / MODEL */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String resourceType;

    /** 资源ID */
    private Long resourceId;

    /** 授权对象类型: DEPT / ROLE / USER */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String targetType;

    /** 授权对象ID（dept_id / role_id / user_id） */
    private Long targetId;
}
