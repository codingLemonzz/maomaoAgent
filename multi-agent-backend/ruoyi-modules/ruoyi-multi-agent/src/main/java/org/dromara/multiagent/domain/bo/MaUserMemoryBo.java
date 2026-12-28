package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.dromara.multiagent.domain.MaUserMemory;

import java.io.Serializable;
import java.math.BigDecimal;

/** 个人记忆内容与筛选参数；不接收任何用户身份或来源会话字段。 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@AutoMapper(target = MaUserMemory.class, reverseConvertGenerate = false)
public class MaUserMemoryBo implements Serializable {
    /** 记忆ID，内部接口也接受 memoryId。 */
    @JsonAlias("memoryId")
    private Long id;
    /** 原子记忆内容，新增时必填，更新时可省略。 */
    @Size(max = 500)
    private String content;
    /** 分类。 */
    @Pattern(regexp = "PROFILE|PREFERENCE|PROJECT|RULE|FACT")
    private String category;
    /** 层级。 */
    @Pattern(regexp = "CORE|ARCHIVAL")
    private String tier;
    /** 检索关键词。 */
    @Size(max = 512)
    private String keywords;
    /** 置信度。 */
    @DecimalMin("0.00")
    @DecimalMax("1.00")
    private BigDecimal confidence;
    /** 是否置顶。 */
    @Pattern(regexp = "0|1")
    private String pinned;
    /** 状态：0启用/1停用。 */
    @Pattern(regexp = "0|1")
    private String status;
    /** 查询关键词。 */
    @Size(max = 500)
    private String keyword;
    /** 变更原因。 */
    @Size(max = 500)
    private String reason;
}
