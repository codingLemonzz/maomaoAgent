package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.dromara.multiagent.domain.MaUserMemorySetting;
import java.io.Serializable;

/** 当前用户的个人记忆设置，身份由登录上下文提供。 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@AutoMapper(target = MaUserMemorySetting.class, reverseConvertGenerate = false)
public class MaUserMemorySettingBo implements Serializable {
    /** 记忆总开关。 */
    @Pattern(regexp = "0|1")
    private String memoryEnabled;
    /** 自动学习开关。 */
    @Pattern(regexp = "0|1")
    private String autoExtractEnabled;
    /** 常驻记忆条数。 */
    @Min(1)
    @Max(30)
    private Integer maxCoreItems;
}
