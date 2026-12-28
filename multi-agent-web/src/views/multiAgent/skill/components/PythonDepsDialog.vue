<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus';
import { computed, ref } from 'vue';
import type { PythonEnvInfo, PythonExecResult, PythonPackage } from '@/api/multiAgent/types';
import * as api from '@/api/multiAgent/skill';
import { isProtectedPythonPackage, parseRequirements } from '../skillIdeHelpers';

const visible = ref(false);
const loading = ref(false);
const operating = ref(false);
const environment = ref<PythonEnvInfo>();
const requirements = ref('');
const filter = ref('');
const result = ref<PythonExecResult>();
const error = ref('');
const parsed = computed(() => parseRequirements(requirements.value));
const filteredPackages = computed(() =>
  (environment.value?.packages || []).filter(item =>
    item.name.toLowerCase().includes(filter.value.trim().toLowerCase())
  )
);
const busy = computed(() => loading.value || operating.value);
async function refresh() {
  loading.value = true;
  error.value = '';
  try {
    const { data } = await api.listPythonPackages();
    environment.value = data;
  } catch (e) {
    error.value = e instanceof Error ? e.message : '读取 Python 环境失败';
  } finally {
    loading.value = false;
  }
}
async function open(initialRequirementsText = '') {
  if (busy.value) return;
  requirements.value = initialRequirementsText;
  result.value = undefined;
  environment.value = undefined;
  filter.value = '';
  visible.value = true;
  await refresh();
}
async function install() {
  if (
    busy.value ||
    !environment.value?.ready ||
    !parsed.value.specs.length ||
    parsed.value.specs.length > 50 ||
    parsed.value.invalidLines.length
  )
    return;
  operating.value = true;
  error.value = '';
  result.value = undefined;
  try {
    const { data } = await api.installPythonPackages({ specs: parsed.value.specs });
    result.value = data;
    if (data?.ok) ElMessage.success('依赖安装完成');
    await refresh();
  } catch (e) {
    error.value = e instanceof Error ? e.message : '安装请求失败';
  } finally {
    operating.value = false;
  }
}
async function uninstall(pkg: PythonPackage) {
  if (busy.value || isProtectedPythonPackage(pkg.name)) return;
  const confirmed = await ElMessageBox.confirm(`确认从沙箱卸载「${pkg.name}」？`, '卸载 Python 包', { type: 'warning' })
    .then(() => true)
    .catch(() => false);
  if (!confirmed || busy.value) return;
  operating.value = true;
  error.value = '';
  result.value = undefined;
  try {
    const { data } = await api.uninstallPythonPackages([pkg.name]);
    result.value = data;
    if (data?.ok) ElMessage.success('卸载完成');
    await refresh();
  } catch (e) {
    error.value = e instanceof Error ? e.message : '卸载请求失败';
  } finally {
    operating.value = false;
  }
}
defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="visible"
    title="沙箱 Python 依赖管理"
    width="860px"
    append-to-body
    class="python-deps-dialog"
    :close-on-click-modal="false"
    :show-close="!busy"
    :close-on-press-escape="!busy"
  >
    <div v-loading="loading" class="environment-bar">
      <div>
        <el-tag :type="environment?.ready ? 'success' : 'warning'">
          {{ environment?.ready ? '环境就绪' : '环境未就绪' }}
        </el-tag>
        <strong class="ml-3">
          {{
            /^python/i.test(environment?.pythonVersion || '')
              ? environment?.pythonVersion
              : `Python ${environment?.pythonVersion || '—'}`
          }}
        </strong>
      </div>
      <el-button :disabled="busy" icon="Refresh" @click="refresh">刷新</el-button>
      <div class="environment-path">环境：{{ environment?.venvPath || '—' }}</div>
      <div class="environment-path">PyPI：{{ environment?.indexUrl || '默认官方 PyPI' }}</div>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="mb-3" />
    <h4>安装依赖</h4>
    <el-input
      v-model="requirements"
      type="textarea"
      :rows="5"
      :disabled="busy"
      aria-label="Python 依赖列表"
      placeholder="requests>=2.31.0&#10;beautifulsoup4&#10;pandas"
    />
    <div class="install-controls">
      <span class="text-sm text-gray">
        {{ parsed.specs.length }} 条有效依赖；忽略 {{ parsed.ignoredLines }} 行空白或注释（每次最多 50 条）
      </span>
      <el-button
        v-hasPermi="['multiAgent:skill:deps']"
        type="primary"
        :loading="operating"
        :disabled="
          busy ||
          !environment?.ready ||
          !parsed.specs.length ||
          parsed.specs.length > 50 ||
          !!parsed.invalidLines.length
        "
        @click="install"
      >
        开始安装 (pip install)
      </el-button>
    </div>
    <el-alert
      v-if="parsed.invalidLines.length"
      type="warning"
      :closable="false"
      show-icon
      :title="`第 ${parsed.invalidLines.join('、')} 行格式无效，请使用包名和版本约束；不支持 URL、路径或 pip 选项`"
    />
    <el-collapse v-if="result" :model-value="['output']" class="my-3">
      <el-collapse-item name="output">
        <template #title>
          安装输出日志 / 卸载输出
          <el-tag class="ml-3" :type="result.ok ? 'success' : 'danger'">退出码 {{ result.exitCode }}</el-tag>
        </template>
        <pre class="pip-output" aria-label="pip 输出"
          >{{ result.stdout || '(无 stdout)' }}{{ '\n' }}{{ result.stderr || '' }}</pre>
      </el-collapse-item>
    </el-collapse>
    <div class="package-header">
      <h4>已安装包（{{ environment?.packages.length || 0 }}）</h4>
      <el-input v-model="filter" placeholder="筛选已安装包" clearable class="package-filter" />
    </div>
    <el-table :data="filteredPackages" max-height="300" empty-text="暂无已安装包">
      <el-table-column label="包名" prop="name" min-width="200" />
      <el-table-column label="版本" prop="version" min-width="130" />
      <el-table-column label="操作" width="110">
        <template #default="{ row }">
          <el-tooltip :disabled="!isProtectedPythonPackage(row.name)" content="核心基础包不可卸载">
            <span>
              <el-button
                v-hasPermi="['multiAgent:skill:deps']"
                link
                type="danger"
                :disabled="busy || !environment?.ready || isProtectedPythonPackage(row.name)"
                @click="uninstall(row as PythonPackage)"
              >
                卸载
              </el-button>
            </span>
          </el-tooltip>
        </template>
      </el-table-column>
    </el-table>
    <template #footer><el-button :disabled="busy" @click="visible = false">关闭</el-button></template>
  </el-dialog>
</template>

<style scoped>
.python-deps-dialog {
  max-width: calc(100vw - 32px);
}
.environment-bar {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 8px;
  padding: 16px;
  border-radius: 8px;
  background: #f8fafc;
}
.environment-path {
  grid-column: 1 / -1;
  color: #64748b;
  overflow-wrap: anywhere;
  font-size: 12px;
}
.install-controls,
.package-header {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: center;
  margin: 12px 0;
  flex-wrap: wrap;
}
.package-filter {
  width: 240px;
  max-width: 100%;
}
.pip-output {
  max-height: 240px;
  overflow: auto;
  padding: 16px;
  margin: 0;
  background: #172033;
  color: #dce6f5;
  border-radius: 6px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font:
    12px/1.6 ui-monospace,
    monospace;
}
</style>
