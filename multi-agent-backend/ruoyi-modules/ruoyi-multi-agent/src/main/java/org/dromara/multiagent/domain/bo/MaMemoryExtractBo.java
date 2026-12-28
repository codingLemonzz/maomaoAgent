package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import java.io.Serializable;
import java.util.List;

/** 批量抽取结果。用户与会话身份只取自已验签凭证。 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class MaMemoryExtractBo implements Serializable {
    /** 候选变更，服务端每轮最多应用3条。 */
    private List<MaMemoryExtractOperationBo> operations;
}
