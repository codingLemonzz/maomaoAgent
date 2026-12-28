<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus';
import { computed, onMounted, ref } from 'vue';
import type { AgentPublishBo, AgentPublishConfig, Id, PublishProtocol } from '@/api/multiAgent/types';
import { getPublishConfig, revealPublishKey, rotatePublishKey, savePublishConfig } from '@/api/multiAgent/agent';
import { checkPermi } from '@/utils/permission';
import { copyTextToClipboard } from '../../workspace/browserCompat';
import AgentUserSelect from './AgentUserSelect.vue';

const props = defineProps<{ agentId: Id }>();
const emit = defineEmits<{ closed: []; saved: [] }>();
const editable = checkPermi(['multiAgent:agent:edit']);
const protocols: { value: PublishProtocol; title: string; desc: string }[] = [
  { value: 'A2A', title: 'A2A · Agent-to-Agent', desc: '标准 Agent Card，支持同步与流式任务' },
  { value: 'HTTP_SSE', title: 'HTTP / SSE', desc: '支持 JSON 请求与 Multipart 文件上传' },
  { value: 'MCP', title: 'MCP · Streamable HTTP', desc: '可接入 Cursor、Claude 和其他 Agent' }
];
const config = ref<AgentPublishConfig>();
const form = ref<AgentPublishBo>();
const busy = ref(true);
const tab = ref<PublishProtocol | 'FILES'>('A2A');
const plainKey = ref('');

function applyConfig(data: AgentPublishConfig) {
  const { plainApiKey, ...saved } = data;
  config.value = saved;
  plainKey.value = plainApiKey || '';
  const { enabled, protocols, runAsUserId, rateLimitRpm, expireTime, remark } = saved;
  form.value = {
    enabled,
    protocols: [...(protocols || [])],
    runAsUserId,
    rateLimitRpm: rateLimitRpm ?? 60,
    expireTime,
    remark
  };
  tab.value = protocols?.[0] || 'A2A';
}

onMounted(async () => {
  try {
    const { data } = await getPublishConfig(props.agentId);
    if (data) applyConfig(data);
  } finally {
    busy.value = false;
  }
});

async function save() {
  if (form.value.enabled === '1') {
    if (!form.value.protocols.length) return ElMessage.warning('请至少选择一种开放协议');
    if (!form.value.rateLimitRpm) return ElMessage.warning('请填写限流频率');
  }
  busy.value = true;
  try {
    const { data } = await savePublishConfig(props.agentId, form.value);
    if (!data) return;
    applyConfig(data);
    ElMessage.success('发布配置已保存');
    emit('saved');
  } finally {
    busy.value = false;
  }
}
async function rotate() {
  const confirmed = await ElMessageBox.confirm(
    '重置后原 Key 将立即失效，请同步更新所有接入方的凭证。',
    '确认重置 API Key？',
    { type: 'warning', confirmButtonText: '重置 Key' }
  ).catch(() => false);
  if (!confirmed) return;
  busy.value = true;
  try {
    const { data } = await rotatePublishKey(props.agentId);
    if (!data) return;
    const { plainApiKey, ...saved } = data;
    config.value = saved;
    plainKey.value = plainApiKey || '';
    ElMessage.success('API Key 已重置');
  } finally {
    busy.value = false;
  }
}
async function copy(value: string) {
  try {
    await copyTextToClipboard(value);
    ElMessage.success('已复制到剪贴板');
  } catch {
    ElMessage.error('复制失败，请检查浏览器剪贴板权限');
  }
}
async function reveal() {
  busy.value = true;
  try {
    const { data } = await revealPublishKey(props.agentId);
    if (data?.apiKey) {
      plainKey.value = data.apiKey;
      await copy(data.apiKey);
    }
  } finally {
    busy.value = false;
  }
}

// 示例只引用环境变量，不将真实凭证写入接入文档。
const guide = computed(() => {
  const base = window.location.origin + (import.meta.env.VITE_APP_BASE_API || '').replace(/\/$/, '');
  const urls: string[][] = [];
  const endpoints = config.value?.endpoints;
  function endpoint(label: string, path?: string) {
    if (!path) return '';
    const url = base + '/' + path.replace(/^\//, '');
    urls.push([label, url]);
    return url;
  }
  const auth = '-H "Authorization: Bearer $API_KEY"';
  const json = "-H 'Content-Type: application/json'";
  let note = '请先设置 API_KEY 环境变量。';
  let code = '';
  if (tab.value === 'A2A') {
    const card = endpoint('Agent Card', endpoints?.agentCard);
    const a2a = endpoint('A2A', endpoints?.a2a);
    if (card && a2a)
      code = `curl -fsS '${card}'

# 流式调用可将 message/send 改为 message/stream
curl -fsSN '${a2a}' ${auth} ${json} \\
  -d '{"jsonrpc":"2.0","id":1,"method":"message/send","params":{"message":{"role":"user","messageId":"demo-1","kind":"message","parts":[{"kind":"text","text":"你好"}]}}}'`;
  } else if (tab.value === 'HTTP_SSE') {
    const chat = endpoint('HTTP / SSE', endpoints?.httpSse);
    note += '上传时将 FILE 设为本地文件路径。';
    if (chat)
      code = `curl -fsSN '${chat}' ${auth} ${json} \\
  -d '{"prompt":"你好","stream":true}'

curl -fsSN '${chat}' ${auth} \\
  -F 'prompt=总结附件' -F 'stream=true' -F "files=@$FILE"`;
  } else if (tab.value === 'MCP') {
    const mcp = endpoint('MCP', endpoints?.mcp);
    note = 'MCP 客户端配置示例，请将 YOUR_API_KEY 替换为实际凭证。';
    if (mcp)
      code = JSON.stringify(
        {
          mcpServers: {
            [config.value.agentCode]: { type: 'http', url: mcp, headers: { Authorization: 'Bearer YOUR_API_KEY' } }
          }
        },
        null,
        2
      );
  } else {
    const upload = endpoint('文件上传', endpoints?.fileUpload);
    endpoint('文件下载', endpoints?.fileDownloadTemplate);
    note += '先上传换取 sessionKey 与 fileId，再传入对话接口（最大支持 100MB）。';
    if (upload) {
      code = `resp=$(curl -fsS '${upload}' ${auth} -F "file=@$FILE")
sessionKey=$(echo "$resp" | jq -er '.data.sessionKey')
fileId=$(echo "$resp" | jq -er '.data.fileId')
echo "sessionKey=$sessionKey fileId=$fileId"`;
      if (config.value.protocols.includes('HTTP_SSE') && endpoints?.httpSse) {
        const chat = endpoint('引用文件对话', endpoints.httpSse);
        code += `
curl -fsSN '${chat}' ${auth} ${json} \\
  -d "$(jq -nc --arg sk "$sessionKey" --arg id "$fileId" '{prompt:"总结附件内容",sessionKey:$sk,fileIds:[$id],stream:true}')"`;
      }
    }
  }
  return { urls, code, note };
});
</script>

<template>
  <el-dialog
    :model-value="true"
    title="Agent 对外发布"
    width="860px"
    style="max-width: 100%"
    append-to-body
    :close-on-click-modal="false"
    @closed="$emit('closed')"
  >
    <div v-loading="busy" class="publish">
      <template v-if="config && form">
        <div class="bar">
          <div class="identity">
            <strong>{{ config.agentName }}</strong>
            <span>{{ config.agentCode }}</span>
            <el-tag size="small">{{ config.agentType === 'EXTERNAL' ? '外部服务代理' : '平台配置' }}</el-tag>
          </div>
          <el-switch
            v-model="form.enabled"
            :disabled="!editable"
            active-text="开启对外发布"
            active-value="1"
            inactive-value="0"
          />
        </div>
        <h4>开放协议</h4>
        <div class="cards">
          <label v-for="p in protocols" :key="p.value" :class="{ active: form.protocols.includes(p.value) }">
            <input v-model="form.protocols" type="checkbox" :value="p.value" :disabled="!editable" />
            <strong>{{ p.title }}</strong>
            <span>{{ p.desc }}</span>
          </label>
        </div>
        <h4>凭证与安全设置</h4>
        <div class="fields">
          <div>
            <label>API Key</label>
            <el-input
              :model-value="config.hasApiKey ? (config.apiKeyPrefix || '已生成（点击下方查看）') : '首次开启时自动生成'"
              readonly
            />
            <div v-if="editable && config.hasApiKey" class="actions">
              <el-button link type="primary" @click="reveal">查看并复制完整 Key</el-button>
              <el-button link type="danger" @click="rotate">重置 Key</el-button>
            </div>
          </div>
          <div>
            <label>执行归属账号</label>
            <AgentUserSelect v-if="editable" v-model="form.runAsUserId" :initial-name="config.runAsUserName" />
            <el-input v-else :model-value="config.runAsUserName || '未设置'" readonly />
            <span>留空默认使用创建人，按执行账号校验 4 级 RBAC 权限并统计 Token。</span>
          </div>
          <div>
            <label>限流频率（次 / 分钟）</label>
            <el-input-number
              v-model="form.rateLimitRpm"
              :disabled="!editable"
              :min="1"
              :precision="0"
              controls-position="right"
            />
          </div>
          <div>
            <label>过期时间（可选）</label>
            <el-date-picker
              v-model="form.expireTime"
              :disabled="!editable"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm:ss"
              placeholder="不设置则长期有效"
            />
          </div>
        </div>
        <div v-if="editable" class="save">
          <el-button type="primary" :loading="busy" @click="save">保存发布配置</el-button>
        </div>
        <div v-if="plainKey && editable" class="key">
          <strong>完整 API Key 已就绪，请妥善保管</strong>
          <el-button link type="primary" @click="copy(plainKey)">复制 Key</el-button>
          <el-button link @click="plainKey = ''">隐藏</el-button>
          <code>{{ plainKey }}</code>
        </div>
        <section v-if="config.enabled === '1'">
          <h4>在线接入指南</h4>
          <el-tabs v-model="tab">
            <el-tab-pane v-for="p in protocols" :key="p.value" :label="p.value" :name="p.value" />
            <el-tab-pane label="外部文件上传" name="FILES" />
          </el-tabs>
          <template v-if="tab === 'FILES' || config.protocols?.includes(tab)">
            <div v-for="[label, url] in guide.urls" :key="label" class="endpoint">
              <strong>{{ label }}</strong>
              <code>{{ url }}</code>
              <el-button link type="primary" @click="copy(url)">复制地址</el-button>
            </div>
            <template v-if="guide.code">
              <div class="bar">
                <span>{{ guide.note }}</span>
                <el-button link type="primary" @click="copy(guide.code)">复制示例</el-button>
              </div>
              <pre>{{ guide.code }}</pre>
            </template>
            <span v-else>暂未获取到接入地址。</span>
          </template>
          <span v-else>此协议尚未开放，请先选择协议并保存发布配置。</span>
        </section>
      </template>
      <el-empty v-else-if="!busy" description="未能加载发布配置，请重新打开" />
    </div>
  </el-dialog>
</template>

<style scoped>
.publish {
  min-height: 120px;
  color: #263750;
  overflow-wrap: anywhere;
}
.bar,
.identity,
.endpoint,
.actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.bar {
  justify-content: space-between;
}
.identity strong {
  font-size: 16px;
}
span {
  font-size: 13px;
  color: #64748b;
  line-height: 1.6;
}
h4 {
  margin: 20px 0 10px;
  font-size: 15px;
  font-weight: 600;
}
.cards,
.fields {
  display: grid;
  gap: 14px;
}
.cards {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.cards label {
  padding: 14px;
  border: 1px solid #dce4ee;
  border-radius: 12px;
  cursor: pointer;
  transition:
    background 0.16s,
    border-color 0.16s;
}
.cards label:hover {
  border-color: #92baff;
}
.cards .active {
  background: #f3f8ff;
  border-color: #659afa;
  color: #215ab6;
}
.cards input {
  float: right;
  margin: 2px 0 0 6px;
  accent-color: #2563eb;
}
.cards span,
.fields span,
.actions {
  display: block;
  margin-top: 6px;
}
.fields {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px 22px;
}
.fields label {
  display: block;
  font-weight: 500;
  margin-bottom: 7px;
}
.fields :deep(.el-date-editor),
.fields :deep(.el-input-number) {
  width: 100%;
}
.save {
  text-align: right;
  margin-top: 18px;
}
.key {
  padding: 14px;
  background: #ecf9f3;
  color: #166848;
  border-radius: 10px;
  margin-top: 12px;
}
.key strong {
  margin-right: 12px;
}
.key code {
  display: block;
  margin-top: 8px;
  user-select: all;
}
section {
  margin-top: 20px;
  border-top: 1px solid #e5ebf4;
}
.endpoint {
  margin-bottom: 12px;
}
.endpoint code {
  flex: 1 1 180px;
  color: #2459a6;
}
pre {
  margin: 8px 0 0;
  padding: 14px;
  background: #f5f7fb;
  font-size: 13px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  border-radius: 10px;
}
@media (max-width: 750px) {
  .cards,
  .fields {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
