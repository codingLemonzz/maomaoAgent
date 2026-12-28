<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus';
import { computed, ref } from 'vue';
import type { Id } from '@/api/multiAgent/types';
import {
  listResourceVersions,
  rollbackResourceVersion,
  type ResourceVersionRecord,
  type VersionResourceType
} from '@/api/multiAgent/version';

const emit = defineEmits<{ rolledBack: [] }>();

const visible = ref(false);
const loading = ref(false);
const rollingBack = ref(false);
const resourceType = ref<VersionResourceType>('AGENT');
const resourceId = ref<Id>('');
const resourceName = ref('');
const versions = ref<ResourceVersionRecord[]>([]);
const selectedId = ref('');
const compareTargetId = ref('');
const viewMode = ref<'diff' | 'raw'>('diff');

const AGENT_FIELD_LABELS: Record<string, string> = {
  agentName: 'Agent 名称',
  agentRole: '角色类型',
  agentType: 'Agent 形态',
  protocol: '通信协议',
  modelProvider: '模型提供方',
  modelName: '默认模型',
  description: '能力说明',
  endpointUrl: '外部服务地址',
  scopeType: '可见范围',
  status: '状态',
  remark: '备注'
};

const SKILL_FIELD_LABELS: Record<string, string> = {
  skillName: '技能名称',
  version: '版本号',
  description: '路由描述',
  whenToUse: '触发时机',
  riskLevel: '风险等级',
  allowWebFetch: '允许联网抓取',
  scopeType: '可见范围',
  status: '状态',
  remark: '备注'
};

const primaryTextKey = computed(() => (resourceType.value === 'AGENT' ? 'systemPrompt' : 'skillMdContent'));
const primaryTextLabel = computed(() => (resourceType.value === 'AGENT' ? '系统提示词 (systemPrompt)' : 'SKILL.md 正文'));

const latestVersion = computed(() => versions.value[0]);
const selectedVersion = computed(
  () => versions.value.find(item => item.id === selectedId.value) || versions.value[0]
);
const compareVersion = computed(() => {
  if (compareTargetId.value) {
    return versions.value.find(item => item.id === compareTargetId.value);
  }
  const idx = versions.value.findIndex(item => item.id === selectedVersion.value?.id);
  return idx >= 0 && idx + 1 < versions.value.length ? versions.value[idx + 1] : latestVersion.value;
});

interface DiffLine {
  type: 'same' | 'add' | 'del';
  leftNo?: number;
  rightNo?: number;
  text: string;
}

/** 轻量 LCS 逐行 Diff（从 base -> target），超长文本自动降级分段对比保证流畅。 */
function computeLineDiff(baseText: string, targetText: string): DiffLine[] {
  const a = baseText ? baseText.replace(/\r\n/g, '\n').split('\n') : [];
  const b = targetText ? targetText.replace(/\r\n/g, '\n').split('\n') : [];
  if (a.length * b.length > 400_000) {
    const out: DiffLine[] = [];
    const maxLen = Math.max(a.length, b.length);
    for (let i = 0; i < maxLen; i++) {
      if (a[i] === b[i]) {
        out.push({ type: 'same', leftNo: i + 1, rightNo: i + 1, text: b[i] ?? '' });
      } else {
        if (i < a.length) out.push({ type: 'del', leftNo: i + 1, text: a[i] });
        if (i < b.length) out.push({ type: 'add', rightNo: i + 1, text: b[i] });
      }
    }
    return out;
  }
  const m = a.length;
  const n = b.length;
  const dp: Uint32Array[] = Array.from({ length: m + 1 }, () => new Uint32Array(n + 1));
  for (let i = m - 1; i >= 0; i--) {
    for (let j = n - 1; j >= 0; j--) {
      dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
    }
  }
  const lines: DiffLine[] = [];
  let i = 0;
  let j = 0;
  while (i < m && j < n) {
    if (a[i] === b[j]) {
      lines.push({ type: 'same', leftNo: i + 1, rightNo: j + 1, text: a[i] });
      i++;
      j++;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      lines.push({ type: 'del', leftNo: i + 1, text: a[i] });
      i++;
    } else {
      lines.push({ type: 'add', rightNo: j + 1, text: b[j] });
      j++;
    }
  }
  while (i < m) {
    lines.push({ type: 'del', leftNo: i + 1, text: a[i] });
    i++;
  }
  while (j < n) {
    lines.push({ type: 'add', rightNo: j + 1, text: b[j] });
    j++;
  }
  return lines;
}

const fieldDiffs = computed(() => {
  const sel = selectedVersion.value?.snapshot || {};
  const cmp = compareVersion.value?.snapshot || {};
  const labels = resourceType.value === 'AGENT' ? AGENT_FIELD_LABELS : SKILL_FIELD_LABELS;
  return Object.entries(labels)
    .map(([key, label]) => ({
      key,
      label,
      baseVal: cmp[key] ?? '',
      selectedVal: sel[key] ?? ''
    }))
    .filter(item => item.baseVal !== item.selectedVal);
});

const textDiffLines = computed(() => {
  const baseText = compareVersion.value?.snapshot?.[primaryTextKey.value] ?? '';
  const targetText = selectedVersion.value?.snapshot?.[primaryTextKey.value] ?? '';
  return computeLineDiff(baseText, targetText);
});

const diffStats = computed(() => {
  let added = 0;
  let removed = 0;
  for (const line of textDiffLines.value) {
    if (line.type === 'add') added++;
    else if (line.type === 'del') removed++;
  }
  return { added, removed };
});

async function open(type: VersionResourceType, id: Id, name: string) {
  resourceType.value = type;
  resourceId.value = id;
  resourceName.value = name;
  visible.value = true;
  viewMode.value = 'diff';
  await loadVersions();
}

async function loadVersions() {
  loading.value = true;
  try {
    const { data } = await listResourceVersions(resourceType.value, resourceId.value);
    versions.value = data || [];
    selectedId.value = versions.value[0]?.id || '';
    compareTargetId.value = versions.value[1]?.id || versions.value[0]?.id || '';
  } catch (err) {
    versions.value = [];
    ElMessage.error(err instanceof Error ? err.message : '加载版本历史失败');
  } finally {
    loading.value = false;
  }
}

function selectVersion(ver: ResourceVersionRecord) {
  selectedId.value = ver.id;
  // 默认与最新线上版本对比（如果选中的就是最新版，则与上一版对比）
  if (ver.id === latestVersion.value?.id) {
    compareTargetId.value = versions.value[1]?.id || ver.id;
  } else {
    compareTargetId.value = latestVersion.value?.id || ver.id;
  }
}

async function handleRollback() {
  const target = selectedVersion.value;
  if (!target || target.id === latestVersion.value?.id) return;
  try {
    await ElMessageBox.confirm(
      `确认将「${resourceName.value}」一键回滚至 v${target.versionNo}（${target.createTime}）？回滚后将自动生成新的版本记录，历史配置不会丢失。`,
      '确认版本回滚',
      { type: 'warning', confirmButtonText: '确认回滚', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  rollingBack.value = true;
  try {
    await rollbackResourceVersion(resourceType.value, resourceId.value, target.id);
    ElMessage.success(`已成功回滚至 v${target.versionNo}`);
    await loadVersions();
    emit('rolledBack');
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '回滚失败');
  } finally {
    rollingBack.value = false;
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="`版本快照与回滚 · ${resourceName}`"
    width="1060px"
    top="5vh"
    append-to-body
    destroy-on-close
    class="version-dialog"
  >
    <div v-loading="loading" class="version-layout">
      <!-- 左侧版本时间线 -->
      <aside class="version-sidebar">
        <div class="version-sidebar-head">历史快照（{{ versions.length }}）</div>
        <div v-if="!versions.length" class="version-empty">暂无历史快照</div>
        <ul v-else class="version-list">
          <li
            v-for="(ver, idx) in versions"
            :key="ver.id"
            :class="{ active: ver.id === selectedVersion?.id }"
            @click="selectVersion(ver)"
          >
            <div class="ver-row-top">
              <span class="ver-no">v{{ ver.versionNo }}</span>
              <span v-if="idx === 0" class="ver-live-badge">当前线上</span>
              <span v-else-if="ver.versionLabel && ver.versionLabel !== `v${ver.versionNo}`" class="ver-sub-badge">
                {{ ver.versionLabel }}
              </span>
            </div>
            <div class="ver-summary">{{ ver.changeSummary || '配置更新' }}</div>
            <div class="ver-meta">
              <span>{{ ver.operatorName || '系统' }}</span>
              <span>·</span>
              <span>{{ ver.createTime }}</span>
            </div>
          </li>
        </ul>
      </aside>

      <!-- 右侧对比与回滚操作区 -->
      <section v-if="selectedVersion" class="version-detail">
        <header class="detail-toolbar">
          <div class="detail-toolbar-left">
            <span class="detail-ver-title">v{{ selectedVersion.versionNo }}</span>
            <el-radio-group v-model="viewMode" size="small">
              <el-radio-button value="diff">差异对比</el-radio-button>
              <el-radio-button value="raw">快照原文</el-radio-button>
            </el-radio-group>
            <div v-if="viewMode === 'diff' && versions.length > 1" class="compare-picker">
              <span>基准版本：</span>
              <el-select v-model="compareTargetId" size="small" style="width: 175px">
                <el-option
                  v-for="(ver, idx) in versions"
                  :key="ver.id"
                  :label="`v${ver.versionNo}${idx === 0 ? ' (当前线上)' : ''} · ${ver.changeSummary || ''}`"
                  :value="ver.id"
                />
              </el-select>
            </div>
          </div>
          <el-button
            type="warning"
            size="small"
            :loading="rollingBack"
            :disabled="selectedVersion.id === latestVersion?.id"
            @click="handleRollback"
          >
            {{ selectedVersion.id === latestVersion?.id ? '已是当前版本' : `回滚至 v${selectedVersion.versionNo}` }}
          </el-button>
        </header>

        <div class="detail-scroll">
          <!-- 元数据字段差异 -->
          <div v-if="viewMode === 'diff'" class="diff-section">
            <div class="section-head">
              <strong>配置字段差异</strong>
              <span class="section-sub">
                从 v{{ compareVersion?.versionNo ?? '-' }} 到 v{{ selectedVersion.versionNo }}
              </span>
            </div>
            <div v-if="!fieldDiffs.length" class="diff-no-change">元数据字段无变更</div>
            <div v-else class="field-diff-table">
              <div v-for="item in fieldDiffs" :key="item.key" class="field-diff-row">
                <span class="field-name">{{ item.label }}</span>
                <span class="field-old">{{ item.baseVal || '（空）' }}</span>
                <span class="field-arrow">→</span>
                <span class="field-new">{{ item.selectedVal || '（空）' }}</span>
              </div>
            </div>
          </div>

          <!-- 提示词 / SKILL.md 正文逐行 Diff 或原文 -->
          <div class="diff-section">
            <div class="section-head">
              <strong>{{ primaryTextLabel }}</strong>
              <span v-if="viewMode === 'diff'" class="diff-counters">
                <span class="cnt-add">+{{ diffStats.added }} 行</span>
                <span class="cnt-del">-{{ diffStats.removed }} 行</span>
              </span>
            </div>
            <div v-if="viewMode === 'diff'" class="code-diff-box">
              <div v-if="!textDiffLines.length" class="diff-no-change">正文为空</div>
              <div
                v-for="(line, idx) in textDiffLines"
                :key="idx"
                class="diff-line"
                :class="`is-${line.type}`"
              >
                <span class="ln">{{ line.leftNo ?? '' }}</span>
                <span class="ln">{{ line.rightNo ?? '' }}</span>
                <span class="sig">{{ line.type === 'add' ? '+' : line.type === 'del' ? '-' : ' ' }}</span>
                <span class="txt">{{ line.text }}</span>
              </div>
            </div>
            <pre v-else class="raw-code-box">{{ selectedVersion.snapshot?.[primaryTextKey] || '（空）' }}</pre>
          </div>
        </div>
      </section>
    </div>
  </el-dialog>
</template>

<style scoped>
.version-layout {
  display: grid;
  grid-template-columns: 268px minmax(0, 1fr);
  gap: 16px;
  height: 68vh;
  min-height: 460px;
}
.version-sidebar {
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #f8fafc;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.version-sidebar-head {
  padding: 12px 14px;
  font-size: 13px;
  font-weight: 600;
  color: #1e293b;
  border-bottom: 1px solid #e5e7eb;
  background: #ffffff;
}
.version-empty {
  padding: 28px 14px;
  text-align: center;
  font-size: 12.5px;
  color: #94a3b8;
}
.version-list {
  list-style: none;
  margin: 0;
  padding: 8px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.version-list li {
  padding: 10px 12px;
  border-radius: 9px;
  border: 1px solid transparent;
  background: #ffffff;
  cursor: pointer;
  transition: all 0.15s ease;
}
.version-list li:hover {
  border-color: #cbd5e1;
}
.version-list li.active {
  border-color: #3b82f6;
  background: #eff6ff;
}
.ver-row-top {
  display: flex;
  align-items: center;
  gap: 6px;
}
.ver-no {
  font-size: 13.5px;
  font-weight: 700;
  color: #0f172a;
}
.ver-live-badge {
  padding: 1px 6px;
  border-radius: 999px;
  background: #dcfce7;
  color: #15803d;
  font-size: 10.5px;
  font-weight: 600;
}
.ver-sub-badge {
  padding: 1px 6px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 10.5px;
}
.ver-summary {
  margin-top: 4px;
  font-size: 12.5px;
  color: #334155;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ver-meta {
  margin-top: 4px;
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 11px;
  color: #94a3b8;
}
.version-detail {
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #ffffff;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  min-width: 0;
}
.detail-toolbar {
  padding: 10px 14px;
  border-bottom: 1px solid #e5e7eb;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  background: #fbfcfd;
}
.detail-toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.detail-ver-title {
  font-size: 15px;
  font-weight: 700;
  color: #0f172a;
}
.compare-picker {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #64748b;
}
.detail-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.diff-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  color: #1e293b;
}
.section-sub {
  font-size: 12px;
  color: #64748b;
}
.diff-counters {
  display: inline-flex;
  gap: 10px;
  font-size: 12px;
  font-weight: 600;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.cnt-add {
  color: #16a34a;
}
.cnt-del {
  color: #dc2626;
}
.diff-no-change {
  padding: 10px 12px;
  border-radius: 8px;
  background: #f8fafc;
  color: #94a3b8;
  font-size: 12.5px;
}
.field-diff-table {
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  overflow: hidden;
}
.field-diff-row {
  display: grid;
  grid-template-columns: 112px minmax(0, 1fr) 20px minmax(0, 1fr);
  align-items: start;
  gap: 8px;
  padding: 8px 12px;
  font-size: 12.5px;
  border-bottom: 1px solid #f1f5f9;
}
.field-diff-row:last-child {
  border-bottom: 0;
}
.field-name {
  font-weight: 600;
  color: #475569;
}
.field-old {
  padding: 2px 6px;
  border-radius: 5px;
  background: #fef2f2;
  color: #991b1b;
  word-break: break-word;
}
.field-arrow {
  color: #94a3b8;
  text-align: center;
}
.field-new {
  padding: 2px 6px;
  border-radius: 5px;
  background: #f0fdf4;
  color: #166534;
  word-break: break-word;
}
.code-diff-box {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  overflow-x: auto;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  line-height: 1.65;
  background: #ffffff;
}
.diff-line {
  display: grid;
  grid-template-columns: 38px 38px 18px minmax(0, 1fr);
  padding: 0 10px;
  white-space: pre-wrap;
  word-break: break-word;
}
.diff-line .ln {
  color: #94a3b8;
  text-align: right;
  padding-right: 8px;
  user-select: none;
}
.diff-line .sig {
  font-weight: 700;
  user-select: none;
}
.diff-line.is-add {
  background: #ecfdf5;
  color: #14532d;
}
.diff-line.is-add .sig {
  color: #16a34a;
}
.diff-line.is-del {
  background: #fef2f2;
  color: #7f1d1d;
}
.diff-line.is-del .sig {
  color: #dc2626;
}
.raw-code-box {
  margin: 0;
  padding: 14px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-word;
  color: #0f172a;
}
</style>
