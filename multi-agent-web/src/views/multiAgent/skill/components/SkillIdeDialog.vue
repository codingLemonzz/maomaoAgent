<script setup lang="ts">
import { Document, Files, Folder, Lock, Monitor, Picture, Setting, Tickets } from '@element-plus/icons-vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Marked } from 'marked';
import { computed, ref } from 'vue';
import type { Skill, SkillFileContent, SkillFileTree } from '@/api/multiAgent/types';
import type { AxiosPromise } from '@/utils/api-types';
import * as api from '@/api/multiAgent/skill';
import { sanitizeHtml } from '@/utils/sanitize';
import { saveBlob } from '@/utils/save';
import {
  buildFileTree,
  detectLanguage,
  formatFileSize,
  isDirty,
  isProtectedSkillFile,
  isValidRelativePath,
  validateSkillZip,
  type SkillTreeNode
} from '../skillIdeHelpers';
import CodeMirrorEditor from './CodeMirrorEditor.vue';

interface EditorTab extends SkillFileContent {
  content: string;
  savedContent: string;
}
const emit = defineEmits<{ changed: []; installDeps: [requirements: string] }>();
const visible = ref(false);
const skill = ref<Skill>();
const tree = ref<SkillFileTree>();
const tabs = ref<EditorTab[]>([]);
const activePath = ref('');
const selectedDir = ref('');
const loading = ref(false);
const mutating = ref(false);
const savingAll = ref(false);
const exporting = ref(false);
const error = ref('');
const preview = ref(false);
const uploadInput = ref<HTMLInputElement>();
const replaceInput = ref<HTMLInputElement>();
const explorer = computed(() => buildFileTree(tree.value?.files || []));
const active = computed(() => tabs.value.find(tab => tab.path === activePath.value));
const dirtyTabs = computed(() => tabs.value.filter(isDirty));
const busy = computed(() => loading.value || mutating.value || savingAll.value);
const hasScripts = computed(() => tree.value?.hasScripts === '1' || tree.value?.files.some(file => file.script));
const markdown = new Marked({ gfm: true, breaks: true });
const markdownHtml = computed(() =>
  preview.value && active.value?.path === 'SKILL.md'
    ? sanitizeHtml(markdown.parse(active.value.content, { async: false }))
    : ''
);
const imagePreview = computed(() => {
  const tab = active.value;
  if (!tab?.base64Preview || !/^image\/(png|jpeg|gif|webp|bmp|avif)$/i.test(tab.mimeType || '')) return '';
  const prefix = `data:${tab.mimeType};base64,`;
  const source = tab.base64Preview.startsWith('data:') ? tab.base64Preview : prefix + tab.base64Preview;
  return /^data:image\/(png|jpeg|gif|webp|bmp|avif);base64,[A-Za-z0-9+/=\s]+$/i.test(source) ? source : '';
});

async function reload(force = false) {
  if (!skill.value || (!force && busy.value)) return;
  if (!force && dirtyTabs.value.length) {
    const confirmed = await ElMessageBox.confirm('刷新将丢弃所有未保存修改，是否继续？', '刷新技能包', {
      type: 'warning'
    })
      .then(() => true)
      .catch(() => false);
    if (!confirmed) return;
  }
  loading.value = true;
  error.value = '';
  try {
    const { data } = await api.listFiles(skill.value.id);
    if (!data) throw new Error('未收到文件列表');
    const root = await api.readFile(skill.value.id, 'SKILL.md');
    if (!root.data) throw new Error('未收到 SKILL.md 内容');
    if (data.packageSha256 && root.data.packageSha256 && data.packageSha256 !== root.data.packageSha256) {
      throw new Error('加载期间技能包已被其他人修改，请再次刷新');
    }
    tree.value = data;
    tabs.value = [{ ...root.data, content: root.data.content || '', savedContent: root.data.content || '' }];
    activePath.value = 'SKILL.md';
    selectedDir.value = '';
  } catch (e) {
    error.value = e instanceof Error ? e.message : '读取文件列表失败';
  } finally {
    loading.value = false;
  }
}
async function open(row: Skill) {
  if (busy.value) return;
  skill.value = { ...row };
  tree.value = undefined;
  tabs.value = [];
  activePath.value = '';
  preview.value = false;
  visible.value = true;
  await reload(true);
}
async function handleFileError(e: unknown) {
  const failure = e as { message?: string; code?: number; response?: { status?: number; data?: { code?: number } } };
  error.value = failure?.message || '文件操作失败';
  if (
    failure?.code === 409 ||
    failure?.response?.status === 409 ||
    failure?.response?.data?.code === 409 ||
    /已被其他人修改/.test(error.value)
  ) {
    const confirmed = await ElMessageBox.confirm(
      '技能包已被其他管理员修改。重新加载文件树和文件内容将丢弃本地未保存修改，是否重新加载？',
      '技能包版本冲突',
      { type: 'warning', confirmButtonText: '重新加载', cancelButtonText: '保留本地修改' }
    )
      .then(() => true)
      .catch(() => false);
    if (confirmed) await reload(true);
  }
}
async function openFile(node: { path: string; directory?: boolean }) {
  if (busy.value) return;
  if (node.directory) {
    selectedDir.value = node.path;
    return;
  }
  selectedDir.value = node.path.includes('/') ? node.path.slice(0, node.path.lastIndexOf('/')) : '';
  if (tabs.value.some(tab => tab.path === node.path)) {
    activePath.value = node.path;
    return;
  }
  loading.value = true;
  error.value = '';
  try {
    const { data } = await api.readFile(skill.value!.id, node.path);
    if (!data) throw new Error('未收到文件内容');
    if (tree.value?.packageSha256 && data.packageSha256 && tree.value.packageSha256 !== data.packageSha256) {
      throw new Error('技能包已被其他人修改，请重新加载');
    }
    tabs.value.push({ ...data, content: data.content || '', savedContent: data.content || '' });
    activePath.value = data.path;
  } catch (e) {
    await handleFileError(e);
  } finally {
    loading.value = false;
  }
}
// 所有文件变更串行提交，并只从成功响应更新包哈希，避免覆盖其他管理员的修改。
async function mutate(action: () => AxiosPromise<SkillFileTree>): Promise<boolean> {
  if (loading.value || mutating.value || !tree.value) return false;
  mutating.value = true;
  error.value = '';
  try {
    const { data } = await action();
    if (!data) throw new Error('未收到更新后的技能包');
    tree.value = data;
    emit('changed');
    return true;
  } catch (e) {
    await handleFileError(e);
    return false;
  } finally {
    mutating.value = false;
  }
}
async function saveTab(tab = active.value) {
  if (!tab?.text || !isDirty(tab)) return true;
  const content = tab.content;
  const saved = await mutate(() =>
    api.writeFile(skill.value!.id, { path: tab.path, content, expectedSha256: tree.value?.packageSha256 })
  );
  if (saved) {
    tab.savedContent = content;
    ElMessage.success(`${tab.path} 已保存`);
  }
  return saved;
}
async function saveAll() {
  if (busy.value) return;
  savingAll.value = true;
  try {
    for (const tab of dirtyTabs.value) if (!(await saveTab(tab))) break;
  } finally {
    savingAll.value = false;
  }
}
async function closeTab(tab: EditorTab) {
  if (busy.value) return;
  if (isDirty(tab)) {
    const confirmed = await ElMessageBox.confirm(`「${tab.path}」尚未保存，确认丢弃修改并关闭？`, '未保存的修改', {
      type: 'warning'
    })
      .then(() => true)
      .catch(() => false);
    if (!confirmed) return;
  }
  tabs.value = tabs.value.filter(item => item !== tab);
  if (activePath.value === tab.path) activePath.value = tabs.value.at(-1)?.path || '';
}
async function beforeClose(done: () => void) {
  if (busy.value || exporting.value) return;
  if (dirtyTabs.value.length) {
    const confirmed = await ElMessageBox.confirm(
      `还有 ${dirtyTabs.value.length} 个文件未保存，确认丢弃修改并关闭？`,
      '未保存的修改',
      { type: 'warning' }
    )
      .then(() => true)
      .catch(() => false);
    if (!confirmed) return;
  }
  done();
}
async function createEntry(directory: boolean, dir = selectedDir.value) {
  if (busy.value || !tree.value) return;
  const answer = await ElMessageBox.prompt('输入相对技能包根目录的路径', directory ? '新建文件夹' : '新建文件', {
    inputValue: dir ? `${dir}/` : '',
    inputValidator: value => {
      if (!isValidRelativePath(value || '')) return '请输入有效相对路径，不能包含空路径、.. 或反斜杠';
      if (tree.value?.files.some(file => file.path.replace(/\/$/, '') === value || file.path.startsWith(value + '/')))
        return '路径已存在';
      return true;
    }
  }).catch(() => undefined);
  if (!answer || busy.value) return;
  const path = answer.value;
  const saved = await mutate(() =>
    directory
      ? api.mkdir(skill.value!.id, { path, expectedSha256: tree.value?.packageSha256 })
      : api.writeFile(skill.value!.id, { path, content: '', expectedSha256: tree.value?.packageSha256 })
  );
  if (saved && !directory) await openFile({ path });
}
async function renameEntry(node: SkillTreeNode) {
  if (busy.value || isProtectedSkillFile(node.path)) return;
  const answer = await ElMessageBox.prompt('输入新路径（相对于技能包根目录）', '重命名 / 移动', {
    inputValue: node.path,
    inputValidator: value => {
      if (!isValidRelativePath(value || '') || value === node.path || value!.startsWith(node.path + '/'))
        return '请输入有效且不同的新路径';
      if (tree.value?.files.some(file => file.path.replace(/\/$/, '') === value || file.path.startsWith(value + '/')))
        return '目标路径已存在';
      return true;
    }
  }).catch(() => undefined);
  if (!answer || busy.value) return;
  const affected = tabs.value.filter(tab => tab.path === node.path || tab.path.startsWith(node.path + '/'));
  if (affected.some(isDirty)) {
    const confirmed = await ElMessageBox.confirm('重命名将丢弃此路径下未保存的修改，是否继续？', '未保存的修改', {
      type: 'warning'
    })
      .then(() => true)
      .catch(() => false);
    if (!confirmed) return;
  }
  if (
    await mutate(() =>
      api.renameFile(skill.value!.id, {
        fromPath: node.path,
        toPath: answer.value,
        expectedSha256: tree.value?.packageSha256
      })
    )
  ) {
    tabs.value = tabs.value.filter(tab => !affected.includes(tab));
    if (!tabs.value.some(tab => tab.path === activePath.value)) activePath.value = tabs.value.at(-1)?.path || '';
    selectedDir.value = '';
    if (!node.directory) await openFile({ path: answer.value });
  }
}
async function deleteEntry(node: SkillTreeNode) {
  if (busy.value || isProtectedSkillFile(node.path)) return;
  const confirmed = await ElMessageBox.confirm(
    `确认删除「${node.path}」${node.directory ? '及其全部文件' : ''}？此路径下未保存的修改将丢弃。`,
    '删除文件',
    { type: 'warning' }
  )
    .then(() => true)
    .catch(() => false);
  if (!confirmed || busy.value) return;
  if (await mutate(() => api.deleteFile(skill.value!.id, node.path, tree.value?.packageSha256))) {
    tabs.value = tabs.value.filter(tab => tab.path !== node.path && !tab.path.startsWith(node.path + '/'));
    if (!tabs.value.some(tab => tab.path === activePath.value)) activePath.value = tabs.value.at(-1)?.path || '';
    selectedDir.value = '';
  }
}
async function upload(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || busy.value || !tree.value) return;
  if (!isValidRelativePath(file.name)) {
    ElMessage.warning('文件名无效');
    return;
  }
  const path = selectedDir.value ? `${selectedDir.value}/${file.name}` : file.name;
  if (tree.value.files.some(item => item.path === path)) {
    const confirmed = await ElMessageBox.confirm(
      `「${path}」已存在，确认覆盖？该文件未保存的修改将丢弃。`,
      '上传文件',
      { type: 'warning' }
    )
      .then(() => true)
      .catch(() => false);
    if (!confirmed) return;
  }
  if (await mutate(() => api.uploadFile(skill.value!.id, file, selectedDir.value, tree.value?.packageSha256))) {
    tabs.value = tabs.value.filter(tab => tab.path !== path);
    await openFile({ path });
  }
}
async function replace(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || busy.value) return;
  const invalid = validateSkillZip(file);
  if (invalid) {
    ElMessage.warning(invalid);
    return;
  }
  const confirmed = await ElMessageBox.confirm(
    '替换整包会覆盖全部文件并丢弃未保存修改，技能身份和授权保留。确认继续？',
    '替换整包 ZIP',
    { type: 'warning' }
  )
    .then(() => true)
    .catch(() => false);
  if (!confirmed || busy.value) return;
  mutating.value = true;
  let replaced = false;
  try {
    const { data } = await api.replacePackage(skill.value!.id, file);
    if (data) skill.value = data;
    tabs.value = [];
    tree.value = undefined;
    activePath.value = '';
    replaced = true;
    emit('changed');
    ElMessage.success('技能包已替换');
  } catch (e) {
    await handleFileError(e);
  } finally {
    mutating.value = false;
  }
  if (replaced) await reload(true);
}
async function exportZip() {
  if (!skill.value || exporting.value) return;
  exporting.value = true;
  try {
    saveBlob(await api.exportPackage(skill.value.id), `${skill.value.skillKey}-${skill.value.version || '1.0.0'}.zip`);
  } catch (e) {
    error.value = e instanceof Error ? e.message : '导出失败';
  } finally {
    exporting.value = false;
  }
}
async function installSkillRequirements() {
  if (busy.value || !tree.value) return;
  loading.value = true;
  try {
    const contents: string[] = [];
    for (const file of tree.value.files.filter(
      file => !file.directory && /(^|\/)requirements\.txt$/i.test(file.path)
    )) {
      const tab = tabs.value.find(tab => tab.path === file.path);
      if (tab) contents.push(tab.content);
      else {
        const { data } = await api.readFile(skill.value!.id, file.path);
        if (!data?.text) throw new Error(`${file.path} 必须是文本文件`);
        if (tree.value.packageSha256 && data.packageSha256 && tree.value.packageSha256 !== data.packageSha256) {
          throw new Error('技能包已被其他人修改，请重新加载');
        }
        contents.push(data.content || '');
      }
    }
    emit('installDeps', contents.join('\n'));
  } catch (e) {
    await handleFileError(e);
  } finally {
    loading.value = false;
  }
}
defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="visible"
    width="92vw"
    top="3vh"
    append-to-body
    class="skill-ide-dialog"
    :before-close="beforeClose"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy && !exporting"
    destroy-on-close
  >
    <template #header>
      <div class="ide-title">
        <strong>{{ skill?.skillName }}</strong>
        <code>{{ skill?.skillKey }}</code>
        <el-tag size="small">{{ skill?.version || '1.0.0' }}</el-tag>
        <el-tag v-if="hasScripts" size="small" type="warning">含脚本</el-tag>
      </div>
    </template>
    <div class="ide-body">
      <div class="ide-toolbar">
        <el-button type="primary" :disabled="busy || !active?.text || !active || !isDirty(active)" @click="saveTab()">
          保存当前文件 (⌘/Ctrl+S)
        </el-button>
        <el-button :disabled="busy || !dirtyTabs.length" @click="saveAll">保存全部</el-button>
        <el-button :disabled="busy" @click="replaceInput?.click()">替换整包 ZIP</el-button>
        <el-button v-hasPermi="['multiAgent:skill:query']" :loading="exporting" :disabled="busy" @click="exportZip">
          导出 ZIP
        </el-button>
        <el-button v-hasPermi="['multiAgent:skill:deps']" :disabled="busy" @click="emit('installDeps', '')">
          Python 依赖
        </el-button>
        <el-button
          v-if="tree?.files.some(file => !file.directory && /(^|\/)requirements\.txt$/i.test(file.path))"
          v-hasPermi="['multiAgent:skill:deps']"
          type="success"
          plain
          :disabled="busy"
          @click="installSkillRequirements"
        >
          一键安装本技能依赖
        </el-button>
        <input ref="replaceInput" type="file" accept=".zip" hidden aria-label="替换技能 ZIP" @change="replace" />
        <input ref="uploadInput" type="file" hidden aria-label="上传技能文件" @change="upload" />
      </div>
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <div v-loading="loading" class="ide-workspace">
        <aside class="ide-explorer">
          <div class="explorer-heading">
            <strong>文件资源管理器</strong>
            <span class="text-xs text-gray">{{ tree?.files.filter(item => !item.directory).length || 0 }} 文件</span>
          </div>
          <div class="explorer-tools">
            <el-button size="small" :disabled="busy || !tree" @click="createEntry(false)">新建文件</el-button>
            <el-button size="small" :disabled="busy || !tree" @click="createEntry(true)">新建文件夹</el-button>
            <el-button size="small" :disabled="busy || !tree" @click="uploadInput?.click()">上传文件</el-button>
            <el-button size="small" :disabled="busy" @click="reload()">刷新</el-button>
          </div>
          <div
            class="explorer-location"
            @click="selectedDir = ''"
            role="button"
            tabindex="0"
            @keydown.enter="selectedDir = ''"
          >
            上传 / 新建位置：{{ selectedDir || '根目录' }}
            <span v-if="selectedDir">（点击回根目录）</span>
          </div>
          <el-tree
            :data="explorer"
            node-key="path"
            :props="{ label: 'name' }"
            default-expand-all
            highlight-current
            :current-node-key="activePath"
            :expand-on-click-node="false"
            class="ide-tree"
            @node-click="openFile"
          >
            <template #default="{ data }">
              <span class="file-node" :title="data.path">
                <el-icon :class="`file-icon-${detectLanguage(data.path)}`">
                  <component
                    :is="
                      data.directory
                        ? Folder
                        : /\.(png|jpe?g|gif|webp|bmp|avif)$/i.test(data.path)
                          ? Picture
                          : /\.sh$/i.test(data.path)
                            ? Monitor
                            : detectLanguage(data.path) === 'python'
                              ? Tickets
                              : ['json', 'yaml'].includes(detectLanguage(data.path))
                                ? Setting
                                : data.text
                                  ? Document
                                  : Files
                    "
                  />
                </el-icon>
                <span class="file-name">{{ data.name }}</span>
                <el-tooltip v-if="isProtectedSkillFile(data.path)" content="根目录 SKILL.md 不可重命名或删除">
                  <el-icon><Lock /></el-icon>
                </el-tooltip>
                <el-dropdown v-else trigger="click" :disabled="busy" @click.stop>
                  <button class="node-actions" aria-label="文件操作" :disabled="busy" @click.stop>⋯</button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item v-if="data.directory" @click="createEntry(false, data.path)">
                        在此新建文件
                      </el-dropdown-item>
                      <el-dropdown-item
                        v-if="data.directory"
                        @click="
                          selectedDir = data.path;
                          uploadInput?.click();
                        "
                      >
                        在此上传文件
                      </el-dropdown-item>
                      <el-dropdown-item @click="renameEntry(data)">重命名</el-dropdown-item>
                      <el-dropdown-item @click="deleteEntry(data)">删除</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </span>
            </template>
          </el-tree>
        </aside>
        <main class="ide-main">
          <div class="editor-tabs" role="tablist" aria-label="打开的文件">
            <div v-for="tab in tabs" :key="tab.path" class="editor-tab" :class="{ active: activePath === tab.path }">
              <button
                role="tab"
                :aria-selected="activePath === tab.path"
                :disabled="busy"
                @click="activePath = tab.path"
              >
                {{ isDirty(tab) ? '● ' : '' }}{{ tab.path }}
              </button>
              <button class="tab-close" :aria-label="`关闭 ${tab.path}`" :disabled="busy" @click="closeTab(tab)">
                ×
              </button>
            </div>
          </div>
          <div v-if="active?.path === 'SKILL.md'" class="editor-info">
            <span>技能指令 · Markdown</span>
            <el-switch v-model="preview" active-text="分屏 Markdown 预览" />
          </div>
          <div v-if="active && /(^|\/)requirements\.txt$/i.test(active.path)" class="editor-info requirements-info">
            <span>requirements.txt · 使用当前编辑内容安装</span>
            <el-button
              v-hasPermi="['multiAgent:skill:deps']"
              size="small"
              type="success"
              :disabled="busy"
              @click="emit('installDeps', active.content)"
            >
              一键安装这些依赖到沙箱
            </el-button>
          </div>
          <div v-show="active?.text" class="editor-panes" :class="{ split: preview && active?.path === 'SKILL.md' }">
            <div class="editor-source">
              <CodeMirrorEditor
                v-for="tab in tabs.filter(item => item.text)"
                v-show="tab.path === activePath"
                :key="tab.path"
                v-model="tab.content"
                :path="tab.path"
                :disabled="busy"
                @save="!busy && saveTab(tab)"
              />
            </div>
            <article
              v-if="preview && active?.path === 'SKILL.md'"
              class="markdown-preview"
              aria-label="Markdown 预览"
              v-html="markdownHtml"
            />
          </div>
          <div v-if="active && !active.text" class="binary-preview">
            <template v-if="imagePreview">
              <img :src="imagePreview" :alt="active.path" />
              <p>{{ active.path }}</p>
            </template>
            <template v-else>
              <el-icon size="48"><Files /></el-icon>
              <h3>此文件为只读二进制文件</h3>
              <p>可使用上传文件替换，或导出 ZIP 后查看。</p>
            </template>
            <p>{{ formatFileSize(active.size) }} · {{ active.mimeType || 'application/octet-stream' }}</p>
          </div>
          <el-empty v-if="!active" description="从左侧选择文件开始编辑" />
          <div class="editor-status">
            <span>{{ active?.path || '未选择文件' }}</span>
            <span>{{ active ? formatFileSize(active.size) : '' }} · {{ dirtyTabs.length }} 个未保存文件</span>
          </div>
        </main>
      </div>
    </div>
  </el-dialog>
</template>

<style scoped>
.skill-ide-dialog {
  max-width: calc(100vw - 24px);
}
.ide-title,
.ide-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.ide-title {
  padding-right: 40px;
  color: #0f172a;
}
.ide-title code {
  color: #64748b;
  font-size: 13px;
}
.ide-body {
  height: 80vh;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ide-toolbar {
  padding-bottom: 12px;
  border-bottom: 1px solid #e2e8f0;
}
.ide-toolbar :deep(.el-button + .el-button),
.explorer-tools :deep(.el-button + .el-button) {
  margin-left: 0;
}
.ide-workspace {
  display: flex;
  flex: 1;
  min-height: 0;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  overflow: hidden;
}
.ide-explorer {
  width: 260px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background: #f8fafc;
  border-right: 1px solid #e2e8f0;
}
.explorer-heading {
  display: flex;
  justify-content: space-between;
  padding: 14px 12px;
}
.explorer-tools {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 0 12px 12px;
}
.explorer-location {
  padding: 0 12px 10px;
  color: #64748b;
  font-size: 11px;
  overflow-wrap: anywhere;
  cursor: pointer;
}
.ide-tree {
  flex: 1;
  overflow: auto;
  background: transparent;
  font-size: 12px;
}
.ide-tree :deep(.el-tree-node__content) {
  height: 32px;
}
.file-node {
  display: flex;
  gap: 6px;
  align-items: center;
  width: 100%;
  min-width: 0;
  padding-right: 8px;
}
.file-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.file-icon-python {
  color: #3776ab;
}
.file-icon-markdown {
  color: #6366f1;
}
.node-actions {
  opacity: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  color: #64748b;
  padding: 0 4px;
  font-weight: bold;
}
.file-node:hover .node-actions,
.node-actions:focus {
  opacity: 1;
}
.ide-main {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  background: white;
}
.editor-tabs {
  display: flex;
  flex-shrink: 0;
  min-height: 38px;
  overflow-x: auto;
  background: #f1f5f9;
  border-bottom: 1px solid #e2e8f0;
}
.editor-tab {
  display: flex;
  align-items: center;
  white-space: nowrap;
  border-right: 1px solid #e2e8f0;
}
.editor-tab button {
  border: 0;
  background: none;
  color: #64748b;
  padding: 10px;
  cursor: pointer;
  font-size: 12px;
}
.editor-tab.active {
  background: white;
  box-shadow: inset 0 2px #3b82f6;
}
.editor-tab.active button {
  color: #2563eb;
}
.editor-tab .tab-close {
  padding-left: 0;
}
.editor-info {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 14px;
  gap: 12px;
  border-bottom: 1px solid #e2e8f0;
  color: #64748b;
  font-size: 12px;
  flex-wrap: wrap;
}
.requirements-info {
  background: #f0fdf4;
}
.editor-panes {
  flex: 1;
  display: flex;
  min-height: 0;
  overflow: hidden;
}
.editor-source {
  flex: 1;
  min-width: 0;
  overflow: hidden;
}
.split .editor-source,
.split .markdown-preview {
  width: 50%;
  flex: none;
}
.markdown-preview {
  padding: 20px;
  overflow: auto;
  box-sizing: border-box;
  border-left: 1px solid #e2e8f0;
  overflow-wrap: anywhere;
  line-height: 1.75;
}
.markdown-preview :deep(pre) {
  padding: 12px;
  background: #f8fafc;
  overflow: auto;
}
.markdown-preview :deep(img) {
  max-width: 100%;
}
.markdown-preview :deep(table) {
  border-collapse: collapse;
}
.markdown-preview :deep(td),
.markdown-preview :deep(th) {
  border: 1px solid #e2e8f0;
  padding: 6px;
}
.binary-preview {
  flex: 1;
  overflow: auto;
  padding: 40px;
  text-align: center;
  color: #64748b;
}
.binary-preview img {
  max-width: 100%;
  max-height: 55vh;
  object-fit: contain;
}
.editor-status {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 12px;
  border-top: 1px solid #e2e8f0;
  color: #64748b;
  font-size: 11px;
}
@media (max-width: 760px) {
  .ide-explorer {
    width: 205px;
  }
  .ide-toolbar :deep(.el-button) {
    padding: 6px;
    font-size: 11px;
  }
  .split .editor-source,
  .split .markdown-preview {
    width: 100%;
  }
  .editor-panes.split {
    flex-direction: column;
    overflow: auto;
  }
  .split .editor-source {
    min-height: 260px;
  }
  .split .markdown-preview {
    min-height: 200px;
  }
}
</style>
