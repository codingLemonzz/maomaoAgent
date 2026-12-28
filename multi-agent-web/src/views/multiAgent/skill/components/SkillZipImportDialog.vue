<script setup lang="ts">
import { ElMessage, type FormInstance, type FormRules, type UploadFile } from 'element-plus';
import { computed, ref } from 'vue';
import * as api from '@/api/multiAgent/skill';
import { scopeOptions, type SkillForm, type SkillPackageInspect } from '@/api/multiAgent/types';
import { buildFileTree, formatFileSize, validateSkillZip } from '../skillIdeHelpers';

const emit = defineEmits<{ imported: []; installDeps: [requirements: string] }>();
const visible = ref(false);
const inspecting = ref(false);
const saving = ref(false);
const file = ref<File>();
const inspection = ref<SkillPackageInspect>();
const overwrite = ref(true);
const installAfterImport = ref(false);
const error = ref('');
const formRef = ref<FormInstance>();
const form = ref<SkillForm>({ skillKey: '', skillName: '', skillMdContent: '' });
const tree = computed(() => buildFileTree(inspection.value?.files || []));
const conflict = computed(() => inspection.value?.existingSkillId != null);
const rules: FormRules = {
  skillName: [{ required: true, message: '请输入技能名称', trigger: 'blur' }],
  skillKey: [
    { required: true, message: '请输入技能标识', trigger: 'blur' },
    { pattern: /^[a-z0-9]+(?:-[a-z0-9]+)*$/, message: '仅支持小写字母、数字和单个连字符', trigger: 'blur' }
  ],
  version: [{ required: true, message: '请输入版本', trigger: 'blur' }]
};
function open() {
  if (inspecting.value || saving.value) return;
  file.value = undefined;
  inspection.value = undefined;
  installAfterImport.value = false;
  error.value = '';
  visible.value = true;
}
async function inspect(upload: UploadFile) {
  if (!upload.raw || inspecting.value || saving.value) return;
  file.value = undefined;
  inspection.value = undefined;
  error.value = '';
  const invalid = validateSkillZip(upload.raw);
  if (invalid) {
    error.value = invalid;
    return;
  }
  inspecting.value = true;
  try {
    const { data } = await api.inspectPackage(upload.raw);
    if (!data) throw new Error('未收到技能包预检结果');
    file.value = upload.raw;
    inspection.value = data;
    overwrite.value = true;
    installAfterImport.value = false;
    form.value = {
      skillKey: data.skillKey,
      skillName: data.skillName,
      version: data.version,
      description: data.description,
      whenToUse: data.whenToUse,
      skillMdContent: data.skillMdContent,
      riskLevel: data.suggestedRiskLevel,
      scopeType: 'PRIVATE',
      status: '0',
      remark: ''
    };
    formRef.value?.clearValidate();
  } catch (e) {
    error.value = e instanceof Error ? e.message : '预检失败';
  } finally {
    inspecting.value = false;
  }
}
async function submit() {
  if (saving.value || inspecting.value || !file.value || !inspection.value) return;
  if (!(await formRef.value?.validate().catch(() => false))) return;
  if (conflict.value && !overwrite.value && form.value.skillKey === inspection.value.skillKey) {
    error.value = '另存为新技能时，请修改技能标识';
    return;
  }
  saving.value = true;
  error.value = '';
  try {
    const data = new FormData();
    data.append('file', file.value);
    for (const field of [
      'skillName',
      'skillKey',
      'version',
      'description',
      'whenToUse',
      'riskLevel',
      'scopeType',
      'status',
      'remark'
    ] as const) {
      data.append(field, form.value[field] || '');
    }
    data.append('overwrite', String(conflict.value && overwrite.value));
    await api.importPackage(data);
    ElMessage.success('技能包导入成功');
    visible.value = false;
    emit('imported');
    if (installAfterImport.value && inspection.value.requirements.length)
      emit('installDeps', inspection.value.requirements.join('\n'));
  } catch (e) {
    error.value = e instanceof Error ? e.message : '导入失败';
  } finally {
    saving.value = false;
  }
}
defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="visible"
    title="导入单个技能 ZIP"
    width="920px"
    append-to-body
    class="skill-zip-dialog"
    :close-on-click-modal="false"
    :show-close="!saving && !inspecting"
    :close-on-press-escape="!saving && !inspecting"
  >
    <el-upload
      drag
      accept=".zip"
      :auto-upload="false"
      :show-file-list="false"
      :file-list="[]"
      :disabled="saving || inspecting"
      :on-change="inspect"
      class="zip-upload"
    >
      <el-icon size="30"><UploadFilled /></el-icon>
      <div>{{ inspecting ? '正在预检技能包…' : file?.name || '拖拽 ZIP 到此处，或点击选择' }}</div>
      <div class="text-xs text-gray mt-2">单个技能包，包含根目录 SKILL.md，最大 20MB</div>
    </el-upload>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="my-3" />
    <template v-if="inspection">
      <el-alert
        v-if="conflict"
        type="warning"
        :closable="false"
        show-icon
        class="my-3"
        :title="`已存在技能 ${inspection.skillKey}：现有版本 ${inspection.existingVersion || '未标注'} → 新版本 ${form.version}`"
      >
        <el-radio-group
          v-model="overwrite"
          :disabled="saving"
          @change="overwrite && (form.skillKey = inspection!.skillKey)"
        >
          <el-radio :value="true">覆盖升级已有技能</el-radio>
          <el-radio :value="false">修改标识另存为新技能</el-radio>
        </el-radio-group>
      </el-alert>
      <div class="zip-columns">
        <el-form ref="formRef" :model="form" :rules="rules" :disabled="saving" label-width="90px">
          <el-form-item label="技能名称" prop="skillName">
            <el-input v-model="form.skillName" maxlength="100" />
          </el-form-item>
          <el-form-item label="技能标识" prop="skillKey">
            <el-input v-model="form.skillKey" maxlength="64" :disabled="conflict && overwrite" />
          </el-form-item>
          <el-form-item label="版本" prop="version"><el-input v-model="form.version" maxlength="32" /></el-form-item>
          <el-form-item label="能力说明">
            <el-input v-model="form.description" type="textarea" :rows="2" maxlength="1000" />
          </el-form-item>
          <el-form-item label="使用时机">
            <el-input v-model="form.whenToUse" type="textarea" :rows="2" maxlength="1000" />
          </el-form-item>
          <el-form-item label="风险等级">
            <el-select v-model="form.riskLevel">
              <el-option v-for="value in ['LOW', 'MEDIUM', 'HIGH']" :key="value" :value="value" :label="value" />
            </el-select>
          </el-form-item>
          <el-form-item label="可见范围">
            <el-select v-model="form.scopeType">
              <el-option v-for="item in scopeOptions" :key="item.value" :value="item.value" :label="item.label" />
            </el-select>
          </el-form-item>
          <el-form-item label="状态">
            <el-radio-group v-model="form.status">
              <el-radio value="0">正常</el-radio>
              <el-radio value="1">停用</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="备注"><el-input v-model="form.remark" maxlength="500" /></el-form-item>
        </el-form>
        <aside class="zip-preview">
          <div class="flex items-center gap-3 mb-3">
            <strong>包内文件</strong>
            <el-tag>{{ inspection.files.filter(item => !item.directory).length }} 文件</el-tag>
            <span>{{ formatFileSize(inspection.packageSize) }}</span>
          </div>
          <el-alert
            v-if="inspection.hasScripts"
            title="含可执行脚本，请审查文件并确认风险等级"
            type="warning"
            :closable="false"
            show-icon
            class="mb-3"
          />
          <el-tree :data="tree" node-key="path" :props="{ label: 'name' }" default-expand-all class="zip-file-tree" />
          <template v-if="inspection.requirements.length">
            <h4>检测到 requirements.txt</h4>
            <pre class="requirements-preview">{{ inspection.requirements.join('\n') }}</pre>
            <el-checkbox v-hasPermi="['multiAgent:skill:deps']" v-model="installAfterImport" :disabled="saving">
              导入后打开依赖安装
            </el-checkbox>
          </template>
          <p class="text-xs text-gray">部门 / 角色范围导入后，请在列表「授权」中选择对象。</p>
        </aside>
      </div>
    </template>
    <template #footer>
      <el-button :disabled="saving || inspecting" @click="visible = false">取消</el-button>
      <el-button
        v-hasPermi="['multiAgent:skill:add']"
        type="primary"
        :loading="saving"
        :disabled="!inspection || inspecting"
        @click="submit"
      >
        确认导入
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.skill-zip-dialog {
  max-width: calc(100vw - 32px);
}
.zip-upload :deep(.el-upload-dragger) {
  padding: 20px;
}
.zip-columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 24px;
  margin-top: 20px;
}
.zip-preview {
  min-width: 0;
  padding: 16px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
}
.zip-file-tree {
  max-height: 310px;
  overflow: auto;
  background: transparent;
}
.requirements-preview {
  max-height: 140px;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 12px;
}
@media (max-width: 720px) {
  .zip-columns {
    grid-template-columns: 1fr;
  }
}
</style>
