package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaMcpServer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_mcp_server 写入及查询参数。 */
@Data
@AutoMapper(target = MaMcpServer.class, reverseConvertGenerate = false)
public class MaMcpServerBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** MCP唯一编码 */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String mcpCode;

    /** MCP服务名称 */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    private String mcpName;

    /** 传输协议: STREAMABLE_HTTP / SSE */
    @Pattern(regexp = "STREAMABLE_HTTP|SSE", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 24, groups = {AddGroup.class, EditGroup.class})
    private String transport;

    /** MCP服务地址 */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String endpointUrl;

    /** 鉴权方式: NONE / BEARER / API_KEY / INTERNAL_JWT */
    @Pattern(regexp = "NONE|BEARER|API_KEY|INTERNAL_JWT", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 20, groups = {AddGroup.class, EditGroup.class})
    private String authType;

    /** 鉴权头名称 */
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    private String authHeader;

    /** 鉴权密钥（加密） */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String authSecretEnc;

    /** 是否透传当前员工短期JWT（1是 0否） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String passUserJwt;

    /** 探测到的 MCP Tools 清单缓存 JSON */
    private String toolsCacheJson;

    /** 可见范围: ALL / DEPT / ROLE / PRIVATE */
    @Pattern(regexp = "ALL|DEPT|ROLE|PRIVATE", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String scopeType;

    /** 可选的同步授权列表（编辑/新增时与可见范围原子保存） */
    private java.util.List<@Valid MaResourceAuthBo> authGrants;

    /** 健康状态: UP / DOWN / UNKNOWN */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String healthStatus;

    /** 最近探活时间 */
    private LocalDateTime lastCheckTime;

    /** 状态（0正常 1停用） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String status;

    /** 备注 */
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String remark;

    /** 扩展查询参数。 */
    private java.util.Map<String, Object> params = new java.util.HashMap<>();
}
