<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus';
import { getCurrentInstance, onMounted, reactive, ref, toRefs } from 'vue';
import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import * as api from '@/api/multiAgent/agent';
import * as mcpApi from '@/api/multiAgent/mcp';
import * as modelApi from '@/api/multiAgent/model';
import * as skillApi from '@/api/multiAgent/skill';
import {
  authTypes,
  scopeOptions,
  type Agent,
  type AgentBinding,
  type AgentForm,
  type AgentQuery,
  type AgentType,
  type DiscoverVo,
  type Id,
  type McpServer,
  type ModelOption,
  type Skill
} from '@/api/multiAgent/types';
import { useDict } from '@/utils/dict';
import InlineResourceAuthFields from '../components/InlineResourceAuthFields.vue';
import ResourceAuthDialog from '../components/ResourceAuthDialog.vue';
import ResourceVersionDialog from '../components/ResourceVersionDialog.vue';
import AgentPublishDialog from './components/AgentPublishDialog.vue';
import DefaultMainAgentDialog from './components/DefaultMainAgentDialog.vue';

defineOptions({ name: 'MultiAgentRegistry' });
const { proxy } = getCurrentInstance()!;
const { sys_normal_disable } = toRefs(useDict('sys_normal_disable'));
const rows = ref<Agent[]>([]);
const publishAgent = ref<Agent>();
const defaultAgents = ref<Agent[]>();
const loadingDefaults = ref(false);
const total = ref(0);
const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const query = reactive<AgentQuery>({
  pageNum: 1,
  pageSize: 10,
  agentName: '',
  agentRole: undefined,
  agentType: undefined,
  scopeType: undefined,
  status: undefined
});
const visible = ref(false);
const formRef = ref<FormInstance>();
const authRef = ref<InstanceType<typeof ResourceAuthDialog>>();
const versionRef = ref<InstanceType<typeof ResourceVersionDialog>>();
const inlineAuthRef = ref<InstanceType<typeof InlineResourceAuthFields>>();
const form = ref<AgentForm>({ agentCode: '', agentName: '' });
const modelOptions = ref<ModelOption[]>([]);
const discovering = ref(false);
const preview = ref<DiscoverVo>();
const checking = ref<Id>();
const bindingVisible = ref(false);
const bindingLoading = ref(false);
const bindingSaving = ref(false);
const bindingReady = ref(false);
let bindingVersion = 0;
const bindingAgent = ref<Agent>();
const skills = ref<Skill[]>([]);
const mcps = ref<McpServer[]>([]);
const subagents = ref<Agent[]>([]);
const binding = reactive<{ skills: Id[]; mcps: Id[]; subagents: Id[] }>({ skills: [], mcps: [], subagents: [] });
const rules: FormRules = {
  agentCode: [{ required: true, message: '请输入 Agent 编码', trigger: 'blur' }],
  agentName: [{ required: true, message: '请输入 Agent 名称', trigger: 'blur' }],
  modelName: [{ max: 100, message: '模型名称不能超过 100 个字符', trigger: 'change' }],
  endpointUrl: [
    {
      validator: (_rule, value, callback) =>
        form.value.agentType === 'EXTERNAL' && !/^https?:\/\/\S+$/i.test(value || '')
          ? callback(new Error('请输入有效的 HTTP(S) 服务地址'))
          : callback(),
      trigger: 'blur'
    }
  ],
  authHeader: [
    {
      validator: (_rule, value, callback) =>
        form.value.authType === 'API_KEY' && !value?.trim()
          ? callback(new Error('API_KEY 需要填写请求头名称'))
          : callback(),
      trigger: 'blur'
    }
  ]
};
async function getList() {
  loading.value = true;
  try {
    const { data } = await api.list(query);
    rows.value = data?.rows || [];
    total.value = data?.total || 0;
  } finally {
    loading.value = false;
  }
}
async function edit(row?: Agent) {
  form.value = {
    agentCode: '',
    agentName: '',
    agentRole: 'MAIN',
    agentType: 'CONFIG',
    protocol: 'NATIVE',
    description: '',
    modelProvider: 'deepseek',
    modelName: '',
    systemPrompt: '',
    endpointUrl: '',
    authType: 'NONE',
    authHeader: '',
    authSecretEnc: undefined,
    passUserJwt: '1',
    shareSandbox: '0',
    enableSandbox: '1',
    scopeType: 'PRIVATE',
    status: '0',
    remark: ''
  };
  preview.value = undefined;
  modelOptions.value = [];
  const editing = form.value;
  void modelApi
    .options()
    .catch(() => ({ data: [] }))
    .then(({ data }) => {
      if (form.value === editing) modelOptions.value = data || [];
    });
  if (row) {
    const { data } = await api.get(row.id);
    Object.assign(form.value, data);
  }
  visible.value = true;
  inlineAuthRef.value?.reset(form.value.id);
  formRef.value?.clearValidate();
}
const agentTypeCards: { value: AgentType; title: string; desc: string }[] = [
  { value: 'CONFIG', title: '平台配置 Agent', desc: '在平台内配置模型、提示词、技能与沙箱，支持主脑或子 Agent' },
  { value: 'EXTERNAL', title: '外部服务子 Agent', desc: '接入外部 A2A / HTTP SSE / MCP 服务作为子 Agent 协同调用' }
];
function selectAgentType(value: AgentType) {
  if (saving.value || discovering.value || form.value.agentType === value) return;
  form.value.agentType = value;
  changeType(value);
}
function changeType(value: AgentType) {
  preview.value = undefined;
  form.value.protocol = value === 'CONFIG' ? 'NATIVE' : 'A2A';
  if (value === 'EXTERNAL') form.value.agentRole = 'SUB';
}
async function save() {
  if (!(await formRef.value?.validate().catch(() => false))) return;
  if (inlineAuthRef.value?.hasEmptySelection()) {
    try {
      await proxy?.$modal.confirm(
        `当前可见范围为「${form.value.scopeType === 'ROLE' ? '指定角色' : '指定部门'}」但未选择任何授权对象，保存后普通用户将均不可见，确认继续保存？`
      );
    } catch {
      return;
    }
  }
  saving.value = true;
  try {
    const authGrants = inlineAuthRef.value?.getGrants();
    const data: AgentForm = {
      ...form.value,
      authSecretEnc: form.value.authSecretEnc || undefined,
      ...(authGrants !== undefined ? { authGrants } : {})
    };
    await (data.id ? api.update(data) : api.add(data));
    proxy?.$modal.msgSuccess('保存成功');
    visible.value = false;
    await getList();
  } finally {
    saving.value = false;
  }
}
async function discover() {
  if (!/^https?:\/\/\S+$/i.test(form.value.endpointUrl || '')) {
    proxy?.$modal.msgWarning('请先填写有效的 HTTP(S) 服务地址');
    return;
  }
  if (form.value.protocol === 'NATIVE') return;
  discovering.value = true;
  try {
    const { data } = await api.discover({
      endpointUrl: form.value.endpointUrl!,
      protocol: form.value.protocol!,
      authType: form.value.authType,
      authHeader: form.value.authHeader,
      authSecret: form.value.authSecretEnc
    });
    preview.value = data;
    if (data?.agentName) form.value.agentName = data.agentName;
    if (data?.description) form.value.description = data.description;
    if (data?.agentCardJson) form.value.agentCardJson = data.agentCardJson;
    form.value.healthStatus = data?.healthStatus || 'UNKNOWN';
    form.value.lastCheckTime = data?.lastCheckTime;
    if (data?.reachable) proxy?.$modal.msgSuccess('探测成功，已回填服务能力');
    else proxy?.$modal.msgWarning(data?.description || '服务不可达，请检查地址和鉴权');
  } finally {
    discovering.value = false;
  }
}
async function checkHealth(row: Agent) {
  checking.value = row.id;
  try {
    const { data } = await api.healthCheck(row.id);
    row.healthStatus = data?.healthStatus || 'UNKNOWN';
    row.lastCheckTime = data?.lastCheckTime;
    if (data?.reachable) proxy?.$modal.msgSuccess('服务运行正常');
    else proxy?.$modal.msgWarning(data?.description || '服务未通过健康检查');
  } finally {
    checking.value = undefined;
  }
}
async function remove(row: Agent) {
  await proxy?.$modal.confirm(`确认删除 Agent「${row.agentName}」？`);
  await api.remove(row.id);
  proxy?.$modal.msgSuccess('删除成功');
  await getList();
}
async function openDefaults() {
  loadingDefaults.value = true;
  try {
    defaultAgents.value = await loadAll<Agent>(page => api.list({ ...page, agentRole: 'MAIN', status: '0' }));
  } finally {
    loadingDefaults.value = false;
  }
}
// 分页加载全部选项，避免遗漏首屏以外的资源。
async function loadAll<T>(load: (query: PageQuery) => AxiosPromise<PageResult<T>>): Promise<T[]> {
  const items: T[] = [];
  for (let pageNum = 1; ; pageNum++) {
    const { data } = await load({ pageNum, pageSize: 100 });
    if (!data?.rows.length) break;
    items.push(...data.rows);
    if (items.length >= data.total) break;
  }
  return items;
}
async function openBindings(row: Agent) {
  const version = ++bindingVersion;
  bindingAgent.value = row;
  bindingVisible.value = true;
  bindingLoading.value = true;
  bindingReady.value = false;
  binding.skills = [];
  binding.mcps = [];
  binding.subagents = [];
  try {
    const [current, skillList, mcpList, agentList] = await Promise.all([
      api.getBindings(row.id),
      loadAll(skillApi.list),
      loadAll(mcpApi.list),
      loadAll(q => api.list({ ...q, agentRole: 'SUB' }))
    ]);
    if (version !== bindingVersion) return;
    skills.value = skillList;
    mcps.value = mcpList;
    subagents.value = agentList.filter(item => String(item.id) !== String(row.id));
    for (const item of current.data || []) {
      if (item.bindType === 'SKILL') binding.skills.push(item.targetId);
      if (item.bindType === 'MCP') binding.mcps.push(item.targetId);
      if (item.bindType === 'SUBAGENT') binding.subagents.push(item.targetId);
    }
    bindingReady.value = true;
  } catch {
    if (version === bindingVersion)
      proxy?.$modal.msgError('绑定数据加载失败，请关闭后重试；当前禁止保存以保留已有绑定');
  } finally {
    if (version === bindingVersion) bindingLoading.value = false;
  }
}
async function saveBindings() {
  if (!bindingAgent.value || !bindingReady.value || bindingSaving.value) return;
  bindingSaving.value = true;
  try {
    const data: AgentBinding[] = [
      ...binding.skills.map(targetId => ({ bindType: 'SKILL' as const, targetId })),
      ...binding.mcps.map(targetId => ({ bindType: 'MCP' as const, targetId })),
      ...binding.subagents.map(targetId => ({ bindType: 'SUBAGENT' as const, targetId }))
    ];
    await api.saveBindings(bindingAgent.value.id, data);
    proxy?.$modal.msgSuccess('绑定已保存');
    bindingVisible.value = false;
  } finally {
    bindingSaving.value = false;
  }
}
onMounted(getList);
</script>

<template>
  <div class="p-2 app-container">
    <el-card v-show="showSearch" shadow="hover" class="mb-3">
      <el-form :model="query" :inline="true">
        <el-form-item label="名称">
          <el-input
            v-model="query.agentName"
            clearable
            @keyup.enter="
              query.pageNum = 1;
              getList();
            "
          />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="query.agentRole" clearable class="!w-32">
            <el-option label="主脑 MAIN" value="MAIN" />
            <el-option label="子 Agent SUB" value="SUB" />
          </el-select>
        </el-form-item>
        <el-form-item label="形态">
          <el-select v-model="query.agentType" clearable class="!w-36">
            <el-option label="平台配置 CONFIG" value="CONFIG" />
            <el-option label="外部服务 EXTERNAL" value="EXTERNAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="范围">
          <el-select v-model="query.scopeType" clearable class="!w-32">
            <el-option v-for="item in scopeOptions" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable class="!w-28">
            <el-option v-for="item in sys_normal_disable" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            icon="Search"
            @click="
              query.pageNum = 1;
              getList();
            "
          >
            搜索
          </el-button>
          <el-button
            icon="Refresh"
            @click="
              Object.assign(query, {
                agentName: '',
                agentRole: undefined,
                agentType: undefined,
                scopeType: undefined,
                status: undefined,
                pageNum: 1
              });
              getList();
            "
          >
            重置
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
    <el-card shadow="hover">
      <template #header>
        <div class="flex items-center justify-between">
          <strong>主脑与子 Agent</strong>
          <div class="flex flex-wrap items-center justify-end gap-3">
            <el-button
              v-hasPermi="['multiAgent:agent:edit']"
              icon="Setting"
              :loading="loadingDefaults"
              @click="openDefaults"
            >
              默认主脑配置
            </el-button>
            <el-button v-hasPermi="['multiAgent:agent:add']" type="primary" icon="Plus" @click="edit()">
              新增 Agent
            </el-button>
            <right-toolbar v-model:show-search="showSearch" @query-table="getList" />
          </div>
        </div>
      </template>
      <el-table v-loading="loading" :data="rows">
        <el-table-column label="名称 / 编码" min-width="175">
          <template #default="{ row }">
            <strong>{{ row.agentName }}</strong>
            <div class="text-xs text-gray">{{ row.agentCode }}</div>
          </template>
        </el-table-column>
        <el-table-column label="角色" width="105">
          <template #default="{ row }">
            <el-tag :type="row.agentRole === 'MAIN' ? 'primary' : 'info'">{{ row.agentRole }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="形态" prop="agentType" width="115" />
        <el-table-column label="协议" prop="protocol" width="110" />
        <el-table-column label="能力说明" prop="description" min-width="180" show-overflow-tooltip />
        <el-table-column label="可见范围" width="110">
          <template #default="{ row }">
            {{ scopeOptions.find(item => item.value === row.scopeType)?.label }}
          </template>
        </el-table-column>
        <el-table-column label="健康" width="100">
          <template #default="{ row }">
            <el-tooltip :content="row.lastCheckTime || '尚未检查'">
              <el-tag :type="row.healthStatus === 'UP' ? 'success' : row.healthStatus === 'DOWN' ? 'danger' : 'info'">
                {{ row.healthStatus || 'UNKNOWN' }}
              </el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="85">
          <template #default="{ row }">
            <dict-tag :options="sys_normal_disable" :value="row.status" />
          </template>
        </el-table-column>
        <el-table-column label="对外发布" width="152">
          <template #default="{ row }">
            <div v-if="row.publishEnabled === '1'" class="publish-cell">
              <span class="publish-status">已发布</span>
              <div v-if="row.publishProtocols?.length" class="publish-protocols">
                <small v-for="protocol in row.publishProtocols" :key="protocol">
                  {{ protocol === 'HTTP_SSE' ? 'SSE' : protocol }}
                </small>
              </div>
            </div>
            <el-tag v-else size="small" type="info">未发布</el-tag>
          </template>
        </el-table-column>
        <el-table-column class-name="multi-agent-actions" label="操作" width="380" fixed="right">
          <template #default="{ row }">
            <el-button v-hasPermi="['multiAgent:agent:query']" link type="primary" @click="publishAgent = row as Agent">
              对外发布
            </el-button>
            <el-button v-hasPermi="['multiAgent:agent:edit']" link type="primary" @click="edit(row as Agent)">
              编辑
            </el-button>
            <el-button v-hasPermi="['multiAgent:agent:edit']" link type="primary" @click="openBindings(row as Agent)">
              绑定
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:agent:query']"
              link
              type="primary"
              @click="versionRef?.open('AGENT', row.id, row.agentName)"
            >
              版本
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:agent:edit']"
              link
              type="primary"
              @click="authRef?.open('AGENT', row.id, row.agentName, row.scopeType)"
            >
              授权
            </el-button>
            <el-button
              v-if="row.agentType === 'EXTERNAL'"
              v-hasPermi="['multiAgent:agent:edit']"
              link
              type="primary"
              :loading="checking === row.id"
              :disabled="checking !== undefined"
              @click="checkHealth(row as Agent)"
            >
              健康检查
            </el-button>
            <el-button v-hasPermi="['multiAgent:agent:remove']" link type="danger" @click="remove(row as Agent)">
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <pagination
        v-show="total > 0"
        v-model:page="query.pageNum"
        v-model:limit="query.pageSize"
        :total="total"
        @pagination="getList"
      />
    </el-card>
    <el-dialog
      class="multi-agent-dialog"
      v-model="visible"
      :title="form.id ? '编辑 Agent' : '新增 Agent'"
      width="860px"
      append-to-body
      :close-on-click-modal="false"
      :show-close="!saving && !discovering"
      :close-on-press-escape="!saving && !discovering"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px" :disabled="saving || discovering">
        <el-form-item label="Agent 形态">
          <div class="agent-type-grid" role="radiogroup" aria-label="Agent 形态">
            <button
              v-for="item in agentTypeCards"
              :key="item.value"
              type="button"
              role="radio"
              :aria-checked="form.agentType === item.value"
              class="agent-type-card"
              :class="{ 'is-active': form.agentType === item.value, 'is-disabled': saving || discovering }"
              :disabled="saving || discovering"
              @click="selectAgentType(item.value)"
            >
              <div class="agent-type-card-head">
                <span class="agent-type-card-title">{{ item.title }}</span>
                <span class="agent-type-card-indicator" aria-hidden="true"></span>
              </div>
              <span class="agent-type-card-desc">{{ item.desc }}</span>
            </button>
          </div>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="Agent 名称" prop="agentName">
              <el-input v-model="form.agentName" maxlength="100" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="编码" prop="agentCode">
              <el-input v-model="form.agentCode" maxlength="64" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="角色">
          <el-radio-group v-model="form.agentRole" :disabled="form.agentType === 'EXTERNAL'">
            <el-radio value="MAIN">主脑 MAIN</el-radio>
            <el-radio value="SUB">子 Agent SUB</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="能力说明">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="3"
            maxlength="1000"
            placeholder="主脑将根据这段说明判断何时委派任务"
          />
        </el-form-item>
        <template v-if="form.agentType === 'CONFIG'">
          <el-row :gutter="20">
            <el-col :span="12">
              <el-form-item label="模型提供商">
                <el-input v-model="form.modelProvider" maxlength="64" placeholder="deepseek / openai / mock" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="模型名称" prop="modelName">
                <el-select
                  v-model="form.modelName"
                  filterable
                  allow-create
                  default-first-option
                  clearable
                  placeholder="选择或输入模型名称"
                >
                  <el-option
                    v-for="item in modelOptions"
                    :key="item.modelCode"
                    :value="item.modelCode"
                    :label="
                      item.modelName === item.modelCode ? item.modelCode : `${item.modelName}（${item.modelCode}）`
                    "
                  />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="系统提示词">
            <el-input v-model="form.systemPrompt" type="textarea" :rows="8" />
          </el-form-item>
          <el-form-item label="启用沙箱">
            <el-switch v-model="form.enableSandbox" active-value="1" inactive-value="0" />
          </el-form-item>
          <el-form-item v-if="form.agentRole === 'SUB'" label="共享主脑沙箱">
            <el-switch v-model="form.shareSandbox" active-value="1" inactive-value="0" />
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item label="接入协议">
            <el-select v-model="form.protocol" @change="preview = undefined">
              <el-option v-for="value in ['A2A', 'MCP', 'HTTP_SSE']" :key="value" :label="value" :value="value" />
            </el-select>
          </el-form-item>
          <el-form-item label="服务地址" prop="endpointUrl">
            <el-input
              v-model="form.endpointUrl"
              maxlength="500"
              placeholder="https://agent.example.com"
              @input="preview = undefined"
            />
          </el-form-item>
          <el-form-item label="鉴权方式">
            <el-select v-model="form.authType">
              <el-option v-for="item in authTypes" :key="item" :label="item" :value="item" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="form.authType === 'API_KEY'" label="请求头名称" prop="authHeader">
            <el-input v-model="form.authHeader" maxlength="100" placeholder="X-API-Key" />
          </el-form-item>
          <el-form-item v-if="form.authType === 'BEARER' || form.authType === 'API_KEY'" label="认证密钥">
            <el-input
              v-model="form.authSecretEnc"
              type="password"
              show-password
              autocomplete="new-password"
              maxlength="1000"
              :placeholder="form.id ? '留空保留已保存密钥；探测需重新输入密钥' : '输入认证密钥'"
            />
          </el-form-item>
          <el-form-item label="用户 JWT 透传">
            <el-switch v-model="form.passUserJwt" active-value="1" inactive-value="0" />
          </el-form-item>
          <el-form-item>
            <el-button
              v-hasPermi="['multiAgent:agent:discover']"
              type="primary"
              size="large"
              icon="Connection"
              :loading="discovering"
              @click="discover"
            >
              一键探测接入
            </el-button>
            <span class="ml-3 text-xs text-gray">自动回填名称、能力说明与 Agent Card</span>
          </el-form-item>
          <el-alert
            v-if="preview"
            :type="preview.reachable ? 'success' : 'warning'"
            :closable="false"
            :title="preview.reachable ? '探测成功，请检查信息后保存' : '服务未通过探测'"
            class="mb-3"
          />
          <el-collapse v-if="preview || form.agentCardJson" class="mb-4">
            <el-collapse-item title="发现的 A2A Agent Card / MCP Tools" name="preview">
              <pre class="discovery-json">{{ preview ? JSON.stringify(preview, null, 2) : form.agentCardJson }}</pre>
            </el-collapse-item>
          </el-collapse>
        </template>
        <el-form-item label="可见范围">
          <InlineResourceAuthFields
            ref="inlineAuthRef"
            v-model:scope-type="form.scopeType"
            resource-type="AGENT"
            :resource-id="form.id"
            :disabled="saving"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio v-for="item in sys_normal_disable" :key="item.value" :value="item.value">
              {{ item.label }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" maxlength="500" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving || discovering" @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="discovering" @click="save">保存</el-button>
      </template>
    </el-dialog>
    <el-drawer
      v-model="bindingVisible"
      :title="`${bindingAgent?.agentName || ''} · 资源绑定`"
      size="min(620px, 95vw)"
      append-to-body
      :close-on-click-modal="false"
      :show-close="!bindingSaving"
    >
      <div v-loading="bindingLoading">
        <el-alert
          title="仅绑定所需技能和工具。运行时仍按当前员工权限裁剪可用资源。"
          type="info"
          :closable="false"
          class="mb-5"
        />
        <el-form label-position="top" :disabled="!bindingReady || bindingSaving">
          <el-form-item label="Skills">
            <el-select v-model="binding.skills" multiple filterable class="w-full" placeholder="选择技能">
              <el-option
                v-for="item in skills"
                :key="item.id"
                :label="`${item.skillName} (${item.skillKey})${item.status === '1' ? ' · 已停用' : ''}`"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="MCP Servers">
            <el-select v-model="binding.mcps" multiple filterable class="w-full" placeholder="选择工具服务">
              <el-option
                v-for="item in mcps"
                :key="item.id"
                :label="`${item.mcpName}${item.status === '1' ? ' · 已停用' : ''}`"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="子 Agents">
            <el-select
              v-model="binding.subagents"
              multiple
              filterable
              class="w-full"
              placeholder="选择平台配置或外部服务子 Agent"
            >
              <el-option
                v-for="item in subagents"
                :key="item.id"
                :label="`${item.agentName} · ${item.agentType}${item.status === '1' ? ' · 已停用' : ''}`"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button :disabled="bindingSaving" @click="bindingVisible = false">取消</el-button>
        <el-button type="primary" :loading="bindingSaving" :disabled="!bindingReady" @click="saveBindings">
          保存绑定
        </el-button>
      </template>
    </el-drawer>
    <ResourceAuthDialog ref="authRef" @saved="getList" />
    <ResourceVersionDialog ref="versionRef" @rolled-back="getList" />
    <DefaultMainAgentDialog v-if="defaultAgents" :agents="defaultAgents" @closed="defaultAgents = undefined" />
    <AgentPublishDialog
      v-if="publishAgent"
      :agent-id="publishAgent.id"
      @closed="publishAgent = undefined"
      @saved="getList"
    />
  </div>
</template>

<style scoped>
.publish-cell {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
}
.publish-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #15835b;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.3;
  white-space: nowrap;
}
.publish-status::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #16a36f;
  flex-shrink: 0;
}
.publish-protocols {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}
.publish-protocols small {
  padding: 1px 5px;
  border-radius: 4px;
  background: #edf4ff;
  color: #365a91;
  font-size: 11px;
  line-height: 1.4;
  white-space: nowrap;
}
:deep(.multi-agent-actions .cell) {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 12px;
}
:deep(.multi-agent-actions .el-button + .el-button) {
  margin-left: 0;
}
.multi-agent-dialog {
  max-width: calc(100vw - 32px);
}
.multi-agent-dialog.el-dialog :deep(.el-dialog__header) {
  padding-right: 64px;
}
.multi-agent-dialog :deep(.el-form-item) {
  margin-bottom: 22px;
}

.agent-type-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  width: 100%;
}
.agent-type-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 5px;
  padding: 11px 14px;
  border-radius: 10px;
  border: 1px solid var(--el-border-color-light, #e4e7ed);
  background: var(--el-bg-color, #fff);
  text-align: left;
  cursor: pointer;
  line-height: 1.4;
  transition: border-color 0.16s ease, background-color 0.16s ease, box-shadow 0.16s ease;
}
.agent-type-card:hover:not(.is-disabled) {
  border-color: #b8cdfa;
  background: #fafcff;
}
.agent-type-card.is-active {
  border-color: var(--el-color-primary, #409eff);
  background: #f3f8ff;
  box-shadow: 0 0 0 1px rgba(64, 158, 255, 0.12);
}
.agent-type-card.is-disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.agent-type-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  gap: 8px;
}
.agent-type-card-title {
  font-size: 13.5px;
  font-weight: 500;
  color: var(--el-text-color-primary, #1f2937);
}
.agent-type-card.is-active .agent-type-card-title {
  color: var(--el-color-primary, #2563eb);
  font-weight: 600;
}
.agent-type-card-indicator {
  width: 14px;
  height: 14px;
  border-radius: 999px;
  border: 1.5px solid #cfd6e4;
  flex-shrink: 0;
  position: relative;
  transition: border-color 0.16s ease, background-color 0.16s ease;
}
.agent-type-card.is-active .agent-type-card-indicator {
  border-color: var(--el-color-primary, #409eff);
  background: var(--el-color-primary, #409eff);
}
.agent-type-card.is-active .agent-type-card-indicator::after {
  content: '';
  position: absolute;
  inset: 3px;
  border-radius: 999px;
  background: #fff;
}
.agent-type-card-desc {
  font-size: 11.5px;
  color: var(--el-text-color-secondary, #8a94a6);
  line-height: 1.45;
}
@media (max-width: 640px) {
  .agent-type-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.discovery-json {
  max-height: 320px;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 12px;
  background: var(--el-fill-color-light);
  border-radius: 6px;
}
</style>
