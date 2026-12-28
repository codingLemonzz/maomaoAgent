# Security Policy

## Reporting a Vulnerability
如果你发现了安全漏洞（例如越权、沙箱逃逸、密钥泄露或 SSRF 风险），请**不要**直接在公开 Issue 中披露利用细节。请通过 GitHub Security Advisory 或私信维护者反馈，我们会在核实后尽快修复并发布安全说明。

## Production Deployment Checklist
- 生产环境务必修改默认管理员密码与 `MULTI_AGENT_JWT_SECRET`（至少 32 字节高熵随机串）；
- 生产环境建议开启 `SANDBOX_MODE=docker` 以启用容器级沙箱隔离；
- 开放三协议（A2A / HTTP_SSE / MCP）默认关闭，仅对需要外部接入的 Agent 按需开启并配置合理限流。
