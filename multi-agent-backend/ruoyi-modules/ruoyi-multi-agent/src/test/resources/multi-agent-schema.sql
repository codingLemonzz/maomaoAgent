-- Mirrors docs/sql/multi_agent_mysql.sql column definitions, MySQL indexes/comments omitted for H2.
CREATE TABLE ma_agent (
    id                 BIGINT        NOT NULL,
    agent_code         VARCHAR(64)   NOT NULL,
    agent_name         VARCHAR(100)  NOT NULL,
    agent_role         VARCHAR(16)   NOT NULL DEFAULT 'SUB',
    agent_type         VARCHAR(16)   NOT NULL DEFAULT 'CONFIG',
    protocol           VARCHAR(20)   NOT NULL DEFAULT 'NATIVE',
    description        VARCHAR(1000) NOT NULL DEFAULT '',
    model_provider     VARCHAR(64)   DEFAULT 'deepseek',
    model_name         VARCHAR(100)  DEFAULT 'deepseek-chat',
    system_prompt      TEXT,
    endpoint_url       VARCHAR(500)  DEFAULT NULL,
    agent_card_json    LONGTEXT,
    auth_type          VARCHAR(20)   NOT NULL DEFAULT 'NONE',
    auth_header        VARCHAR(100)  DEFAULT 'Authorization',
    auth_secret_enc    VARCHAR(1000) DEFAULT NULL,
    pass_user_jwt      CHAR(1)       NOT NULL DEFAULT '1',
    share_sandbox      CHAR(1)       NOT NULL DEFAULT '1',
    enable_sandbox     CHAR(1)       NOT NULL DEFAULT '1',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL',
    health_status      VARCHAR(16)   NOT NULL DEFAULT 'UNKNOWN',
    last_check_time    DATETIME      DEFAULT NULL,
    status             CHAR(1)       NOT NULL DEFAULT '0',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0',
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT        DEFAULT NULL,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    remark             VARCHAR(500)  DEFAULT '',
    PRIMARY KEY (id)
);

CREATE TABLE ma_skill (
    id                 BIGINT        NOT NULL,
    skill_key          VARCHAR(64)   NOT NULL,
    skill_name         VARCHAR(100)  NOT NULL,
    description        VARCHAR(1000) NOT NULL DEFAULT '',
    when_to_use        VARCHAR(1000) DEFAULT '',
    skill_md_content   LONGTEXT      NOT NULL,
    package_oss_id     BIGINT        DEFAULT NULL,
    package_storage_path VARCHAR(500) DEFAULT NULL COMMENT '技能包存储路径（oss://... 或本地路径）',
    package_sha256     VARCHAR(64) DEFAULT NULL COMMENT '技能包 SHA-256',
    package_size       BIGINT DEFAULT 0 COMMENT '技能包字节大小',
    has_scripts        CHAR(1) NOT NULL DEFAULT '0' COMMENT '是否包含可执行脚本（1是 0否）',
    allow_web_fetch    CHAR(1) NOT NULL DEFAULT '0' COMMENT '是否允许使用内置联网抓取 web_fetch（1是 0否）',
    file_manifest_json LONGTEXT DEFAULT NULL COMMENT '技能包文件清单 JSON',
    version            VARCHAR(32)   NOT NULL DEFAULT '1.0.0',
    risk_level         VARCHAR(16)   NOT NULL DEFAULT 'LOW',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL',
    status             CHAR(1)       NOT NULL DEFAULT '0',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0',
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT        DEFAULT NULL,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    remark             VARCHAR(500)  DEFAULT '',
    PRIMARY KEY (id)
);

CREATE TABLE ma_mcp_server (
    id                 BIGINT        NOT NULL,
    mcp_code           VARCHAR(64)   NOT NULL,
    mcp_name           VARCHAR(100)  NOT NULL,
    transport          VARCHAR(24)   NOT NULL DEFAULT 'STREAMABLE_HTTP',
    endpoint_url       VARCHAR(500)  NOT NULL,
    auth_type          VARCHAR(20)   NOT NULL DEFAULT 'INTERNAL_JWT',
    auth_header        VARCHAR(100)  DEFAULT 'Authorization',
    auth_secret_enc    VARCHAR(1000) DEFAULT NULL,
    pass_user_jwt      CHAR(1)       NOT NULL DEFAULT '1',
    tools_cache_json   LONGTEXT,
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL',
    health_status      VARCHAR(16)   NOT NULL DEFAULT 'UNKNOWN',
    last_check_time    DATETIME      DEFAULT NULL,
    status             CHAR(1)       NOT NULL DEFAULT '0',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0',
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT        DEFAULT NULL,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    remark             VARCHAR(500)  DEFAULT '',
    PRIMARY KEY (id)
);

CREATE TABLE ma_model (
    id                 BIGINT        NOT NULL,
    model_code         VARCHAR(100)  NOT NULL,
    model_name         VARCHAR(100)  NOT NULL,
    provider           VARCHAR(64)   NOT NULL DEFAULT 'openai-compatible',
    base_url           VARCHAR(500)  DEFAULT NULL,
    api_key_enc        VARCHAR(1000) DEFAULT NULL,
    context_window     INT           NOT NULL DEFAULT 131072,
    input_price_per_million DECIMAL(12, 4) NOT NULL DEFAULT 0.0000,
    output_price_per_million DECIMAL(12, 4) NOT NULL DEFAULT 0.0000,
    cache_read_price_per_million DECIMAL(12, 4) NOT NULL DEFAULT 0.0000,
    currency           VARCHAR(16)   NOT NULL DEFAULT 'CNY',
    sort_order         INT           NOT NULL DEFAULT 0,
    is_default         CHAR(1)       NOT NULL DEFAULT '0',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL',
    status             CHAR(1)       NOT NULL DEFAULT '0',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0',
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT        DEFAULT NULL,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    remark             VARCHAR(500)  DEFAULT '',
    PRIMARY KEY (id),
    CONSTRAINT uk_ma_model_code UNIQUE (model_code)
);

CREATE TABLE ma_agent_binding (
    id                 BIGINT        NOT NULL,
    agent_id           BIGINT        NOT NULL,
    bind_type          VARCHAR(16)   NOT NULL,
    target_id          BIGINT        NOT NULL,
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE ma_resource_auth (
    id                 BIGINT        NOT NULL,
    resource_type      VARCHAR(16)   NOT NULL COMMENT '资源类型: AGENT / SKILL / MCP / MODEL',
    resource_id        BIGINT        NOT NULL,
    target_type        VARCHAR(16)   NOT NULL,
    target_id          BIGINT        NOT NULL,
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE ma_session (
    id                 BIGINT        NOT NULL,
    session_key        VARCHAR(64)   NOT NULL,
    user_id            BIGINT        NOT NULL,
    dept_id            BIGINT        DEFAULT NULL,
    main_agent_id      BIGINT        NOT NULL,
    title              VARCHAR(255)  NOT NULL DEFAULT '新对话',
    group_name         VARCHAR(64)   NOT NULL DEFAULT '',
    pinned             CHAR(1)       NOT NULL DEFAULT '0',
    sandbox_id         VARCHAR(128)  DEFAULT NULL,
    sandbox_mode       VARCHAR(24)   DEFAULT 'LOCAL_ISOLATED',
    sandbox_status     VARCHAR(16)   DEFAULT 'IDLE',
    dsh_log_oss_id     BIGINT        DEFAULT NULL,
    compacted_summary LONGTEXT DEFAULT NULL COMMENT '上下文自动压缩后的结构化交接摘要',
    compacted_until_message_id BIGINT DEFAULT NULL COMMENT '已归并至摘要的最后一条消息ID',
    last_active_time   DATETIME      DEFAULT CURRENT_TIMESTAMP,
    del_flag           CHAR(1)       NOT NULL DEFAULT '0',
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT        DEFAULT NULL,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE ma_message (
    id                 BIGINT        NOT NULL,
    session_id         BIGINT        NOT NULL,
    user_id            BIGINT        NOT NULL,
    role               VARCHAR(16)   NOT NULL,
    content            LONGTEXT,
    thinking           LONGTEXT,
    trace_id           VARCHAR(64)   DEFAULT NULL,
    prompt_tokens      INT           DEFAULT 0,
    completion_tokens  INT           DEFAULT 0,
    step_count         INT           DEFAULT 0,
    ttft_ms            BIGINT        DEFAULT 0,
    llm_ms             BIGINT        DEFAULT 0,
    tool_ms            BIGINT        DEFAULT 0,
    cache_read_tokens  INT           DEFAULT 0,
    context_window     INT           DEFAULT 0,
    cost_ms            BIGINT        DEFAULT 0,
    status             VARCHAR(16)   NOT NULL DEFAULT 'DONE',
    error_msg          VARCHAR(1000) DEFAULT NULL,
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT        DEFAULT NULL,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE ma_execution_trace (
    id                 BIGINT        NOT NULL,
    session_id         BIGINT        NOT NULL,
    message_id         BIGINT        NOT NULL,
    user_id            BIGINT        NOT NULL,
    trace_id           VARCHAR(64)   NOT NULL,
    span_id            VARCHAR(64)   NOT NULL,
    parent_span_id     VARCHAR(64)   DEFAULT NULL,
    span_type          VARCHAR(24)   NOT NULL,
    target_name        VARCHAR(128)  NOT NULL,
    input_json         LONGTEXT,
    output_summary     LONGTEXT,
    status             VARCHAR(16)   NOT NULL DEFAULT 'RUNNING',
    duration_ms        BIGINT        DEFAULT 0,
    started_at_ms      BIGINT        DEFAULT 0,
    meta_json          LONGTEXT,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE ma_session_file (
    id                 BIGINT        NOT NULL,
    session_id         BIGINT        NOT NULL,
    message_id         BIGINT        DEFAULT NULL,
    user_id            BIGINT        NOT NULL,
    dept_id            BIGINT        DEFAULT NULL,
    oss_id             BIGINT        DEFAULT NULL,
    storage_path       VARCHAR(500)  DEFAULT NULL,
    file_name          VARCHAR(255)  NOT NULL,
    content_type       VARCHAR(128)  DEFAULT 'application/octet-stream',
    file_size          BIGINT        DEFAULT 0,
    sandbox_path       VARCHAR(500)  DEFAULT NULL,
    direction          VARCHAR(16)   NOT NULL DEFAULT 'INPUT',
    create_dept        BIGINT        DEFAULT NULL,
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ma_user_memory (
  id                BIGINT        NOT NULL COMMENT '主键ID',
  user_id           BIGINT        NOT NULL COMMENT '所属员工ID（强隔离）',
  dept_id           BIGINT        DEFAULT NULL COMMENT '所属部门ID（审计）',
  category          VARCHAR(32)   NOT NULL DEFAULT 'FACT' COMMENT '分类: PROFILE/PREFERENCE/PROJECT/RULE/FACT',
  tier              VARCHAR(16)   NOT NULL DEFAULT 'CORE' COMMENT '层级: CORE(常驻)/ARCHIVAL(归档按需检索)',
  content           VARCHAR(1000) NOT NULL COMMENT '原子记忆内容',
  keywords          VARCHAR(512)  DEFAULT '' COMMENT '检索关键词（空格/逗号分隔）',
  confidence        DECIMAL(3,2)  NOT NULL DEFAULT 1.00 COMMENT '置信度 0.00~1.00',
  source_type       VARCHAR(32)   NOT NULL DEFAULT 'MANUAL' COMMENT '来源: MANUAL/AGENT_TOOL/AUTO_EXTRACT',
  source_session_id BIGINT        DEFAULT NULL COMMENT '来源会话ID',
  pinned            CHAR(1)       NOT NULL DEFAULT '0' COMMENT '是否置顶(0否 1是，置顶优先进入CORE)',
  hit_count         INT           NOT NULL DEFAULT 0 COMMENT '命中/召回次数',
  last_used_time    DATETIME      DEFAULT NULL COMMENT '最近使用时间',
  status            CHAR(1)       NOT NULL DEFAULT '0' COMMENT '状态(0启用 1停用)',
  del_flag          CHAR(1)       NOT NULL DEFAULT '0' COMMENT '逻辑删除(0正常 1删除)',
  create_dept       BIGINT        DEFAULT NULL,
  create_by         BIGINT        DEFAULT NULL,
  create_time       DATETIME      DEFAULT CURRENT_TIMESTAMP,
  update_by         BIGINT        DEFAULT NULL,
  update_time       DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ma_user_memory_setting (
  user_id               BIGINT   NOT NULL COMMENT '员工ID',
  memory_enabled        CHAR(1)  NOT NULL DEFAULT '1' COMMENT '总开关(1开启 0关闭，默认1)',
  auto_extract_enabled  CHAR(1)  NOT NULL DEFAULT '1' COMMENT '对话后自动学习开关(1开启 0关闭，默认1)',
  max_core_items        INT      NOT NULL DEFAULT 25 COMMENT '核心常驻记忆最大注入条数',
  create_time           DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time           DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id)
);

CREATE TABLE IF NOT EXISTS ma_user_memory_audit (
  id                BIGINT        NOT NULL COMMENT '主键ID',
  user_id           BIGINT        NOT NULL COMMENT '所属员工ID',
  memory_id         BIGINT        DEFAULT NULL COMMENT '关联记忆ID',
  action            VARCHAR(16)   NOT NULL COMMENT '动作: ADD/UPDATE/DELETE/ROLLBACK',
  source_type       VARCHAR(32)   NOT NULL DEFAULT 'MANUAL' COMMENT '来源: MANUAL/AGENT_TOOL/AUTO_EXTRACT/ROLLBACK',
  source_session_id BIGINT        DEFAULT NULL COMMENT '关联会话ID',
  before_content    VARCHAR(1000) DEFAULT NULL COMMENT '变更前内容',
  after_content     VARCHAR(1000) DEFAULT NULL COMMENT '变更后内容',
  before_category   VARCHAR(32)   DEFAULT NULL,
  after_category    VARCHAR(32)   DEFAULT NULL,
  before_tier       VARCHAR(16)   DEFAULT NULL,
  after_tier        VARCHAR(16)   DEFAULT NULL,
  reason            VARCHAR(500)  DEFAULT NULL COMMENT '变更说明',
  create_time       DATETIME      DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

ALTER TABLE ma_session ADD COLUMN incognito CHAR(1) NOT NULL DEFAULT '0' COMMENT '无痕会话(0否 1是，不读取也不写入个人记忆)';

CREATE TABLE IF NOT EXISTS ma_usage_log (
    id                 BIGINT        NOT NULL,
    usage_date         DATE          NOT NULL,
    session_id         BIGINT        NOT NULL,
    message_id         BIGINT        DEFAULT NULL,
    trace_id           VARCHAR(64)   DEFAULT NULL,
    user_id            BIGINT        NOT NULL,
    dept_id            BIGINT        DEFAULT NULL,
    main_agent_id      BIGINT        DEFAULT NULL,
    usage_type         VARCHAR(24)   NOT NULL DEFAULT 'CHAT',
    source_code        VARCHAR(100)  DEFAULT NULL,
    model_code         VARCHAR(100)  NOT NULL DEFAULT '',
    model_name         VARCHAR(100)  NOT NULL DEFAULT '',
    prompt_tokens      BIGINT        NOT NULL DEFAULT 0,
    completion_tokens  BIGINT        NOT NULL DEFAULT 0,
    cache_read_tokens  BIGINT        NOT NULL DEFAULT 0,
    total_tokens       BIGINT        NOT NULL DEFAULT 0,
    step_count         INT           NOT NULL DEFAULT 0,
    cost_ms            BIGINT        NOT NULL DEFAULT 0,
    input_unit_price   DECIMAL(12,4) NOT NULL DEFAULT 0.0000,
    output_unit_price  DECIMAL(12,4) NOT NULL DEFAULT 0.0000,
    cache_unit_price   DECIMAL(12,4) NOT NULL DEFAULT 0.0000,
    estimated_cost     DECIMAL(14,6) NOT NULL DEFAULT 0.000000,
    status             VARCHAR(16)   NOT NULL DEFAULT 'DONE',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ma_session_share (
    id                 BIGINT        NOT NULL,
    share_token        VARCHAR(64)   NOT NULL,
    session_id         BIGINT        NOT NULL,
    owner_user_id      BIGINT        NOT NULL,
    title              VARCHAR(255)  NOT NULL DEFAULT '',
    expire_time        DATETIME      DEFAULT NULL,
    revoked            CHAR(1)       NOT NULL DEFAULT '0',
    view_count         INT           NOT NULL DEFAULT 0,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_ma_share_token UNIQUE (share_token)
);

CREATE TABLE IF NOT EXISTS ma_message_feedback (
    id                 BIGINT        NOT NULL,
    session_id         BIGINT        NOT NULL,
    message_id         BIGINT        NOT NULL,
    user_id            BIGINT        NOT NULL,
    dept_id            BIGINT        DEFAULT NULL,
    rating             VARCHAR(16)   NOT NULL,
    reason_tags        VARCHAR(255)  DEFAULT '',
    comment            VARCHAR(1000) DEFAULT '',
    status             VARCHAR(16)   NOT NULL DEFAULT 'OPEN',
    handle_note        VARCHAR(500)  DEFAULT '',
    handled_by         BIGINT        DEFAULT NULL,
    handled_time       DATETIME      DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_ma_feedback_msg_user UNIQUE (message_id, user_id)
);

CREATE TABLE IF NOT EXISTS ma_resource_version (
    id                 BIGINT        NOT NULL,
    resource_type      VARCHAR(16)   NOT NULL,
    resource_id        BIGINT        NOT NULL,
    version_no         INT           NOT NULL,
    version_label      VARCHAR(64)   DEFAULT '',
    snapshot_json      LONGTEXT      NOT NULL,
    change_summary     VARCHAR(255)  DEFAULT '',
    create_by          BIGINT        DEFAULT NULL,
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_ma_res_ver UNIQUE (resource_type, resource_id, version_no)
);

CREATE TABLE IF NOT EXISTS ma_default_main_agent (
    id BIGINT NOT NULL PRIMARY KEY,
    target_type VARCHAR(16) NOT NULL,
    target_id BIGINT NOT NULL DEFAULT 0,
    agent_id BIGINT NOT NULL,
    priority INT NOT NULL DEFAULT 100,
    remark VARCHAR(255) DEFAULT NULL,
    create_dept BIGINT DEFAULT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_ma_default_main_target (target_type, target_id),
    KEY idx_ma_default_main_agent (agent_id)
);

CREATE TABLE IF NOT EXISTS ma_agent_publish (
    id BIGINT NOT NULL PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    enabled CHAR(1) NOT NULL DEFAULT '0',
    protocols VARCHAR(128) NOT NULL DEFAULT 'A2A,HTTP_SSE,MCP',
    api_key_hash VARCHAR(128) DEFAULT NULL,
    api_key_prefix VARCHAR(32) DEFAULT NULL,
    api_key_enc VARCHAR(512) DEFAULT NULL,
    run_as_user_id BIGINT DEFAULT NULL,
    rate_limit_rpm INT NOT NULL DEFAULT 60,
    expire_time DATETIME DEFAULT NULL,
    remark VARCHAR(255) DEFAULT NULL,
    create_dept BIGINT DEFAULT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_ma_agent_publish_agent (agent_id),
    KEY idx_ma_agent_publish_hash (api_key_hash)
);
