package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;
import org.dromara.common.encrypt.annotation.EncryptField;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_mcp_server 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_mcp_server")
public class MaMcpServer extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** MCP唯一编码 */
    private String mcpCode;

    /** MCP服务名称 */
    private String mcpName;

    /** 传输协议: STREAMABLE_HTTP / SSE */
    private String transport;

    /** MCP服务地址 */
    private String endpointUrl;

    /** 鉴权方式: NONE / BEARER / API_KEY / INTERNAL_JWT */
    private String authType;

    /** 鉴权头名称 */
    private String authHeader;

    /** 鉴权密钥（加密） */
    @EncryptField
    private String authSecretEnc;

    /** 是否透传当前员工短期JWT（1是 0否） */
    private String passUserJwt;

    /** 探测到的 MCP Tools 清单缓存 JSON */
    private String toolsCacheJson;

    /** 可见范围: ALL / DEPT / ROLE / PRIVATE */
    private String scopeType;

    /** 健康状态: UP / DOWN / UNKNOWN */
    private String healthStatus;

    /** 最近探活时间 */
    private LocalDateTime lastCheckTime;

    /** 状态（0正常 1停用） */
    private String status;

    /** 删除标志（0正常 1删除） */
    @TableLogic
    private String delFlag;

    /** 备注 */
    private String remark;
}
