package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.List;

/** Python 安装请求，合并 specs 与 requirementsText 后统一严格校验。 */
@Data
public class MaPythonInstallBo {
    /** 命名的 PEP 508 依赖列表。 */
    @Size(max = 50)
    private List<String> specs;
    /** 逐行输入的依赖声明，忽略空行和注释行。 */
    @Size(max = 50000)
    private String requirementsText;
}
