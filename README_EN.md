<div align="center">
  <img src="docs/maomao-logo.png" alt="MaoMaoAgent Logo" width="108" height="108" />
  <h1>MaoMaoAgent · Enterprise Multi-Agent Governance & Workbench</h1>
  <p>
    Enterprise-grade Multi-Agent permission isolation, centralized governance, and sandboxed execution platform built on <strong>RuoYi-Vue-Plus 6.x</strong> + <strong>DeepSeek Harness (DSH)</strong>
  </p>
  <p>
    <a href="README.md">简体中文</a> ·
    <a href="#screenshots">Screenshots</a> ·
    <a href="#why-maomaoagent-vs-native-dsh">vs Native DSH</a> ·
    <a href="#key-capabilities">Capabilities</a> ·
    <a href="#quick-start">Quick Start</a> ·
    <a href="LICENSE">MIT License</a>
  </p>
</div>

---

## Overview

**MaoMaoAgent** is purpose-built for **enterprise organizations and engineering teams** to bridge the gap between personal/local AI agents and production multi-user enterprise deployment — focusing on **fine-grained permission isolation, centralized governance, sandboxed security, and full cost/behavior auditability**.

It combines two proven foundations in a clean **Control Plane + Execution Plane** architecture:
- **Control Plane (Java 21 / Spring Boot)**: Built on **[RuoYi-Vue-Plus 6.x](https://gitee.com/dromara/RuoYi-Vue-Plus)**, natively inheriting enterprise organization trees (departments, roles, users), Sa-Token RBAC, MinIO/S3 object storage, and an admin console to govern **Main/Sub Agents, Skills, MCP servers, LLM endpoints/keys, session history, and billing**.
- **Execution Plane (Node.js 22 / TypeScript)**: Built around **[DeepSeek Harness (DSH)](https://github.com/deepseek-ai/deepseek-harness)** autonomous orchestration concepts (`dsh-enterprise-gateway`), supporting OpenAI/DeepSeek-compatible models, DSH SDK bridge plugins, multi-step tool execution, sub-agent delegation, isolated Docker sandboxes, safe gateway-side async polling, and streaming artifact delivery.

---

## Screenshots

| AI Workbench (Multi-Main-Agent / Personal Memory / Incognito) | Operations Dashboard (Trends & Resource Overview) |
| :---: | :---: |
| ![AI Workbench](docs/screenshots/workspace.png) | ![Operations Dashboard](docs/screenshots/dashboard.png) |

| Multi-Agent Governance & Publishing (A2A / SSE / MCP) | Token Usage & Cost Analytics (Dept / User / Model) |
| :---: | :---: |
| ![Multi-Agent Governance](docs/screenshots/agent-manage.png) | ![Token Usage Analytics](docs/screenshots/usage.png) |

| One-Click Branding & Manual Drag-Crop Logo | Unified Login Portal (Dynamic Branding) |
| :---: | :---: |
| ![Branding & Appearance](docs/screenshots/branding.png) | ![Login Page](docs/screenshots/login.png) |

---

## Why MaoMaoAgent? (vs Native DSH)

Native **DeepSeek Harness (DSH)** excels as a local autonomous agent runtime for individual developers. However, rolling it out across an enterprise introduces immediate gaps in access control, credential safety, tenant isolation, and observability.

| Dimension | Native DeepSeek Harness (DSH) | MaoMaoAgent (RuoYi-Vue-Plus 6.x + DSH) |
| :--- | :--- | :--- |
| **Target Audience** | Individual developer / local workstation | **Enterprise teams, multi-department collaboration & AI governance** |
| **Permission Isolation** | No org hierarchy or multi-user RBAC | **4-level scope control** (`ALL` / `DEPT` / `ROLE` / `PRIVATE` + user whitelist) across **Agents, Skills, MCPs, and Models** |
| **Zero-Trust Enforcement** | Relies on local config files | **Control-plane pruning + short-lived HS256 JWT**: every turn prunes unauthorized resources before reaching the LLM and re-verifies identity in the execution plane |
| **Credential Governance** | Plaintext local API keys / tokens | Centralized backend management with AES encryption support; keys are never exposed to end users or browsers; unified `BEARER` / `API_KEY` / `INTERNAL_JWT` outbound auth |
| **Sandbox & File Isolation** | Runs directly on host OS | **Per-user/per-session isolation** with hardened Docker containers (non-root, read-only rootfs, `--network=none`, CPU/RAM/PID caps) + local/MinIO private proxy |
| **Multi-Main-Agent Routing** | Single local profile | Manage **multiple Main Agents** with default routing rules (`User > Role > Dept > Global`) plus authorized workspace switching |
| **External Publishing** | Local client interaction only | One-click publish any authorized Agent via **A2A / HTTP_SSE / MCP** with dedicated API keys, RPM rate limiting, expiration, and file uploads |
| **Long-Running Async Tasks** | Repeated LLM polling burns steps & tokens | Gateway-side safe **`mcp_poll_until`** + universal progress card, drastically cutting token waste for long OCR/translation/analytics jobs |
| **Audit, Cost & Feedback** | No centralized telemetry or billing | Full **session audit**, **Dept/User/Model/Source token & cost analytics**, **thumbs-up/down Badcase loop**, and **Agent/Skill version rollback** |

---

## Key Capabilities

- **4-Level Enterprise RBAC**: Fine-grained visibility and binding control for Agents, Skills, MCP servers, and Models.
- **Dual-Mode Agent Orchestration**: Manage platform-configured (`CONFIG`) agents alongside external (`EXTERNAL`) **A2A**, **HTTP_SSE**, and **MCP** services with auto-discovery and health checks.
- **Standard External Publishing**: Expose any authorized Agent to downstream apps via **A2A**, **HTTP_SSE**, or **MCP** with API key auth, RPM rate limits, and attachment support.
- **Isolated Sandboxes & Rich Artifacts**: `local` (dev) and `docker` (production) sandboxes, managed Python deps, verified Skill ZIP mounting, 100MB uploads with progress/cancel, turn-grouped workspace files, SHA-256 artifact verification, and online preview.
- **Observability & Operations**: Live thinking/plan/progress timelines, per-user long-term memory, read-only enterprise session sharing, Token/cost breakdown, Badcase review queue, and config version snapshots.
- **White-Label Branding & Appearance**: One-click customization of project name, subtitle, and 1:1 manually drag-cropped Logo under **System Management → Brand & Appearance**, updating login, sidebar, workbench, share links, and browser favicon in real time with one-click reset.

---

## Quick Start

### Option 1: One-Click Docker / Podman Compose (Recommended)

Works out of the box with both **Docker Compose** and **Podman** (`podman compose` / `podman-compose`) using a single unified [`sql/init.sql`](sql/init.sql). **No pre-configured `LLM_API_KEY` is required to boot** — you can configure model endpoints and API keys directly in the Admin Console after logging in:

```bash
# With Docker:
docker compose up -d --build

# Or with Podman (on macOS, ensure `podman machine start` with >= 4GB RAM):
podman compose up -d --build
# (or: podman-compose up -d --build)
```

1. Open `http://127.0.0.1:8088` (default admin: `admin` / `admin123` — **change immediately after first login**).
2. Go to **Multi-Agent Management → Model Management** to configure your OpenAI/DeepSeek-compatible `Base URL` and `API Key`, then open **AI Workbench** directly from the left sidebar.
3. Optionally copy `.env.example` to `.env` if you want to set global fallback `LLM_*` values or customize ports/passwords (Admin Console model settings always take precedence over `.env`).

### Option 2: Local Development

Requires **JDK 21**, **Maven 3.9+**, **Node.js 22+**, **pnpm 10+**, and local **MySQL 8 / Redis** on `127.0.0.1`:

1. Import the single schema file: `mysql -h 127.0.0.1 -u root -p multi_agent_service < sql/init.sql`
2. Start Gateway (`dsh-enterprise-gateway`): `npm install && npm run build && npm start` (default `127.0.0.1:8787`)
3. Start Backend (`multi-agent-backend`): `mvn -pl ruoyi-admin -am spring-boot:run -Dspring-boot.run.profiles=dev,local` (default `127.0.0.1:8080`)
4. Start Frontend (`multi-agent-web`): `pnpm install && pnpm dev`

---

## Acknowledgments & License

- Released under the [MIT License](LICENSE).
- Built upon **[RuoYi-Vue-Plus](https://gitee.com/dromara/RuoYi-Vue-Plus)** (MIT) and inspired by **[DeepSeek Harness (DSH)](https://github.com/deepseek-ai/deepseek-harness)** (MIT). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), [CONTRIBUTING.md](CONTRIBUTING.md), and [SECURITY.md](SECURITY.md).
