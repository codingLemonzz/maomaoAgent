package org.dromara.multiagent.domain.vo;

import java.io.Serializable;
import java.util.List;

/** 管理员查看的历史会话完整详情（只读）。 */
public record MaAdminSessionDetailVo(
    MaAdminSessionVo session,
    List<MaMessageVo> messages,
    List<MaExecutionTraceVo> traces,
    List<MaSessionFileVo> files
) implements Serializable {
}
