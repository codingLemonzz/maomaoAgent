<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus';
import { getCurrentInstance, onMounted, reactive, ref, toRefs } from 'vue';
import * as api from '@/api/multiAgent/mcp';
import {
  authTypes,
  scopeOptions,
  type Id,
  type McpQuery,
  type McpServer,
  type McpServerForm,
  type McpTool
} from '@/api/multiAgent/types';
import { useDict } from '@/utils/dict';
import InlineResourceAuthFields from '../components/InlineResourceAuthFields.vue';
import ResourceAuthDialog from '../components/ResourceAuthDialog.vue';

defineOptions({ name: 'MultiAgentMcp' });
const { proxy } = getCurrentInstance()!;
const { sys_normal_disable } = toRefs(useDict('sys_normal_disable'));
const rows = ref<McpServer[]>([]);
const total = ref(0);
const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const query = reactive<McpQuery>({ pageNum: 1, pageSize: 10, mcpName: '', mcpCode: '', status: undefined });
const visible = ref(false);
const formRef = ref<FormInstance>();
const authRef = ref<InstanceType<typeof ResourceAuthDialog>>();
const inlineAuthRef = ref<InstanceType<typeof InlineResourceAuthFields>>();
const form = ref<McpServerForm>({ mcpCode: '', mcpName: '', endpointUrl: '' });
const discovering = ref<Id>();
const toolsVisible = ref(false);
const toolsTitle = ref('Tools');
const tools = ref<McpTool[]>([]);
const rules: FormRules = {
  mcpCode: [{ required: true, message: '请输入服务编码', trigger: 'blur' }],
  mcpName: [{ required: true, message: '请输入服务名称', trigger: 'blur' }],
  endpointUrl: [
    { required: true, message: '请输入服务地址', trigger: 'blur' },
    { pattern: /^https?:\/\/\S+$/i, message: '请输入有效的 HTTP(S) 地址', trigger: 'blur' }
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
async function edit(row?: McpServer) {
  form.value = {
    mcpCode: '',
    mcpName: '',
    endpointUrl: '',
    transport: 'STREAMABLE_HTTP',
    authType: 'NONE',
    authHeader: '',
    authSecretEnc: undefined,
    passUserJwt: '1',
    scopeType: 'PRIVATE',
    status: '0',
    remark: ''
  };
  if (row) {
    const { data } = await api.get(row.id);
    Object.assign(form.value, data);
  }
  visible.value = true;
  inlineAuthRef.value?.reset(form.value.id);
  formRef.value?.clearValidate();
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
    const data: McpServerForm = {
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
async function remove(row: McpServer) {
  await proxy?.$modal.confirm(`确认删除 MCP 服务「${row.mcpName}」？`);
  await api.remove(row.id);
  proxy?.$modal.msgSuccess('删除成功');
  await getList();
}
async function showTools(row: McpServer, probe = false) {
  discovering.value = row.id;
  try {
    if (probe) {
      const { data } = await api.discover(row.id);
      row.healthStatus = data?.healthStatus || 'UNKNOWN';
      row.lastCheckTime = data?.lastCheckTime;
      if (!data?.reachable) {
        proxy?.$modal.msgWarning('探测失败，请检查服务地址和鉴权；上次工具缓存已保留');
        return;
      }
      tools.value = data.tools || [];
      row.toolsCacheJson = JSON.stringify(tools.value);
      proxy?.$modal.msgSuccess(`发现 ${tools.value.length} 个工具`);
    } else {
      const { data } = await api.get(row.id);
      try {
        const cached = JSON.parse(data?.toolsCacheJson || '[]');
        tools.value = Array.isArray(cached) ? cached : cached.tools || [];
      } catch {
        tools.value = [];
        proxy?.$modal.msgWarning('工具缓存无效，请重新探测');
      }
    }
    toolsTitle.value = `${row.mcpName} · Tools`;
    toolsVisible.value = true;
  } finally {
    discovering.value = undefined;
  }
}
onMounted(getList);
</script>

<template>
  <div class="p-2 app-container">
    <el-card v-show="showSearch" shadow="hover" class="mb-3">
      <el-form :model="query" :inline="true">
        <el-form-item label="服务名称">
          <el-input
            v-model="query.mcpName"
            clearable
            @keyup.enter="
              query.pageNum = 1;
              getList();
            "
          />
        </el-form-item>
        <el-form-item label="服务编码">
          <el-input
            v-model="query.mcpCode"
            clearable
            @keyup.enter="
              query.pageNum = 1;
              getList();
            "
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable class="!w-30">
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
              Object.assign(query, { mcpName: '', mcpCode: '', status: undefined, pageNum: 1 });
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
          <strong>MCP 工具服务</strong>
          <div class="flex items-center gap-3">
            <el-button v-hasPermi="['multiAgent:mcp:add']" type="primary" icon="Plus" @click="edit()">
              注册服务
            </el-button>
            <right-toolbar v-model:show-search="showSearch" @query-table="getList" />
          </div>
        </div>
      </template>
      <el-table v-loading="loading" :data="rows">
        <el-table-column label="服务名称" prop="mcpName" min-width="150" />
        <el-table-column label="编码" prop="mcpCode" min-width="140" />
        <el-table-column label="传输方式" prop="transport" min-width="160" />
        <el-table-column label="服务地址" prop="endpointUrl" min-width="220" show-overflow-tooltip />
        <el-table-column label="JWT 透传" width="105">
          <template #default="{ row }">{{ row.passUserJwt === '1' ? '开启' : '关闭' }}</template>
        </el-table-column>
        <el-table-column label="可见范围" width="110">
          <template #default="{ row }">
            {{ scopeOptions.find(item => item.value === row.scopeType)?.label }}
          </template>
        </el-table-column>
        <el-table-column label="健康" width="100">
          <template #default="{ row }">
            <el-tag :type="row.healthStatus === 'UP' ? 'success' : row.healthStatus === 'DOWN' ? 'danger' : 'info'">
              {{ row.healthStatus || 'UNKNOWN' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <dict-tag :options="sys_normal_disable" :value="row.status" />
          </template>
        </el-table-column>
        <el-table-column class-name="multi-agent-actions" label="操作" width="340" fixed="right">
          <template #default="{ row }">
            <el-button v-hasPermi="['multiAgent:mcp:edit']" link type="primary" @click="edit(row as McpServer)">
              编辑
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:mcp:edit']"
              link
              type="primary"
              :loading="discovering === row.id"
              :disabled="discovering !== undefined"
              @click="showTools(row as McpServer, true)"
            >
              探测 Tools
            </el-button>
            <el-button v-hasPermi="['multiAgent:mcp:query']" link type="primary" @click="showTools(row as McpServer)">
              工具缓存
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:mcp:edit']"
              link
              type="primary"
              @click="authRef?.open('MCP', row.id, row.mcpName, row.scopeType)"
            >
              授权
            </el-button>
            <el-button v-hasPermi="['multiAgent:mcp:remove']" link type="danger" @click="remove(row as McpServer)">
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
      :title="form.id ? '编辑 MCP 服务' : '注册 MCP 服务'"
      width="740px"
      append-to-body
      :close-on-click-modal="false"
      :show-close="!saving"
      :close-on-press-escape="!saving"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px" :disabled="saving">
        <el-form-item label="服务名称" prop="mcpName"><el-input v-model="form.mcpName" maxlength="100" /></el-form-item>
        <el-form-item label="服务编码" prop="mcpCode"><el-input v-model="form.mcpCode" maxlength="64" /></el-form-item>
        <el-form-item label="传输协议">
          <el-select v-model="form.transport">
            <el-option label="Streamable HTTP" value="STREAMABLE_HTTP" />
            <el-option label="SSE" value="SSE" />
          </el-select>
        </el-form-item>
        <el-form-item label="服务地址" prop="endpointUrl">
          <el-input v-model="form.endpointUrl" maxlength="500" placeholder="https://mcp.example.com/mcp" />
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
            :placeholder="form.id ? '留空保留已保存密钥' : '输入认证密钥'"
          />
        </el-form-item>
        <el-form-item label="用户 JWT 透传">
          <el-switch v-model="form.passUserJwt" active-value="1" inactive-value="0" />
        </el-form-item>
        <el-form-item label="可见范围">
          <InlineResourceAuthFields
            ref="inlineAuthRef"
            v-model:scope-type="form.scopeType"
            resource-type="MCP"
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
        <el-button :disabled="saving" @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
    <el-drawer v-model="toolsVisible" :title="toolsTitle" size="min(680px, 95vw)" append-to-body>
      <el-empty v-if="!tools.length" description="暂无工具，请先点击「探测 Tools」" />
      <el-card v-for="tool in tools" :key="tool.name" shadow="never" class="mb-3">
        <strong>{{ tool.name }}</strong>
        <p>{{ tool.description || '暂无说明' }}</p>
        <pre class="tool-schema">{{ JSON.stringify(tool.inputSchema || {}, null, 2) }}</pre>
      </el-card>
    </el-drawer>
    <ResourceAuthDialog ref="authRef" @saved="getList" />
  </div>
</template>

<style scoped>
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

.tool-schema {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 12px;
  background: var(--el-fill-color-light);
  border-radius: 6px;
}
</style>
