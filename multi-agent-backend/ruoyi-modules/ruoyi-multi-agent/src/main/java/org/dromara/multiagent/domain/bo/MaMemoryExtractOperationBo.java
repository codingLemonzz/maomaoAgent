package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import java.io.Serializable;
import java.math.BigDecimal;

/** 网关抽取的一条候选操作，所有字段仍须经过服务端业务校验。 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class MaMemoryExtractOperationBo implements Serializable {
    /** ADD/UPDATE/DELETE/NOOP。 */
    private String action;
    /** 待修改或删除的记忆ID。 */
    private Long memoryId;
    /** 候选内容。 */
    private String content;
    /** 分类。 */
    private String category;
    /** 层级。 */
    private String tier;
    /** 检索关键词。 */
    private String keywords;
    /** 抽取置信度，至少0.75。 */
    private BigDecimal confidence;
    /** 变更原因。 */
    private String reason;
}
