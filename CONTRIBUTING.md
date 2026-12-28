# Contributing Guide

欢迎提交 Issue 和 Pull Request！

## 本地环境要求
- **Java 后端**：JDK 21 + Maven 3.9+
- **执行网关**：Node.js 22+
- **前端工程**：Node.js 22+ + pnpm 9+
- **基础中间件**：MySQL 8.0（`127.0.0.1:3306`）、Redis 7（`127.0.0.1:6379`），可选 MinIO（`127.0.0.1:9000`）

## 开发与验证命令
1. **网关测试**：
   ```bash
   cd dsh-enterprise-gateway
   npm ci && npm run build && npm test
   ```
2. **后端单测**：
   ```bash
   cd multi-agent-backend
   mvn -pl ruoyi-modules/ruoyi-multi-agent -am test
   ```
3. **前端构建**：
   ```bash
   cd multi-agent-web
   pnpm install && pnpm run build:prod
   ```

## 提交规范
- 请勿提交任何真实密钥、内网 IP、`.env` 或本地日志文件；
- 新增表结构变更请同步补充幂等 SQL 迁移脚本与 `sql/init.sql`。
