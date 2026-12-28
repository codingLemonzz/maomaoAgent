# 企业多 Agent 控制面

模块包名：`org.dromara.multiagent`。依赖仓库已有的 MyBatis、Web、日志、Sa-Token、JSON 和字段加密能力；JWT 使用 JDK `HmacSHA256`，HTTP/SSE 使用 Java 21 `HttpClient`。

## 本地配置与启动

使用 JDK 21，运行管理端时指定 `--spring.profiles.active=dev,local`，让 `application-local.yml` 覆盖开发数据源。

- 数据源默认指向任务指定的 MySQL；可通过 `MULTI_AGENT_DB_URL`、`MULTI_AGENT_DB_USERNAME`、`MULTI_AGENT_DB_PASSWORD` 覆盖。
- Java 默认调用 `http://127.0.0.1:8787`，可通过 `MULTI_AGENT_GATEWAY_BASE_URL` 覆盖。网关启动时请设置 `PORT=8787`，或将 Java 地址改为实际网关端口。
- 双方需设置相同 JWT 密钥：Java 的 `MULTI_AGENT_JWT_SECRET` 对应网关的 `INTERNAL_JWT_SECRET`。发行方为 `multi-agent-control-plane`，Java 默认有效期 300 秒，可通过 `MULTI_AGENT_JWT_TTL_SECONDS` 修改（最大 3600 秒）。
- `MULTI_AGENT_ENCRYPTION_KEY` 配置字段加密 AES 密钥；本地配置提供 32 字节开发默认值。`authSecretEnc` 是写入字段，数据库拦截器负责加密/解密，所有管理和员工 VO 均不返回该字段。
- 文件默认使用 `multi-agent.file.storage-mode: oss`、`oss-config-key: minio`，读取现有 OSS 配置并写入私有桶；对象键按 `multi-agent/u{userId}/s{sessionId}/{input|output}/` 隔离，下载经后端鉴权代理，不返回对象直链。`local` 模式用于测试或兼容部署；`MULTI_AGENT_FILE_DIR` 继续指定历史本地目录，默认为 `${java.io.tmpdir}/multi-agent-files`。本地 profile 的 multipart 限制为单文件 50MB、单请求 51MB。
- `MULTI_AGENT_CONTROL_PLANE_URL` 配置网关可访问的 Java 内部地址，默认为 `http://127.0.0.1:8080`，用于附件下载和产物回调。

## 接口

管理接口使用 `multiAgent:agent:*`、`multiAgent:skill:*`、`multiAgent:mcp:*` 对应权限；员工入口使用建表脚本已配置的 `multiAgent:session:use`。

| 接口前缀 | 操作 |
| --- | --- |
| `/multiAgent/agent` | 标准 CRUD、`GET /available-main`、`GET/PUT /{id}/bindings`、`GET/PUT /{id}/auth`、`POST /discover`、`POST /{id}/health` |
| `/multiAgent/skill` | 标准 CRUD、`GET/PUT /{id}/auth` |
| `/multiAgent/mcp` | 标准 CRUD、`GET/PUT /{id}/auth`、`POST /{id}/discover` |
| `/multiAgent/session` | `GET /list`、`GET /{id}`、`POST`、`PUT`（标题）、`DELETE /{id}`、`GET /{id}/messages`、`GET /{id}/traces`、`GET /{id}/files` |
| `/multiAgent/chat` | `POST /stream`（SSE）、`POST /cancel/{sessionId}` |
| `/multiAgent/file` | `POST /upload`（multipart: file + sessionId）、`GET /download/{fileId}` |
| `/multiAgent/internal/file` | `GET /download/{fileId}`、`POST /output`，仅内部 JWT 鉴权 |
| `/multiAgent/internal/mcp/rpc` | MCP JSON-RPC `initialize`、`tools/list`、`tools/call`，仅内部 JWT 鉴权 |

列表返回 `R<PageResult<Vo>>`。新建会话返回 `R<MaSessionVo>`，包含会话 ID 和网关 `sessionKey`。

会话支持 `groupName`（最多 64 字符，空串为未分组）和 `pinned`（0/1），PUT 可只传其中一个字段或与标题组合更新；列表固定按置顶、最后活跃时间、ID 倒序。`GET /multiAgent/session/capabilities` 返回当前员工已授权且启用的技能及子 Agent 自动补全条目，仅包含名称、编码、简介等展示字段，不返回正文或密钥。

创建会话请求示例：

```json
{"mainAgentId":"1769100000000000001","title":"数据分析"}
```

绑定请求为完整替换数组，`agentId` 以路径为准，空数组清空：

```json
[{"bindType":"SKILL","targetId":"1769200000000000001"},{"bindType":"SUBAGENT","targetId":"1769100000000000002"}]
```

授权同样使用完整替换数组，资源类型及资源 ID 由路径和接口决定：

```json
[{"targetType":"DEPT","targetId":"100"},{"targetType":"USER","targetId":"200"}]
```

资源 `scopeType` 通过 CRUD 设置。`ALL` 对所有员工可见；`DEPT` 匹配指定部门，`ROLE` 匹配指定角色；这两种范围也可增加 `USER` 单独授权；`PRIVATE` 始终仅创建人可见，授权记录不能放宽 PRIVATE。停用、逻辑删除及未知范围的资源均不进入员工执行清单。

聊天请求：

```json
{"sessionId":"会话数据库ID","prompt":"请分析本季度销售数据","fileIds":["本人当前会话的文件ID"],"executionMode":"WORKSPACE_WRITE"}
```

服务端每轮重新检查会话归属和资源授权，将员工权限与各 Agent 绑定取交集。网关收到 `authorizedSkills`、`authorizedMcpServers`、`authorizedSubagents`，子 Agent 另带 `skillKeys` 和 `mcpCodes`。JWT 的 `sessionId` 使用 `sessionKey`，用户/部门/角色 ID 在 JWT 和网关上下文中编码为字符串，避免 Node.js 丢失雪花 ID 精度。员工身份、部门和授权列表不能从客户端传入。

执行模式仅接受 `WORKSPACE_WRITE`（默认）和 `READ_ONLY`，Java 校验后透传，实际工具执行约束由网关实施。轨迹保存 CONTEXT / MODEL / SCRIPT / TOOL / MCP / FILE 等 span 的开始时间、耗时及元数据，同一 spanId 的工具完成事件合并到脚本/技能/计划 span。助手消息和终态 SSE 保存/返回 stepCount、ttftMs、llmMs、toolMs、cacheReadTokens、contextWindow，兼容网关 startedAt、steps 字段名。

## 持久化与隔离

个人会话操作统一经 `IMaSessionService.requireOwned`，即使管理账号也必须是会话本人。消息、轨迹、文件列表再按子表 `userId` 过滤；客户端不能指定会话归属或修改主脑。聊天占用及两条消息在一个事务中提交，终态保存与会话释放在另一个事务中提交。执行中的会话不能被删除或再次发起聊天。

SSE 增量消息保持事件名和 JSON 负载，合并助手回答和思考过程，将计划、技能、工具、脚本、子 Agent、产物事件持久化为执行 span。终态通知在结果落库之后发出；网关 HTTP 错误、异常、缺少终态的断流会保存 FAILED 和已收到的部分内容，取消保存 CANCELLED。

无部门用户仍可使用 ALL、ROLE、PRIVATE 及明确用户授权资源；DEPT 资源不匹配。成功终态 SSE 不发送 `message: null`。

文件上传校验本人会话及 50MB 限制，按 `{userId}/{sessionId}/{uuid}_{safeName}` 存储；下载校验文件与父会话归属，并限制真实路径、拒绝符号链接。网关下载还校验 JWT 会话标识；产物回调校验用户、会话、链路、大小和 SHA-256，记录 OUTPUT 方向及匹配到的助手消息。网关下载 `inputFiles[].downloadUrl` 时须携带本轮 `X-Internal-User-Token`。客户端不传下载 URL，回调地址由服务端配置生成。

外部发现支持 A2A Card（含 `/agent.json` 回退）、MCP initialize / initialized / tools-list（含会话头、分页、JSON/SSE 响应）、HTTP 健康探测。可配置 BEARER、API_KEY 或 INTERNAL_JWT；不跟随重定向，每次请求超时 10 秒，探测失败返回 DOWN。Agent 健康及 MCP 工具清单可持久化；MCP 探测失败保留之前缓存。

内部 MCP、内部文件入口使用 `@SaIgnore` 跳过浏览器会话，每次严格校验短期内部 JWT。MCP 提供 `list_my_sessions`（本人最近 100 条会话）和 `list_my_authorized_agents`，工具不接受身份覆盖参数。文件下载与上传失败会清理新文件，事务回滚时也会清理。

会话删除后的物理文件/沙箱回收、应用异常退出后 RUNNING 轮次恢复仍属于后续运行治理；当前不会自动重放执行。

## 验证

```sh
./mvnw -pl ruoyi-modules/ruoyi-multi-agent -am test
./mvnw -pl ruoyi-admin -am test-compile
```

测试使用 JUnit 5、Mockito、本地 `HttpServer` 与 H2 MySQL 模式。H2 测试 schema 保留实际建表脚本的列及默认值，仅省略 MySQL 索引和注释。验证不依赖在线 MySQL、Redis、模型供应商或完整管理端启动，不等同于目标环境部署及真实模型验收。
