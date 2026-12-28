package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/** 运行中插话引导（Steer）请求参数。 */
@Data
public class MaChatSteerBo implements Serializable {
    @NotNull
    private Long sessionId;

    @NotBlank
    @Size(max = 20000)
    private String prompt;
}
