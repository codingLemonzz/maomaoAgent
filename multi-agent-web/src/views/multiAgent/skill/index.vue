<script setup lang="ts">
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import { getCurrentInstance, onMounted, reactive, ref, toRefs } from 'vue';
import * as api from '@/api/multiAgent/skill';
import { scopeOptions, type Skill, type SkillForm, type SkillQuery } from '@/api/multiAgent/types';
import { useDict } from '@/utils/dict';
import { saveBlob } from '@/utils/save';
import InlineResourceAuthFields from '../components/InlineResourceAuthFields.vue';
import ResourceAuthDialog from '../components/ResourceAuthDialog.vue';
import ResourceVersionDialog from '../components/ResourceVersionDialog.vue';
import PythonDepsDialog from './components/PythonDepsDialog.vue';
import SkillIdeDialog from './components/SkillIdeDialog.vue';
import SkillZipImportDialog from './components/SkillZipImportDialog.vue';

defineOptions({ name: 'MultiAgentSkill' });
const { proxy } = getCurrentInstance()!;
const { sys_normal_disable } = toRefs(useDict('sys_normal_disable'));
const rows = ref<Skill[]>([]);
const total = ref(0);
const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const query = reactive<SkillQuery>({ pageNum: 1, pageSize: 10, skillName: '', skillKey: '', status: undefined });
const visible = ref(false);
const formRef = ref<FormInstance>();
const authRef = ref<InstanceType<typeof ResourceAuthDialog>>();
const versionRef = ref<InstanceType<typeof ResourceVersionDialog>>();
const inlineAuthRef = ref<InstanceType<typeof InlineResourceAuthFields>>();
const zipRef = ref<InstanceType<typeof SkillZipImportDialog>>();
const ideRef = ref<InstanceType<typeof SkillIdeDialog>>();
const depsRef = ref<InstanceType<typeof PythonDepsDialog>>();
const markdownInput = ref<HTMLInputElement>();
const form = ref<SkillForm>({ skillKey: '', skillName: '', skillMdContent: '' });
const rules: FormRules = {
  skillKey: [
    { required: true, message: '请输入技能标识', trigger: 'blur' },
    {
      pattern: /^[a-z0-9]+(?:-[a-z0-9]+)*$/,
      message: '仅支持小写字母、数字和单个连字符（kebab-case）',
      trigger: 'blur'
    }
  ],
  skillName: [{ required: true, message: '请输入技能名称', trigger: 'blur' }],
  skillMdContent: [{ required: true, message: '请输入 SKILL.md 正文', trigger: 'blur' }]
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
async function edit(row?: Skill) {
  form.value = {
    skillKey: '',
    skillName: '',
    skillMdContent: '',
    description: '',
    whenToUse: '',
    version: '1.0.0',
    riskLevel: 'LOW',
    allowWebFetch: '0',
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
    const payload: SkillForm = { ...form.value, ...(authGrants !== undefined ? { authGrants } : {}) };
    await (payload.id ? api.update(payload) : api.add(payload));
    proxy?.$modal.msgSuccess('保存成功');
    visible.value = false;
    await getList();
  } finally {
    saving.value = false;
  }
}
async function remove(row: Skill) {
  await proxy?.$modal.confirm(`确认删除技能「${row.skillName}」？`);
  await api.remove(row.id);
  proxy?.$modal.msgSuccess('删除成功');
  await getList();
}
async function exportZip(row: Skill) {
  saveBlob(await api.exportPackage(row.id), `${row.skillKey}-${row.version || '1.0.0'}.zip`);
}
function packageLabel(row: Skill) {
  let count = 0;
  try {
    const files = JSON.parse(row.fileManifestJson || 'null');
    if (Array.isArray(files)) count = files.filter(file => !file.directory).length;
  } catch {
    /* 旧数据缺少有效清单时保留仅指令显示。 */
  }
  if (row.hasScripts === '1') return `含脚本 · ${count} 文件`;
  return count ? `${count} 文件` : '仅指令';
}
async function fillMarkdown(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || saving.value) return;
  if (!/\.md$/i.test(file.name) || file.size > 5 * 1024 * 1024) {
    ElMessage.warning('请选择不超过 5MB 的 Markdown 文件');
    return;
  }
  form.value.skillMdContent = await file.text();
}
onMounted(getList);
</script>

<template>
  <div class="p-2 app-container">
    <el-card v-show="showSearch" shadow="hover" class="mb-3">
      <el-form :inline="true" :model="query">
        <el-form-item label="技能名称">
          <el-input
            v-model="query.skillName"
            clearable
            @keyup.enter="
              query.pageNum = 1;
              getList();
            "
          />
        </el-form-item>
        <el-form-item label="技能标识">
          <el-input
            v-model="query.skillKey"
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
              Object.assign(query, { skillName: '', skillKey: '', status: undefined, pageNum: 1 });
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
          <strong>Skill 技能包</strong>
          <div class="skill-header-actions flex flex-wrap items-center gap-3">
            <el-button v-hasPermi="['multiAgent:skill:add']" icon="Upload" @click="zipRef?.open()">导入 ZIP</el-button>
            <el-button v-hasPermi="['multiAgent:skill:deps']" icon="Box" @click="depsRef?.open()">
              Python 依赖管理
            </el-button>
            <el-button v-hasPermi="['multiAgent:skill:add']" type="primary" icon="Plus" @click="edit()">
              新增技能
            </el-button>
            <right-toolbar v-model:show-search="showSearch" @query-table="getList" />
          </div>
        </div>
      </template>
      <el-table v-loading="loading" :data="rows">
        <el-table-column label="名称" prop="skillName" min-width="150" />
        <el-table-column label="标识" prop="skillKey" min-width="170" />
        <el-table-column label="使用时机" prop="whenToUse" min-width="180" show-overflow-tooltip />
        <el-table-column label="版本" prop="version" width="100" />
        <el-table-column label="技能包" min-width="155">
          <template #default="{ row }">
            <el-tag size="small" :type="row.hasScripts === '1' ? 'warning' : 'primary'">
              {{ packageLabel(row as Skill) }}
            </el-tag>
            <el-tag v-if="row.allowWebFetch === '1'" size="small" type="success" class="ml-1">联网</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="风险" width="110">
          <template #default="{ row }">
            <el-tag :type="row.riskLevel === 'HIGH' ? 'danger' : row.riskLevel === 'MEDIUM' ? 'warning' : 'success'">
              {{ row.riskLevel }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="可见范围" width="120">
          <template #default="{ row }">
            {{ scopeOptions.find(item => item.value === row.scopeType)?.label }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <dict-tag :options="sys_normal_disable" :value="row.status" />
          </template>
        </el-table-column>
        <el-table-column class-name="multi-agent-actions" label="操作" width="360" fixed="right">
          <template #default="{ row }">
            <el-button v-hasPermi="['multiAgent:skill:edit']" link type="primary" @click="ideRef?.open(row as Skill)">
              IDE / 文件
            </el-button>
            <el-button v-hasPermi="['multiAgent:skill:edit']" link type="primary" @click="edit(row as Skill)">
              编辑
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:skill:query']"
              link
              type="primary"
              @click="versionRef?.open('SKILL', row.id, row.skillName)"
            >
              版本
            </el-button>
            <el-button v-hasPermi="['multiAgent:skill:query']" link type="primary" @click="exportZip(row as Skill)">
              导出
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:skill:edit']"
              link
              type="primary"
              @click="authRef?.open('SKILL', row.id, row.skillName, row.scopeType)"
            >
              授权
            </el-button>
            <el-button v-hasPermi="['multiAgent:skill:remove']" link type="danger" @click="remove(row as Skill)">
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
      :title="form.id ? '编辑技能' : '新增技能'"
      width="860px"
      append-to-body
      :close-on-click-modal="false"
      :show-close="!saving"
      :close-on-press-escape="!saving"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px" :disabled="saving">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="技能名称" prop="skillName">
              <el-input v-model="form.skillName" maxlength="100" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="技能标识" prop="skillKey">
              <el-input v-model="form.skillKey" maxlength="64" placeholder="data-analysis-python" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="能力说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="1000" />
        </el-form-item>
        <el-form-item label="使用时机">
          <el-input
            v-model="form.whenToUse"
            type="textarea"
            :rows="2"
            maxlength="1000"
            placeholder="描述主脑应在什么场景加载该技能"
          />
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="版本"><el-input v-model="form.version" maxlength="32" /></el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="风险等级">
              <el-select v-model="form.riskLevel">
                <el-option v-for="value in ['LOW', 'MEDIUM', 'HIGH']" :key="value" :value="value" :label="value" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="SKILL.md" prop="skillMdContent">
          <el-button size="small" :disabled="saving" class="mb-2" @click="markdownInput?.click()">
            从本地 SKILL.md 填充
          </el-button>
          <input
            ref="markdownInput"
            type="file"
            accept=".md,text/markdown"
            hidden
            aria-label="选择本地 SKILL.md"
            @change="fillMarkdown"
          />
          <el-input
            v-model="form.skillMdContent"
            type="textarea"
            :rows="16"
            class="skill-editor"
            placeholder="# 技能说明&#10;&#10;输入完整 Markdown 指令"
          />
        </el-form-item>
        <el-form-item label="允许联网抓取">
          <el-switch v-model="form.allowWebFetch" active-value="1" inactive-value="0" />
          <span class="ml-3 text-xs text-gray">
            开启后，获得此技能授权的用户在对话中才可使用内置 web_fetch 公网抓取工具；收回授权将同步禁用联网
          </span>
        </el-form-item>
        <el-form-item label="可见范围">
          <InlineResourceAuthFields
            ref="inlineAuthRef"
            v-model:scope-type="form.scopeType"
            resource-type="SKILL"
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
    <ResourceVersionDialog ref="versionRef" @rolled-back="getList" />
    <SkillZipImportDialog ref="zipRef" @imported="getList" @install-deps="depsRef?.open($event)" />
    <SkillIdeDialog ref="ideRef" @changed="getList" @install-deps="depsRef?.open($event)" />
    <PythonDepsDialog ref="depsRef" />
  </div>
</template>

<style scoped>
.skill-header-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
:deep(.multi-agent-actions .cell) {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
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

.skill-editor :deep(textarea) {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  line-height: 1.6;
  tab-size: 2;
}
</style>
