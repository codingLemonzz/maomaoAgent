package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/** 从指定消息分支出新会话的请求参数。 */
@Data
public class MaSessionForkBo implements Serializable {
    /** 分支截断到的消息 ID（含该消息）；为空则复制完整历史。 */
    private Long upToMessageId;

    @Size(max = 255)
    private String title;
}
