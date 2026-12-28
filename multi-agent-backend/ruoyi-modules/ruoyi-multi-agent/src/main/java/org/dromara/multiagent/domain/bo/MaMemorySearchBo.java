package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.io.Serializable;

/** 内部记忆检索条件，不接收 userId。 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class MaMemorySearchBo implements Serializable {
    /** 查询文本。 */
    @Size(max = 500)
    private String query;
    /** 可选分类。 */
    private String category;
    /** 返回条数，硬上限20。 */
    private Integer limit;
}
