<script setup lang="ts">
import { ElMessageBox } from 'element-plus';
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { UserMemory, UserMemoryAudit, UserMemoryForm, UserMemorySetting } from '@/api/multiAgent/memory';
import type { Id } from '@/api/multiAgent/types';
import * as api from '@/api/multiAgent/memory';
import DshSelect from './DshSelect.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = defineProps<{ revision?: number }>();
const emit = defineEmits<{ close: []; count: [value: number] }>();
const drawer = ref<HTMLElement>();
const tab = ref<'memories' | 'audits'>('memories');
const memories = ref<UserMemory[]>([]);
const audits = ref<UserMemoryAudit[]>([]);
const setting = ref<UserMemorySetting>();
const busy = ref(false),
  loading = ref(false),
  errorText = ref('');
const keyword = ref(''),
  category = ref(''),
  tier = ref('');
const editor = ref<UserMemoryForm>();
const categories = [
  { value: 'PROFILE', label: '身份' },
  { value: 'PREFERENCE', label: '偏好' },
  { value: 'PROJECT', label: '项目' },
  { value: 'RULE', label: '规则' },
  { value: 'FACT', label: '事实' }
];
const tiers = [
  { value: 'CORE', label: '核心常驻' },
  { value: 'ARCHIVAL', label: '归档' }
];
const sources: Record<string, string> = {
  MANUAL: '手动',
  AGENT_TOOL: '对话记住',
  AUTO_EXTRACT: '自动学习',
  ROLLBACK: '回滚'
};
const actions = { ADD: '新增', UPDATE: '更新', DELETE: '删除', ROLLBACK: '回滚' };
const filtered = computed(() => {
  const query = keyword.value.trim().toLocaleLowerCase();
  return memories.value
    .filter(
      item =>
        (!category.value || item.category === category.value) &&
        (!tier.value || item.tier === tier.value) &&
        (!query || `${item.content} ${item.keywords || ''}`.toLocaleLowerCase().includes(query))
    )
    .toSorted((a, b) => Number(b.pinned === '1') - Number(a.pinned === '1'));
});
let loadVersion = 0;
async function load() {
  const version = ++loadVersion;
  loading.value = true;
  errorText.value = '';
  try {
    const [items, preferences, history] = await Promise.all([api.list(), api.getSetting(), api.audits()]);
    if (version !== loadVersion) return;
    memories.value = items.data || [];
    setting.value = preferences.data;
    audits.value = history.data || [];
    emit('count', memories.value.length);
  } catch (error) {
    if (version === loadVersion) errorText.value = error instanceof Error ? error.message : '加载个人记忆失败，请重试';
  } finally {
    if (version === loadVersion) loading.value = false;
  }
}
async function saveSetting(field: 'memoryEnabled' | 'autoExtractEnabled') {
  if (!setting.value || busy.value || loading.value) return;
  busy.value = true;
  errorText.value = '';
  const next = { ...setting.value, [field]: setting.value[field] === '1' ? '0' : '1' } as UserMemorySetting;
  try {
    const { data } = await api.updateSetting(next);
    setting.value = data;
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : '保存设置失败，请重试';
  } finally {
    busy.value = false;
  }
}
async function saveMemory() {
  if (!editor.value || busy.value || loading.value) return;
  const data = { ...editor.value, content: editor.value.content.trim(), keywords: editor.value.keywords?.trim() };
  if (!data.content || data.content.length > 500 || (data.keywords?.length || 0) > 512) {
    errorText.value = '记忆内容须为 1–500 个字符，关键词最多 512 个字符';
    return;
  }
  busy.value = true;
  errorText.value = '';
  try {
    if (data.id != null) await api.update(data);
    else await api.add(data);
    editor.value = undefined;
    await load();
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : '保存记忆失败，请重试';
  } finally {
    busy.value = false;
  }
}
async function changeMemory(action: 'pin' | 'delete' | 'clear' | 'rollback', id?: Id) {
  if (busy.value || loading.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    if (action !== 'pin') {
      await ElMessageBox.confirm(
        action === 'clear'
          ? '确认清空全部个人记忆？历史记录将保留，可在变更历史中回滚。'
          : action === 'rollback'
            ? '确认撤销这条历史变更？这会修改当前个人记忆。'
            : '确认删除这条个人记忆？',
        action === 'clear' ? '清空全部记忆' : action === 'rollback' ? '回滚记忆变更' : '删除记忆',
        {
          appendTo: drawer.value!.closest<HTMLElement>('.dsh-workspace-root')!,
          customClass: 'dsh-session-modal',
          confirmButtonText: '确认',
          cancelButtonText: '取消',
          type: 'warning'
        }
      );
    }
    if (action === 'clear') await api.clear();
    else if (id != null) {
      if (action === 'pin') await api.pin(id);
      else if (action === 'delete') await api.remove(id);
      else await api.rollback(id);
    }
    editor.value = undefined;
    await load();
  } catch (error) {
    if (error !== 'cancel' && error !== 'close')
      errorText.value = error instanceof Error ? error.message : '操作失败，请重试';
  } finally {
    busy.value = false;
  }
}
function keydown(event: KeyboardEvent) {
  if ((event.target as HTMLElement).closest('.dsh-select')?.querySelector('[aria-expanded="true"]')) return;
  if (event.key === 'Escape' && !busy.value) emit('close');
  if (event.key !== 'Tab') return;
  const buttons = drawer.value?.querySelectorAll<HTMLElement>(
    'button:not(:disabled), input:not(:disabled), textarea:not(:disabled)'
  );
  if (!buttons?.length) return;
  const first = buttons[0],
    last = buttons[buttons.length - 1];
  if (event.shiftKey && (document.activeElement === first || document.activeElement === drawer.value)) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault();
    first.focus();
  }
}
const previousFocus = document.activeElement as HTMLElement | null;
onMounted(async () => {
  drawer.value?.focus();
  await load();
});
watch(() => props.revision, load);
watch(editor, async value => {
  if (value) {
    await nextTick();
    drawer.value?.querySelector<HTMLTextAreaElement>('[aria-label="记忆内容"]')?.focus();
  }
});
onBeforeUnmount(() => {
  ++loadVersion;
  previousFocus?.focus();
});
</script>

<template>
  <div class="dsh-memory-overlay" @keydown.stop="keydown">
    <button class="dsh-memory-mask" aria-label="关闭个人记忆遮罩" :disabled="busy" @click="emit('close')" />
    <section
      ref="drawer"
      class="dsh-memory-drawer"
      role="dialog"
      aria-modal="true"
      aria-label="个人记忆"
      tabindex="-1"
      :aria-busy="loading || busy"
    >
      <header class="dsh-memory-header">
        <div>
          <WorkspaceIcon name="brain" :size="20" />
          <h2>个人记忆</h2>
          <small>{{ memories.length }} 条</small>
        </div>
        <button class="dsh-icon-button" aria-label="关闭个人记忆" :disabled="busy" @click="emit('close')">
          <WorkspaceIcon name="close" />
        </button>
      </header>
      <p class="dsh-memory-intro">仅对你生效，跨会话参考。无痕会话不读取也不写入个人记忆。</p>
      <div class="dsh-memory-settings">
        <label
          v-for="item in [
            { key: 'memoryEnabled', label: '启用个人记忆' },
            { key: 'autoExtractEnabled', label: '对话后自动学习' }
          ]"
          :key="item.key"
        >
          <span>{{ item.label }}</span>
          <button
            type="button"
            class="dsh-memory-switch"
            role="switch"
            :aria-label="item.label"
            :aria-checked="setting?.[item.key as keyof UserMemorySetting] === '1'"
            :disabled="
              busy || loading || !setting || (item.key === 'autoExtractEnabled' && setting.memoryEnabled !== '1')
            "
            @click="saveSetting(item.key as 'memoryEnabled' | 'autoExtractEnabled')"
          >
            <span />
          </button>
        </label>
      </div>
      <nav class="dsh-memory-tabs" role="tablist" aria-label="个人记忆视图">
        <button role="tab" :aria-selected="tab === 'memories'" @click="tab = 'memories'">我的记忆</button>
        <button role="tab" :aria-selected="tab === 'audits'" @click="tab = 'audits'">变更历史</button>
        <button class="dsh-text-button" :disabled="busy || loading" @click="load">刷新</button>
      </nav>
      <p v-if="errorText" class="dsh-memory-error" role="alert">{{ errorText }}</p>
      <div class="dsh-memory-body">
        <p v-if="loading" role="status">加载个人记忆中…</p>
        <template v-if="tab === 'memories'">
          <div class="dsh-memory-filters">
            <input v-model="keyword" type="search" placeholder="搜索内容或关键词" aria-label="搜索个人记忆" />
            <DshSelect
              v-model="category"
              :options="[{ value: '', label: '全部分类' }, ...categories]"
              label="记忆分类筛选"
            />
            <DshSelect v-model="tier" :options="[{ value: '', label: '全部层级' }, ...tiers]" label="记忆层级筛选" />
          </div>
          <div class="dsh-memory-toolbar">
            <button
              class="dsh-text-button"
              :disabled="busy || loading"
              @click="editor = { content: '', category: 'FACT', tier: 'CORE', keywords: '', pinned: '0', status: '0' }"
            >
              <WorkspaceIcon name="plus" :size="14" />
              新增记忆
            </button>
            <button
              class="dsh-text-button is-danger"
              :disabled="busy || loading || !memories.length"
              @click="changeMemory('clear')"
            >
              清空全部
            </button>
          </div>
          <form v-if="editor" class="dsh-memory-editor" @submit.prevent="saveMemory">
            <strong>{{ editor.id != null ? '编辑记忆' : '新增记忆' }}</strong>
            <textarea
              v-model="editor.content"
              aria-label="记忆内容"
              placeholder="一条长期有效的偏好、背景或约定"
              maxlength="500"
              rows="3"
              required
              :disabled="busy"
            />
            <small>{{ editor.content.length }}/500</small>
            <div class="dsh-memory-editor-options">
              <DshSelect v-model="editor.category" :options="categories" label="记忆分类" :disabled="busy" />
              <DshSelect v-model="editor.tier" :options="tiers" label="记忆层级" :disabled="busy" />
              <DshSelect
                v-model="editor.status"
                :options="[
                  { value: '0', label: '启用' },
                  { value: '1', label: '停用' }
                ]"
                label="记忆状态"
                :disabled="busy"
              />
            </div>
            <input
              v-model="editor.keywords"
              aria-label="记忆关键词"
              placeholder="关键词（空格或逗号分隔）"
              maxlength="512"
              :disabled="busy"
            />
            <div class="dsh-memory-editor-actions">
              <button type="button" class="dsh-text-button" :disabled="busy" @click="editor = undefined">取消</button>
              <button type="submit" class="dsh-primary-button" :disabled="busy || loading">保存记忆</button>
            </div>
          </form>
          <article v-for="item in filtered" :key="item.id" class="dsh-memory-card" :data-memory-id="item.id">
            <p>{{ item.content }}</p>
            <div class="dsh-memory-tags">
              <span>{{ categories.find(option => option.value === item.category)?.label || item.category }}</span>
              <span>{{ item.tier === 'CORE' ? '核心常驻' : '归档' }}</span>
              <span>{{ sources[item.sourceType || 'MANUAL'] || item.sourceType }}</span>
              <span v-if="item.status === '1'">已停用</span>
            </div>
            <footer>
              <small>命中 {{ item.hitCount || 0 }} 次</small>
              <button
                class="dsh-icon-button"
                :aria-label="item.pinned === '1' ? '取消置顶记忆' : '置顶记忆'"
                :aria-pressed="item.pinned === '1'"
                :disabled="busy || loading"
                @click="changeMemory('pin', item.id)"
              >
                <WorkspaceIcon :name="item.pinned === '1' ? 'pin-filled' : 'pin'" :size="14" />
              </button>
              <button
                class="dsh-icon-button"
                aria-label="编辑记忆"
                :disabled="busy || loading"
                @click="
                  editor = {
                    id: item.id,
                    content: item.content,
                    category: item.category,
                    tier: item.tier,
                    keywords: item.keywords || '',
                    pinned: item.pinned,
                    status: item.status
                  }
                "
              >
                <WorkspaceIcon name="edit" :size="14" />
              </button>
              <button
                class="dsh-icon-button"
                aria-label="删除记忆"
                :disabled="busy || loading"
                @click="changeMemory('delete', item.id)"
              >
                <WorkspaceIcon name="square-minus" :size="14" />
              </button>
            </footer>
          </article>
          <p v-if="!loading && !filtered.length" class="dsh-memory-empty">
            {{ memories.length ? '没有匹配的记忆' : '还没有个人记忆，添加一条长期有效的约定吧。' }}
          </p>
        </template>
        <template v-else>
          <p class="dsh-memory-intro">最近 50 条变更。回滚会撤销该次变更，并保留新的审计记录。</p>
          <ol class="dsh-memory-history">
            <li v-for="item in audits" :key="item.id">
              <header>
                <strong>{{ actions[item.action] }}</strong>
                <span>{{ sources[item.sourceType || 'MANUAL'] || item.sourceType }}</span>
                <time>{{ item.createTime }}</time>
              </header>
              <div
                v-if="item.beforeContent != null || item.beforeCategory || item.beforeTier"
                class="dsh-memory-before"
              >
                <small>
                  变更前 ·
                  {{ categories.find(option => option.value === item.beforeCategory)?.label || item.beforeCategory }} ·
                  {{ item.beforeTier === 'CORE' ? '核心常驻' : item.beforeTier === 'ARCHIVAL' ? '归档' : '' }}
                </small>
                <p>{{ item.beforeContent || '（空）' }}</p>
              </div>
              <div v-if="item.afterContent != null || item.afterCategory || item.afterTier">
                <small>
                  变更后 ·
                  {{ categories.find(option => option.value === item.afterCategory)?.label || item.afterCategory }} ·
                  {{ item.afterTier === 'CORE' ? '核心常驻' : item.afterTier === 'ARCHIVAL' ? '归档' : '' }}
                </small>
                <p>{{ item.afterContent || '（空）' }}</p>
              </div>
              <p v-if="item.reason">{{ item.reason }}</p>
              <button
                v-if="item.action !== 'ROLLBACK' && item.memoryId != null"
                class="dsh-text-button"
                :disabled="busy || loading"
                @click="changeMemory('rollback', item.id)"
              >
                <WorkspaceIcon name="refresh" :size="13" />
                回滚
              </button>
            </li>
          </ol>
          <p v-if="!loading && !audits.length" class="dsh-memory-empty">暂无记忆变更记录</p>
        </template>
      </div>
    </section>
  </div>
</template>
