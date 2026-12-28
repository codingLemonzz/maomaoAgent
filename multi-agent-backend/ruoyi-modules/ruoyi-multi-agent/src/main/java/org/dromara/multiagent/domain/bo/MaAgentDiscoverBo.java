package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.io.Serializable;

/** 外部 Agent / MCP 发现参数，密钥不进入日志和响应。 */
@Data
public class MaAgentDiscoverBo implements Serializable {
    /** 接入协议。 */
    @NotBlank
    @Pattern(regexp = "A2A|MCP|HTTP_SSE")
    private String protocol;
    /** 外部 HTTP(S) 地址。 */
    @NotBlank
    @Size(max = 500)
    private String endpointUrl;
    /** NONE / BEARER / API_KEY / INTERNAL_JWT。 */
    @Pattern(regexp = "NONE|BEARER|API_KEY|INTERNAL_JWT")
    private String authType;
    /** API_KEY 请求头名称。 */
    @Size(max = 100)
    private String authHeader;
    /** 发现请求使用的密钥。 */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Size(max = 1000)
    private String authSecret;
}
