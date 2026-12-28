package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/** 从指定消息起截断后续轮次（用于重新生成或编辑重发）。 */
@Data
public class MaSessionTruncateBo implements Serializable {
    @NotNull
    private Long fromMessageId;
}
