package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** IDE 文件操作参数；根据操作类型校验 path 或 fromPath/toPath。 */
@Data
public class SkillFileEditBo {
    /** 待操作文件或目录的 POSIX 相对路径。 */
    @Size(max = 240)
    private String path;
    /** 文本文件的完整 UTF-8 内容。 */
    private String content;
    /** 客户端读取时的包摘要，用于检测过期编辑。 */
    @Size(max = 64)
    private String expectedSha256;
    /** 重命名源路径。 */
    @Size(max = 240)
    private String fromPath;
    /** 重命名目标路径。 */
    @Size(max = 240)
    private String toPath;
}
