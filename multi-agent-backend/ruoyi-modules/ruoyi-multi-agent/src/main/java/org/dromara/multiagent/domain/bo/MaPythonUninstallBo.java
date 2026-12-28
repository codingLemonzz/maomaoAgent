package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.List;

/** Python 卸载请求。 */
@Data
public class MaPythonUninstallBo {
    /** 待卸载包名，不允许基础安装工具。 */
    @NotEmpty
    @Size(max = 50)
    private List<String> packages;
}
