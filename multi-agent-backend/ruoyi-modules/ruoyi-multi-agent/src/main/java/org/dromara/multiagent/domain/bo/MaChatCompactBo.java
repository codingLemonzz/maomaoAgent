package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/** 手动触发上下文压缩（/compact）请求参数。 */
@Data
public class MaChatCompactBo implements Serializable {
    @NotNull
    private Long sessionId;

    @Size(max = 100)
    private String modelName;
}
