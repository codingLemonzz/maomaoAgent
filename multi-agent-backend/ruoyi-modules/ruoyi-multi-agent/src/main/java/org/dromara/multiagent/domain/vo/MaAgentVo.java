package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaAgent;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/** ma_agent 响应视图。 */
@Data
@AutoMapper(target = MaAgent.class)
public class MaAgentVo implements Serializable {

    /** 主键ID（雪花ID） */
    private Long id;

    /** 唯一编码（kebab-case，如 main-brain / finance-sub） */
    private String agentCode;

    /** Agent名称 */
    private String agentName;

    /** 角色类型: MAIN=主脑, SUB=子Agent */
    private String agentRole;

    /** 形态: CONFIG=平台内配置型, EXTERNAL=外部独立服务型 */
    private String agentType;

    /** 协议: NATIVE / A2A / MCP / HTTP_SSE */
    private String protocol;

    /** 能力与路由描述（供主脑拆解委派决策） */
    private String description;

    /** 模型提供方（如 deepseek / openai） */
    private String modelProvider;

    /** 模型名称 */
    private String modelName;

    /** 系统提示词（CONFIG/MAIN 使用） */
    private String systemPrompt;

    /** 外部子Agent基础地址（EXTERNAL 使用） */
    private String endpointUrl;

    /** A2A Agent Card 探测快照 JSON */
    private String agentCardJson;

    /** 鉴权方式: NONE / BEARER / API_KEY / INTERNAL_JWT */
    private String authType;

    /** 鉴权请求头名称 */
    private String authHeader;

    /** 是否透传当前员工短期JWT（1是 0否） */
    private String passUserJwt;

    /** 是否共享主会话沙箱（1是 0否） */
    private String shareSandbox;

    /** 是否允许沙箱跑脚本/文件操作（1是 0否） */
    private String enableSandbox;

    /** 可见范围: ALL / DEPT / ROLE / PRIVATE */
    private String scopeType;

    /** 健康状态: UP / DOWN / UNKNOWN */
    private String healthStatus;

    /** 最近探活时间 */
    private LocalDateTime lastCheckTime;

    /** 状态（0正常 1停用） */
    private String status;

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新者 */
    private Long updateBy;

    /** 更新时间 */
    private LocalDateTime updateTime;

    /** 备注 */
    private String remark;

    private Boolean isDefault;
    private String publishEnabled;
    private List<String> publishProtocols;
}
