<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus';
import { getCurrentInstance, onMounted, reactive, ref, toRefs } from 'vue';
import * as api from '@/api/multiAgent/model';
import { scopeOptions, type ModelConfig, type ModelForm, type ModelQuery } from '@/api/multiAgent/types';
import { useDict } from '@/utils/dict';
import InlineResourceAuthFields from '../components/InlineResourceAuthFields.vue';
import ResourceAuthDialog from '../components/ResourceAuthDialog.vue';

defineOptions({ name: 'MultiAgentModel' });
const { proxy } = getCurrentInstance()!;
const { sys_normal_disable } = toRefs(useDict('sys_normal_disable'));
const rows = ref<ModelConfig[]>([]);
const total = ref(0);
const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const filters = { modelName: '', modelCode: '', provider: '', scopeType: undefined, status: undefined };
const query = reactive<ModelQuery>({ pageNum: 1, pageSize: 10, ...filters });
const visible = ref(false);
const formRef = ref<FormInstance>();
const authRef = ref<InstanceType<typeof ResourceAuthDialog>>();
const inlineAuthRef = ref<InstanceType<typeof InlineResourceAuthFields>>();
const form = ref<ModelForm>({ modelCode: '', modelName: '' });
const editingHasApiKey = ref(false);
const rules: FormRules = {
  modelCode: [
    { required: true, message: '请输入模型编码', trigger: 'blur' },
    { pattern: /^\S+$/, message: '模型编码不能包含空格', trigger: 'blur' }
  ],
  modelName: [{ required: true, whitespace: true, message: '请输入模型名称', trigger: 'blur' }],
  provider: [{ max: 64, message: '提供方不能超过 64 个字符', trigger: 'change' }],
  baseUrl: [{ pattern: /^https?:\/\/\S+$/i, message: '请输入有效的 HTTP(S) 地址', trigger: 'blur' }]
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
function search() {
  query.pageNum = 1;
  void getList();
}
async function edit(row?: ModelConfig) {
  const data = row ? (await api.get(row.id)).data : undefined;
  if (row && !data) return;
  editingHasApiKey.value = !!data?.hasApiKey;
  form.value = {
    id: data?.id,
    modelCode: data?.modelCode ?? '',
    modelName: data?.modelName ?? '',
    provider: data?.provider ?? 'openai-compatible',
    baseUrl: data?.baseUrl ?? '',
    apiKeyEnc: undefined,
    clearApiKey: false,
    contextWindow: data?.contextWindow ?? 131072,
    inputPricePerMillion: data?.inputPricePerMillion ?? 0,
    outputPricePerMillion: data?.outputPricePerMillion ?? 0,
    cacheReadPricePerMillion: data?.cacheReadPricePerMillion ?? 0,
    currency: data?.currency ?? 'CNY',
    sortOrder: data?.sortOrder ?? 0,
    isDefault: data?.isDefault ?? '0',
    scopeType: data?.scopeType ?? 'PRIVATE',
    status: data?.status ?? '0',
    remark: data?.remark ?? ''
  };
  visible.value = true;
  inlineAuthRef.value?.reset(form.value.id);
  formRef.value?.clearValidate();
}
async function save() {
  if (!(await formRef.value?.validate().catch(() => false)) || saving.value) return;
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
    const data: ModelForm = {
      ...form.value,
      apiKeyEnc: form.value.clearApiKey ? undefined : form.value.apiKeyEnc || undefined,
      ...(authGrants !== undefined ? { authGrants } : {})
    };
    await (data.id != null ? api.update(data) : api.add(data));
    proxy?.$modal.msgSuccess('保存成功');
    visible.value = false;
    await getList();
  } finally {
    saving.value = false;
  }
}
async function remove(row: ModelConfig) {
  await proxy?.$modal.confirm(`确认删除模型「${row.modelName}」？`);
  await api.remove(row.id);
  proxy?.$modal.msgSuccess('删除成功');
  await getList();
}
onMounted(getList);
</script>

<template>
  <div class="p-2 app-container">
    <el-card v-show="showSearch" shadow="hover" class="mb-3">
      <el-form :model="query" :inline="true">
        <el-form-item label="模型名称">
          <el-input v-model="query.modelName" clearable @keyup.enter="search" />
        </el-form-item>
        <el-form-item label="模型编码">
          <el-input v-model="query.modelCode" clearable @keyup.enter="search" />
        </el-form-item>
        <el-form-item label="提供方">
          <el-input v-model="query.provider" clearable @keyup.enter="search" />
        </el-form-item>
        <el-form-item label="可见范围">
          <el-select v-model="query.scopeType" clearable class="!w-35">
            <el-option v-for="item in scopeOptions" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable class="!w-30">
            <el-option v-for="item in sys_normal_disable" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" icon="Search" @click="search">搜索</el-button>
          <el-button
            icon="Refresh"
            @click="
              Object.assign(query, filters);
              search();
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
          <strong>模型管理</strong>
          <div class="flex items-center gap-3">
            <el-button v-hasPermi="['multiAgent:model:add']" type="primary" icon="Plus" @click="edit()">
              新增模型
            </el-button>
            <right-toolbar v-model:show-search="showSearch" @query-table="getList" />
          </div>
        </div>
      </template>
      <el-table v-loading="loading" :data="rows">
        <el-table-column label="模型名称" prop="modelName" min-width="170">
          <template #default="{ row }">
            {{ row.modelName }}
            <el-tag v-if="row.isDefault === '1'" type="success" size="small" class="ml-1">默认</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="模型编码" prop="modelCode" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <code>{{ row.modelCode }}</code>
          </template>
        </el-table-column>
        <el-table-column label="提供方" prop="provider" min-width="150" show-overflow-tooltip />
        <el-table-column label="上下文窗口" width="110">
          <template #default="{ row }">
            <el-tooltip v-if="row.contextWindow" :content="String(row.contextWindow)" placement="top">
              <span>{{ Number((row.contextWindow / 1024).toFixed(1)) }}K</span>
            </el-tooltip>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="独立端点" prop="baseUrl" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.baseUrl">{{ row.baseUrl }}</span>
            <span v-else class="text-gray">默认网关</span>
          </template>
        </el-table-column>
        <el-table-column label="API 密钥" width="140">
          <template #default="{ row }">
            <el-tag :type="row.hasApiKey ? 'success' : 'info'">
              {{ row.hasApiKey ? '已配置独立密钥' : '默认网关' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="参考单价 (元/1M)" min-width="165">
          <template #default="{ row }">
            <span v-if="Number(row.inputPricePerMillion) > 0 || Number(row.outputPricePerMillion) > 0" class="text-xs">
              入 ¥{{ Number(row.inputPricePerMillion || 0).toFixed(2) }} / 出 ¥{{ Number(row.outputPricePerMillion || 0).toFixed(2) }}
            </span>
            <span v-else class="text-gray text-xs">免费 / 自托管</span>
          </template>
        </el-table-column>
        <el-table-column label="可见范围" width="110">
          <template #default="{ row }">
            {{ scopeOptions.find(item => item.value === row.scopeType)?.label }}
          </template>
        </el-table-column>
        <el-table-column label="排序" prop="sortOrder" width="80" />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <dict-tag :options="sys_normal_disable" :value="row.status" />
          </template>
        </el-table-column>
        <el-table-column class-name="multi-agent-actions" label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button v-hasPermi="['multiAgent:model:edit']" link type="primary" @click="edit(row as ModelConfig)">
              编辑
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:model:edit']"
              link
              type="primary"
              @click="authRef?.open('MODEL', row.id, row.modelName, row.scopeType || 'ALL')"
            >
              授权
            </el-button>
            <el-button v-hasPermi="['multiAgent:model:remove']" link type="danger" @click="remove(row as ModelConfig)">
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
      :title="form.id != null ? '编辑模型' : '新增模型'"
      width="800px"
      append-to-body
      :close-on-click-modal="false"
      :show-close="!saving"
      :close-on-press-escape="!saving"
      @closed="form.apiKeyEnc = undefined"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px" :disabled="saving">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="模型名称" prop="modelName">
              <el-input v-model="form.modelName" maxlength="100" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="模型编码" prop="modelCode">
              <el-input v-model="form.modelCode" maxlength="100" placeholder="上游 API 实际模型标识，如 deepseek-chat" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="提供方" prop="provider">
          <el-select
            v-model="form.provider"
            filterable
            allow-create
            default-first-option
            clearable
            placeholder="选择或输入提供方"
          >
            <el-option
              v-for="item in ['openai-compatible', 'deepseek', 'qwen', 'openai']"
              :key="item"
              :label="item"
              :value="item"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="独立端点" prop="baseUrl">
          <el-input v-model="form.baseUrl" maxlength="500" placeholder="留空使用网关默认地址" />
        </el-form-item>
        <el-form-item label="API 密钥">
          <el-input
            v-model="form.apiKeyEnc"
            type="password"
            show-password
            maxlength="1000"
            autocomplete="new-password"
            :disabled="form.clearApiKey"
            placeholder="留空使用网关默认密钥；编辑时留空保持现有密钥不变"
          />
          <el-checkbox v-if="editingHasApiKey" v-model="form.clearApiKey">清空独立密钥</el-checkbox>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="上下文窗口">
              <el-input-number v-model="form.contextWindow" :min="1024" :step="4096" :precision="0" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="排序">
              <el-input-number v-model="form.sortOrder" :precision="0" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="8">
            <el-form-item label="输入单价">
              <el-input-number
                v-model="form.inputPricePerMillion"
                :min="0"
                :step="0.5"
                :precision="4"
                controls-position="right"
                class="!w-full"
              />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="输出单价">
              <el-input-number
                v-model="form.outputPricePerMillion"
                :min="0"
                :step="0.5"
                :precision="4"
                controls-position="right"
                class="!w-full"
              />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="缓存单价">
              <el-input-number
                v-model="form.cacheReadPricePerMillion"
                :min="0"
                :step="0.1"
                :precision="4"
                controls-position="right"
                class="!w-full"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <div class="mb-4 ml-27.5 text-xs text-gray">
          单位：元 / 百万 Token（自托管免费模型填 0；修改单价后可在「Token消耗统计」中一键重算历史成本）
        </div>
        <el-form-item label="默认模型">
          <el-switch v-model="form.isDefault" active-value="1" inactive-value="0" />
          <span class="ml-3 text-xs text-gray">设为默认将自动取消其他模型的默认标记</span>
        </el-form-item>
        <el-form-item label="可见范围">
          <InlineResourceAuthFields
            ref="inlineAuthRef"
            v-model:scope-type="form.scopeType"
            resource-type="MODEL"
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
</style>
