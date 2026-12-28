# dsh-enterprise-gateway

Node 22 / TypeScript strict 执行面网关。生产代码只使用 Node 内置模块；开发依赖只有 TypeScript 和 Node 类型。HTTP、文件下载、A2A、MCP、模型请求均使用原生 fetch，测试使用 node:test。

## 本机运行

```sh
cd dsh-enterprise-gateway
export PATH=/usr/local/bin:$PATH
node --version
npm ci
npm run typecheck
npm run build
npm test
export INTERNAL_JWT_SECRET='与 Java multi-agent.gateway.jwt-secret 一致的至少32字节密钥'
export DSH_RUNTIME_MODE=mock
npm start
```

默认监听 `127.0.0.1:8787`，与 Java `HarnessGatewayClient` 默认地址一致。环境变量清单见 `.env.example`，可使用 `node --env-file=.env dist/src/main.js` 加载本地配置；`npm start` 本身不隐式加载 `.env`。`INTERNAL_JWT_SECRET` 无默认值，未配置会启动失败。内部路由应只开放给 Java 控制面；授权清单、下载地址和回调地址来自可信控制面，JWT 本身不包含清单签名。

## HTTP 契约

所有会话路由均校验 `X-Internal-User-Token`，算法只接受 HS256。issuer 默认 `multi-agent-control-plane`，兼容 Java `InternalJwtService` 的字符串 Long ID、`deptId=null`、`roleIds`、`sessionId`、`traceId`、`iat`、`exp`；令牌缺失、签名错误、过期返回 401，会话不匹配或跨用户访问返回 403。一次会话只能有一个活动回合，冲突返回 409。

| 路由 | 行为 |
| --- | --- |
| `GET /health` | `{status:"ok",runtimeMode,sandboxMode}`，无需 JWT |
| `POST /internal/v1/sessions/:sessionId/chat` | JSON 请求，标准 SSE 响应 |
| `POST /internal/v1/sessions/:sessionId/cancel` | AbortController 取消，返回 202 |
| `DELETE /internal/v1/sessions/:sessionId` | 取消并等待执行退出，销毁资源，返回 204 |
| `GET /internal/runtime/python/packages` | 管理员查询受管 Python 环境及依赖列表 |
| `POST /internal/runtime/python/install` | 管理员安装依赖，JSON：`{"specs":["requests>=2.31,<3"]}` |
| `POST /internal/runtime/python/uninstall` | 管理员卸载依赖，JSON：`{"packages":["requests"]}` |

请求示例：

```json
{
  "prompt": "分析上传的销售文件并生成报告",
  "inputFiles": [{"fileName":"sales.csv","downloadUrl":"http://oss.internal/signed-file","targetPath":"/workspace/uploads/sales.csv"}],
  "mainAgent": {"model":"deepseek-chat","systemPrompt":"你是企业分析主脑"},
  "authorizedSkills": [{"skillKey":"sales-analysis","description":"分析销售数据","whenToUse":"有销售附件时","skillMd":"# Skill\n...","packageUrl":"http://java.internal/skill/package","hasScripts":true,"fileCount":3}],
  "authorizedMcpServers": [{"mcpCode":"erp","endpoint":"http://erp.internal/mcp","transport":"STREAMABLE_HTTP","passUserJwt":true}],
  "authorizedSubagents": [
    {"agentCode":"writer","type":"CONFIG","systemPrompt":"整理分析报告","skillKeys":["sales-analysis"],"mcpCodes":[],"shareSandbox":true},
    {"agentCode":"finance","type":"EXTERNAL","protocol":"A2A","endpoint":"http://finance.internal/rpc","passUserJwt":true}
  ],
  "outputUploadCallback":"http://java.internal/multiAgent/internal/file/output"
}
```

`prompt` 必填，其余集合默认空，`mainAgent` 默认空配置。`skillKey` 使用 kebab-case。输入仅写入 `/workspace/uploads/`，输出扫描 `/workspace/outputs/`，事件内只包含虚拟路径。输入最大 32 MiB/文件，请求体最大 2 MiB。附件下载携带本次已验签的 `X-Internal-User-Token`，兼容 Java `/multiAgent/internal/file/download/{fileId}` 的个人/会话校验；下载和带凭据的外部请求拒绝重定向。

`embedded` 模式下，`mainAgent.baseUrl` 和 `mainAgent.apiKey` 可按请求分别覆盖模型端点和密钥。省略或仅含空白时，各自依次回退到驱动配置和环境变量 `LLM_BASE_URL`、`LLM_API_KEY`，端点默认值为 `https://api.deepseek.com/v1`。端点仅接受不含用户名和密码的 HTTP(S) 地址。只覆盖端点时，网关会向新端点发送默认密钥，因此控制端应从受信任的模型配置中选取端点。`mainAgent.contextWindow` 须为安全正整数，省略时使用 `LLM_CONTEXT_WINDOW`，环境值无效或缺失时使用 `131072`。

SSE 使用 `event: <type>\ndata: <json>\n\n`，JSON 内包含 `event/sessionId/traceId`。事件包括 `session.started`、`thinking.delta`、`plan.step`、`skill.loaded`、`script.started`、`script.output`、`subagent.started`、`subagent.finished`、`file.output`、`assistant.delta`、`session.completed`、`session.error`。运行失败或取消只发送 `session.error`，不会再发送 completed。断流会取消运行，慢消费者缓冲超过 1 MiB 时断开。网关与 SDK 驱动默认总时限均为 30 分钟，与 Java 侧对齐；`GATEWAY_RUN_TIMEOUT_MS` 可覆盖两者，`DSH_RUN_TIMEOUT_MS` 可单独覆盖 SDK 驱动，代码传入的 `runTimeoutMs`/`timeoutMs` 优先。环境值须为 `1..2147483647` 的整数毫秒，无效时回退 30 分钟。Embedded 单次模型请求仍最多 180 秒，总回合可包含多次模型、工具调用。空闲会话默认 15 分钟回收，活动回合及其独立 CONFIG 子 Agent 沙箱受租约保护，等待模型或 MCP 期间不会被空闲清理器回收。

产物回调是携带同一内部 JWT 的 JSON POST：`{sessionId,userId,traceId,fileName,sandboxPath,size,sha256,contentBase64}`。回调应返回 `{fileId}` 或 `{data:{fileId}}`，`file.output` 使用该 ID。没有回调时 `fileId` 是 SHA-256，只代表本机产物标识；文件仍保存在会话沙箱，尚未上传 OSS。单个产物读取失败，或回调非 2xx、非法 JSON、30 秒超时，会记录脱敏日志并发送 `status=FAILED` 的 `plan.step` 告警，继续处理其余产物；产物收集失败也不会丢弃已经完成的模型正文。正常完成的模型回合仍发送 `session.completed`，保留完整正文及统计字段；取消或回合总时限触发仍按 `session.error` 处理。

## 运行驱动

| `DSH_RUNTIME_MODE` | 实现与依赖 |
| --- | --- |
| `mock`（默认） | 无模型 API；实际下载附件、按需加载技能、运行 Node 脚本、生成 analysis.json/report.md、依次委派已配置 CONFIG/EXTERNAL Agent，并调用授权 MCP 的首个工具 |
| `embedded` | `LLM_API_KEY`、`LLM_BASE_URL`、`LLM_MODEL`；OpenAI/DeepSeek chat-completions 流式工具循环，最多 24 轮，实际执行文件/脚本/Skill/MCP/委派工具 |
| `sdk` | `DSH_COMMAND` 指向可运行的 dsh；每回合启动 `dsh --profile sdk --patch <私有配置>`，按 SDK 协议发送 initialize、session/prompt、session/wait；独立 DSH_HOME，结束后杀进程并删除配置 |

CONFIG 子 Agent 使用独立上下文、`skillKeys/mcpCodes` 与总授权清单的交集，默认看不到任何 Skill/MCP 或同级 Agent；`allowedTools` 可进一步收窄工具集。`shareSandbox=false` 时创建独立沙箱，结束立即销毁，摘要返回主脑。EXTERNAL 支持 A2A `message/stream` JSON-RPC/SSE、HTTP_SSE JSON/SSE，以及两种 MCP 接入：直接传 `endpoint`（`transport` 默认 `STREAMABLE_HTTP`，`toolName` 省略时通过 `tools/list` 选择首个工具），或用 `mcpCode` + `toolName` 引用 `authorizedMcpServers`。两种 MCP 接入均以 `{prompt}` 调用工具，支持 Streamable HTTP 的 initialize/initialized/sessionId/DELETE，以及旧式 SSE endpoint 发现与相关响应。

`authorizedSubagents` 和 `authorizedMcpServers` 接受相同的出站鉴权配置：`authType=BEARER` 将 `authSecret` 以 `Bearer <secret>` 写入 `Authorization` 或自定义 `authHeader`；`authType=API_KEY` 使用 `authHeader`（默认 `X-API-Key`）传原始密钥；`authType=INTERNAL_JWT` 或 `passUserJwt=true` 透传用户内部 JWT。服务凭据和用户 JWT 可同时启用，覆盖 A2A、HTTP_SSE 及两种 MCP 传输；鉴权异常不输出密钥。引用注册 MCP 时默认保留其服务鉴权配置，子 Agent 显式指定的 `authType` 可覆盖该配置。

## 独立 Mock A2A 服务

```sh
cd dsh-enterprise-gateway
export PATH=/usr/local/bin:$PATH
export INTERNAL_JWT_SECRET='与 Java 和网关一致的至少32字节密钥'
export MOCK_A2A_AUTH_TYPE=BEARER
export MOCK_A2A_AUTH_SECRET='本机演示服务凭据'
npm run dev:mock-a2a
```

默认 `127.0.0.1:8788`。在 RuoYi 管理页填入 `http://127.0.0.1:8788` 后执行“探测并一键接入”；GET `/.well-known/agent.json` 与 `/health` 无需凭据，Agent Card 声明 streaming、示例 Skill 与鉴权方式，不披露密钥。Agent 配置选择 EXTERNAL/A2A，`authType=BEARER` 与 `authSecret` 对齐演示服务，同时启用 `passUserJwt`。

POST `/` 接受 `message/stream`（SSE：working → completed）和 `message/send`（JSON）。默认必须验签内部 JWT，并在 `result.metadata.identity` 和产物中返回 `verified/userId/deptId/sessionId`，不会回显 JWT。带 `params.metadata.sessionId` 时还校验令牌会话一致性；未提供时使用已签名的 session claim。无效服务凭据、缺失/过期 JWT 返回 401，会话不匹配返回 403。可使用 `MOCK_A2A_AUTH_TYPE=API_KEY`、`MOCK_A2A_AUTH_HEADER` 配置自定义 API-Key，`MOCK_A2A_PORT/HOST/PUBLIC_URL` 配置监听和发现地址；未配置服务鉴权时仍默认要求用户 JWT。

测试中可导入 `createMockExternalA2aServer`，传入 JWT 配置和服务凭据，使用返回的 `server.listen()` 与 `close()` 管理生命周期。演示服务为确定性测试实现，不调用真实业务系统。

SDK 插件位于 `plugins/cordis-enterprise-bridge/`，通过 Cordis 的 `name/inject/apply` 与结构化服务契约组合：

- `skills.ts`：`ctx.skills.registerProvider`，目录先披露，正文在 get 时读取。
- `subagents.ts`：`ctx.subagents.registerProvider`，每个授权 Agent 独立 provider，结果与取消句柄匹配原生协议。
- `fs.ts`：替换 `ctx.fs`，虚拟目标、stat/list/read、版本守卫写入、edit/patch/move/delete 都由网关的同一沙箱执行。
- `subprocess.ts`：替换 `ctx.subprocess`，批处理进程句柄、pipe/collect 输出、取消/等待；不支持交互式 stdin、PTY 或控制通道，调用时明确报错。
- `tools.ts`：为 SDK 暴露批处理脚本及授权 MCP 发现/调用工具。

SDK 每回合建立仅监听 loopback、随机 256-bit capability 的私有通道，完整授权上下文和 JWT 留在网关进程。默认 SDK 自带的本机技能发现、原生子 Agent、插件管理、Web、Office、调度和 bash 工具通过 overlay 关闭，替换成企业工具。overlay 对应当前参考仓库的配置行；升级 dsh 后需重新核对插件行和真实运行。下面的技能包挂载和 `web_fetch` 接入 embedded/mock 驱动；SDK 技能桥仍提供正文，并移除内部包下载地址。

## 技能包与受管 Python

`authorizedSkills` 可附带 `packageUrl`、`packageSha256`（64 位小写十六进制 SHA-256）、`hasScripts`（布尔）及 `fileCount`（非负整数）。目录只披露技能描述、脚本/包标记；模型调用 `skill_load` 时才下载 ZIP。下载携带已验签用户 JWT，拒绝重定向，30 秒超时，最大 20 MiB。缓存目录由 `SKILL_CACHE_DIR` 指定，默认 `.runtime/skill-cache`，以包内容 SHA-256 为键；提供摘要时可跨进程直接复用 `.ready` 缓存，同一管理器对无摘要 URL 也复用已成功下载的内容键。建议控制面总是提供摘要以固定版本并校验完整性。

ZIP 只支持 STORED/DEFLATE，拒绝 ZIP64、多卷、加密、路径穿越、符号链接及本机二进制，剔除 macOS/Python/Git 噪声文件；最多 200 个条目、单文件 5 MiB、总解压 50 MiB，超过 1 MiB 且压缩比大于 100 的条目会拒绝。先临时解压，再原子发布缓存。文件挂载到 `/workspace/.skills/<skillKey>/`，重复加载会刷新；文件/子目录权限分别为 0444/0555，文件 API 拒绝写入和删除。`skill_load` 返回 `baseDir/files/resourceHint`，不向模型返回内部包地址。CONFIG 子 Agent 共享同一管理器，但只加载自己获授权的技能，并挂载到其实际沙箱。最终交付物仍放 `outputs/`，挂载技能不参与产物收集。local 的这些权限不能限制拥有者主动通过系统调用更改权限，部署隔离边界仍见下节。

`SANDBOX_PYTHON_VENV` 默认 `.runtime/python-venv`，`SANDBOX_PYTHON_BASE` 默认 `python3`。管理员首次查询/安装/卸载时按需创建 venv，local `script_exec` 自动优先使用其中的 `python3`、`python` 和依赖 CLI；未创建环境时普通命令仍可执行。`SANDBOX_PIP_INDEX_URL` 可指定受信 PyPI 索引，只能从部署环境配置，HTTP 请求不接受索引/解释器/目录覆盖。此 venv 为网关实例共用；Docker 中的 Python 和依赖由受控镜像提供，不使用宿主机 venv。

三个 Python 管理接口均要求有效内部 JWT，`scope` 必须严格等于 `admin:python-deps`，`sessionId` 固定为 `admin-python-deps`，其余用户、部门、角色、issuer、traceId、时间及签名校验沿用会话令牌。无效 JWT 返回 401，无该 scope 或会话标记不匹配返回 403。安装/卸载并发冲突返回 409：`Python 依赖操作正在进行中，请稍后重试`。每次最多 50 项、每项去首尾空白后不超过 200 字符；安装仅接受包名/extras/版本约束，禁止 URL、本地路径、选项、环境标记及 shell 字符。`pip/setuptools/wheel` 不允许卸载（忽略大小写）。安装/卸载分别最多 300/120 秒，使用 argv 调用 pip，结果含退出码、标准输出/错误与刷新后的依赖列表，pip 非零退出通过 `ok:false` 表达。

## 公网网页阅读

`web_fetch(url, maxChars?)` 默认开启，`WEB_FETCH_ENABLED=false` 或 `0` 关闭；驱动的 `webFetchEnabled` 可覆盖，Agent 的 `allowedTools` 继续约束展示和执行。支持 HTTP(S)，禁止 URL 用户凭据、私网/回环/链路本地/CGNAT/ULA/未指定/组播地址及 IPv4 映射 IPv6。DNS 的所有结果必须通过检查，连接固定到已验证的地址；最多跟随 3 次重定向，每次重新校验 URL 和 DNS。请求总时限 15 秒、正文最多 2 MiB，清理 HTML 脚本/样式/标签及基本实体，返回 `url/finalUrl/status/contentType/title/text/truncated`。正文默认最多 12000 字符，`maxChars` 限制在 500 至 30000。抓取不携带内部用户 JWT；网页内容作为外部工具数据交给模型。

## 沙箱边界

`local` 模式用于可信本机联调：API 路径做词法校验、realpath 包含校验、拒绝 symlink、原子文件替换，目录为 `<root>/<user>/<session>/workspace/{uploads,outputs}`，环境变量采用极小白名单，脚本输出默认合计 1 MiB，单命令默认最多 120 秒，取消/超时终止进程组。**目录隔离不等同于操作系统沙箱，任意本机脚本仍可直接使用宿主机系统调用、访问网络或宿主机绝对路径；多用户不可信代码必须使用 Docker 模式。** 不支持 Windows 的进程组强隔离。

`docker` 模式通过受限、有容量上限的会话容器池执行：非 root UID/GID、`--network=none`、只读根文件系统、drop ALL capabilities、no-new-privileges、CPU 2、内存 2 GiB、PIDs 128、独立 workspace bind mount。复用同一用户会话容器，默认 15 分钟 TTL，取消或 exec 超时会删除整个容器，避免只杀 docker CLI 留下容器内进程。默认镜像包含 Node；Python 任务需部署带 Python 的受控镜像。Linux 上应以非 root 网关账户运行，并把 `SANDBOX_USER` 配为该账户的 UID:GID，确保上传/生成文件双方可读写；目录保持 0700、文件 0600，不使用 0777。需预先拉取镜像，并配置 Docker 守护进程和宿主机卷配额。

## 验证范围

运行 `npm run typecheck`、`npm run build`、`npm test` 验证。本机测试覆盖真实文件下载/脚本执行/SSE/委派、技能 ZIP 安全/缓存/挂载与真实 Python 脚本、真实 venv 创建/依赖列表/命令环境、管理员鉴权/依赖校验/并发冲突及网页 SSRF/重定向/正文清理/开关；pip 安装卸载使用注入 runner，网页公共连接通过本机 HTTP 夹具验证。Docker 参数及池生命周期使用 CLI 夹具，SDK 使用协议夹具和真实桥接服务，模型 API 使用流式 HTTP 夹具。真实 PyPI 安装、真实 dsh/Cordis、Docker 守护进程、公网抓取、外部模型与 Java/OSS 部署联调仍需目标环境验证。
