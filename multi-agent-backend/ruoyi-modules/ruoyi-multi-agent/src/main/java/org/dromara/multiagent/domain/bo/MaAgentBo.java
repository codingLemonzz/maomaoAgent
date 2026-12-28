package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaAgent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_agent 写入及查询参数。 */
@Data
@AutoMapper(target = MaAgent.class, reverseConvertGenerate = false)
public class MaAgentBo implements Serializable {

    /** 主键ID（雪花ID） */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 唯一编码（kebab-case，如 main-brain / finance-sub） */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String agentCode;

    /** Agent名称 */
    @NotBlank(groups = {AddGroup.class, EditGroup.class})
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    private String agentName;

    /** 角色类型: MAIN=主脑, SUB=子Agent */
    @Pattern(regexp = "MAIN|SUB", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String agentRole;

    /** 形态: CONFIG=平台内配置型, EXTERNAL=外部独立服务型 */
    @Pattern(regexp = "CONFIG|EXTERNAL", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String agentType;

    /** 协议: NATIVE / A2A / MCP / HTTP_SSE */
    @Pattern(regexp = "NATIVE|A2A|MCP|HTTP_SSE", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 20, groups = {AddGroup.class, EditGroup.class})
    private String protocol;

    /** 能力与路由描述（供主脑拆解委派决策） */
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String description;

    /** 模型提供方（如 deepseek / openai） */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String modelProvider;

    /** 模型名称 */
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    private String modelName;

    /** 系统提示词（CONFIG/MAIN 使用） */
    private String systemPrompt;

    /** 外部子Agent基础地址（EXTERNAL 使用） */
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String endpointUrl;

    /** A2A Agent Card 探测快照 JSON */
    private String agentCardJson;

    /** 鉴权方式: NONE / BEARER / API_KEY / INTERNAL_JWT */
    @Pattern(regexp = "NONE|BEARER|API_KEY|INTERNAL_JWT", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 20, groups = {AddGroup.class, EditGroup.class})
    private String authType;

    /** 鉴权请求头名称 */
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    private String authHeader;

    /** 鉴权密钥（AES加密存储） */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String authSecretEnc;

    /** 是否透传当前员工短期JWT（1是 0否） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String passUserJwt;

    /** 是否共享主会话沙箱（1是 0否） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String shareSandbox;

    /** 是否允许沙箱跑脚本/文件操作（1是 0否） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 1, groups = {AddGroup.class, EditGroup.class})
    private String enableSandbox;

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
