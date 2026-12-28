package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.*;
import lombok.Data;
import java.io.Serializable;

/** 网关沙箱产物回调；身份、会话和链路均须与 JWT 相符。 */
@Data
public class MaFileOutputBo implements Serializable {
    /** 网关会话标识，对应 ma_session.session_key。 */
    @NotBlank
    private String sessionId;
    /** 产物所属员工。 */
    @NotNull
    private Long userId;
    /** 本轮执行链路。 */
    @NotBlank
    private String traceId;
    /** 不含目录的原始文件名。 */
    @NotBlank
    @Size(max = 255)
    private String fileName;
    /** /workspace/outputs/ 下的沙箱路径。 */
    @NotBlank
    @Size(max = 500)
    private String sandboxPath;
    /** 可选 MIME 类型。 */
    @Size(max = 128)
    private String contentType;
    /** 原始字节长度。 */
    @NotNull
    @Min(0)
    @Max(52428800)
    private Long size;
    /** 原始文件的 SHA-256。 */
    @NotBlank
    @Pattern(regexp = "[A-Fa-f0-9]{64}")
    private String sha256;
    /** Base64 编码的文件字节。 */
    @NotNull
    private String contentBase64;
}
