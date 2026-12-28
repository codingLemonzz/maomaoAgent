package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaSession;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_session 写入及查询参数。 */
@Data
@AutoMapper(target = MaSession.class, reverseConvertGenerate = false)
public class MaSessionBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 主脑Agent ID */
    @NotNull(groups = AddGroup.class)
    private Long mainAgentId;

    /** 会话标题 */
    @Size(max = 255, groups = {AddGroup.class, EditGroup.class})
    private String title;

    /** 虚拟工作区分组名，空串表示未分组。 */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String groupName;

    /** 是否置顶：0 否，1 是。 */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    private String pinned;

    /** 扩展查询参数。 */
    private java.util.Map<String, Object> params = new java.util.HashMap<>();
    /** 无痕会话：1 时不读取或写入个人记忆，默认0。 */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    private String incognito;

}
