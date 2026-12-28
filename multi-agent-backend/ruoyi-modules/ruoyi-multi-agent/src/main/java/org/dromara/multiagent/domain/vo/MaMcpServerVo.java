package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaMcpServer;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_mcp_server 响应视图。 */
@Data
@AutoMapper(target = MaMcpServer.class)
public class MaMcpServerVo implements Serializable {

    /** 主键ID */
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
}
