<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import type { Id, Session } from '@/api/multiAgent/types';
import { relativeSessionTime, workspaceGroups } from '../presentation';
import { usePopoverDismiss } from '../usePopoverDismiss';
import DshSelect from './DshSelect.vue';
import HarnessMark from './HarnessMark.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{
  sessions: Session[];
  total: number;
  loading: boolean;
  currentId?: Id;
  search: string;
  collapsed: boolean;
  locked?: boolean;
  runningIds?: Set<string>;
  unreadIds?: Set<string>;
  nickname: string;
  avatar: string;
  dark: boolean;
  theme?: string;
  canManage: boolean;
  groupNames?: string[];
  memoryCount?: number;
}>();
const emit = defineEmits<{
  toggle: [];
  new: [];
  select: [session: Session];
  rename: [session: Session];
  delete: [session: Session];
  search: [value: string];
  loadMore: [];
  theme: [theme: 'system' | 'light' | 'dark'];
  management: [];
  memory: [];
  profile: [];
  logout: [];
  newGroup: [];
  pin: [session: Session];
  move: [session: Session, group: string];
}>();
const sort = ref<'active' | 'created'>('active'),
  searching = ref(false),
  more = ref(false),
  shortcuts = ref(false);
const groups = computed(() => workspaceGroups(props.sessions, props.groupNames || [], sort.value));
const expanded = ref(new Set<string>()),
  folded = ref(new Set<string>());
const searchInput = ref<HTMLInputElement>();
watch(
  () => [props.collapsed, searching.value],
  async () => {
    if (!props.collapsed && searching.value) {
      await nextTick();
      searchInput.value?.focus();
    }
  }
);
const menuId = ref<Id>();
const menuAnchor = ref<HTMLElement>(),
  moreAnchor = ref<HTMLElement>();
usePopoverDismiss(menuAnchor, () => {
  menuId.value = undefined;
});
usePopoverDismiss(moreAnchor, () => {
  more.value = false;
  shortcuts.value = false;
});
</script>
<template>
  <aside class="dsh-sidebar" :class="{ 'is-collapsed': collapsed }" aria-label="我的个人会话">
    <div class="dsh-brand-row">
      <div v-if="!collapsed" class="dsh-brand">
        <HarnessMark :size="22" />
        <span>智能工作台</span>
        <b class="dsh-harness-badge">HARNESS</b>
      </div>
      <button
        class="dsh-icon-button"
        :aria-label="collapsed ? '展开侧边栏' : '收起侧边栏'"
        :title="collapsed ? undefined : '收起侧边栏'"
        :data-tooltip="collapsed ? '打开侧边栏' : undefined"
        @click="emit('toggle')"
      >
        <WorkspaceIcon name="sidebar-left" :size="collapsed ? 18 : 17" />
      </button>
    </div>
    <button class="dsh-new-session" title="新会话" @click="emit('new')">
      <WorkspaceIcon name="new" :size="collapsed ? 18 : 16" />
      <span v-if="!collapsed">新会话</span>
    </button>
    <button
      :class="collapsed ? 'dsh-rail-button dsh-memory-entry' : 'dsh-memory-entry'"
      :aria-label="`个人记忆${memoryCount == null ? '' : `（${memoryCount} 条）`}`"
      title="个人记忆"
      @click="emit('memory')"
    >
      <WorkspaceIcon name="brain" :size="18" />
      <span v-if="!collapsed">个人记忆</span>
      <small v-if="memoryCount != null" class="dsh-memory-count">{{ memoryCount }}</small>
    </button>
    <template v-if="collapsed">
      <button class="dsh-rail-button" aria-label="新建工作区分组" title="新建工作区" @click="emit('newGroup')">
        <WorkspaceIcon name="folder-plus" :size="18" />
      </button>
      <button
        class="dsh-rail-button"
        aria-label="搜索个人会话"
        title="搜索"
        @click="
          searching = true;
          emit('toggle');
        "
      >
        <WorkspaceIcon name="search" :size="18" />
      </button>
    </template>
    <template v-if="!collapsed">
      <div class="dsh-workspace-toolbar">
        <span>工作区</span>
        <button
          class="dsh-icon-button"
          aria-label="搜索工作区会话"
          :aria-expanded="searching"
          @click="
            searching = !searching;
            if (!searching) emit('search', '');
          "
        >
          <WorkspaceIcon name="search" :size="14" />
        </button>
        <button
          class="dsh-icon-button"
          :title="sort === 'active' ? '当前按最近活跃，点击按创建时间' : '当前按创建时间，点击按最近活跃'"
          aria-label="切换会话排序"
          @click="sort = sort === 'active' ? 'created' : 'active'"
        >
          <WorkspaceIcon name="sort" :size="15" />
        </button>
        <button class="dsh-icon-button" aria-label="新建工作区分组" title="新建工作区分组" @click="emit('newGroup')">
          <WorkspaceIcon name="folder-plus" :size="16" />
        </button>
      </div>
      <label v-if="searching" class="dsh-session-search">
        <WorkspaceIcon name="search" :size="13" />
        <input
          ref="searchInput"
          :value="search"
          placeholder="搜索会话"
          aria-label="搜索个人会话"
          @input="emit('search', ($event.target as HTMLInputElement).value)"
        />
      </label>
    </template>
    <div class="dsh-sidebar-scroll">
      <template v-if="!collapsed">
        <section v-for="group in groups" :key="group.name" class="dsh-workspace-group">
          <button
            class="dsh-group-heading"
            :aria-expanded="!folded.has(group.name)"
            @click="folded.has(group.name) ? folded.delete(group.name) : folded.add(group.name)"
          >
            <WorkspaceIcon name="chevron" :size="12" :class="{ expanded: !folded.has(group.name) }" />
            <WorkspaceIcon name="folder" :size="14" />
            <strong>{{ group.label }}</strong>
            <small>{{ group.sessions.length }}</small>
          </button>
          <template v-if="!folded.has(group.name)">
            <div
              v-for="session in expanded.has(group.name) ? group.sessions : group.sessions.slice(0, 5)"
              :key="session.id"
              :ref="
                el => {
                  if (menuId === session.id) menuAnchor = el as HTMLElement;
                }
              "
              class="dsh-session-item"
              :class="{ active: String(currentId) === String(session.id), 'menu-open': menuId === session.id }"
            >
              <button class="dsh-session-link" :title="session.title || '未命名会话'" @click="emit('select', session)">
                {{ session.title || '未命名会话' }}
              </button>
              <span
                v-if="session.incognito === '1'"
                class="dsh-incognito-marker"
                title="无痕会话"
                aria-label="无痕会话"
              >
                <WorkspaceIcon name="shield" :size="12" />
              </span>
              <span
                v-if="runningIds?.has(String(session.id))"
                class="dsh-session-status-dot is-running"
                title="运行中"
                aria-label="运行中"
              />
              <span
                v-else-if="unreadIds?.has(String(session.id))"
                class="dsh-session-status-dot is-unread"
                title="已完成"
                aria-label="已完成"
              />
              <WorkspaceIcon v-if="session.pinned === '1'" name="pin-filled" :size="12" class="dsh-pin-marker" />
              <span class="dsh-session-time" :title="session.lastActiveTime || session.createTime">
                {{ relativeSessionTime(session.lastActiveTime || session.createTime) }}
              </span>
              <button
                class="dsh-session-pin dsh-icon-button"
                :aria-label="session.pinned === '1' ? '取消置顶会话' : '置顶会话'"
                :title="session.pinned === '1' ? '取消置顶' : '置顶'"
                @click="emit('pin', session)"
              >
                <WorkspaceIcon :name="session.pinned === '1' ? 'pin-filled' : 'pin'" :size="14" />
              </button>
              <button
                class="dsh-session-more dsh-icon-button"
                :aria-expanded="menuId === session.id"
                aria-label="会话操作"
                @click="menuId = menuId === session.id ? undefined : session.id"
              >
                <WorkspaceIcon name="more" />
              </button>
              <div
                v-if="menuId === session.id"
                class="dsh-context-menu dsh-glass-popover"
                @keydown.esc="menuId = undefined"
              >
                <button
                  @click="
                    emit('pin', session);
                    menuId = undefined;
                  "
                >
                  {{ session.pinned === '1' ? '取消置顶' : '置顶' }}
                </button>
                <label>
                  移动至工作区
                  <DshSelect
                    :disabled="runningIds?.has(String(session.id))"
                    :model-value="session.groupName || ''"
                    :options="[
                      { value: '', label: '未分组', icon: 'folder' },
                      ...(groupNames || []).map(name => ({ value: name, label: name, icon: 'folder' }))
                    ]"
                    label="移动至工作区"
                    @change="
                      emit('move', session, String($event));
                      menuId = undefined;
                    "
                  />
                </label>
                <button
                  :disabled="runningIds?.has(String(session.id))"
                  @click="
                    emit('rename', session);
                    menuId = undefined;
                  "
                >
                  重命名
                </button>
                <button
                  class="is-danger"
                  :disabled="runningIds?.has(String(session.id))"
                  @click="
                    emit('delete', session);
                    menuId = undefined;
                  "
                >
                  删除会话
                </button>
              </div>
            </div>
            <button
              v-if="group.sessions.length > 5"
              class="dsh-session-overflow"
              @click="expanded.has(group.name) ? expanded.delete(group.name) : expanded.add(group.name)"
            >
              {{ expanded.has(group.name) ? '收起' : `展开其余 ${group.sessions.length - 5} 个会话` }}
            </button>
          </template>
        </section>
        <button v-if="sessions.length < total" class="dsh-load-more" :disabled="loading" @click="emit('loadMore')">
          {{ loading ? '加载中…' : '加载更多历史会话' }}
        </button>
        <p v-if="!sessions.length && !groups.some(group => group.name)" class="dsh-sidebar-empty">
          {{ loading ? '加载个人会话…' : search ? '没有匹配的会话' : '从一个新会话开始' }}
        </p>
      </template>
    </div>
    <footer ref="moreAnchor" class="dsh-sidebar-footer">
      <button class="dsh-more-trigger" :aria-expanded="more" aria-label="更多" @click="more = !more">
        <WorkspaceIcon name="more" :size="18" />
        <span v-if="!collapsed">更多</span>
      </button>
      <div v-if="more" class="dsh-more-popover dsh-glass-popover" @keydown.esc="more = false">
        <button
          class="dsh-user"
          title="编辑个人信息"
          @click="
            emit('profile');
            more = false;
          "
        >
          <img v-if="avatar" :src="avatar" alt="用户头像" />
          <span v-else class="dsh-user-fallback">{{ nickname.slice(0, 1) }}</span>
          <strong>{{ nickname }}</strong>
          <WorkspaceIcon name="edit" :size="15" />
        </button>
        <div class="dsh-theme-segments">
          <button
            v-for="item in [
              { value: 'system', label: '跟随系统' },
              { value: 'light', label: '浅色主题' },
              { value: 'dark', label: '深色主题' }
            ]"
            :key="item.value"
            :aria-label="item.label"
            :aria-pressed="theme === item.value"
            @click="emit('theme', item.value as 'system' | 'light' | 'dark')"
          >
            {{ item.label.replace('主题', '') }}
          </button>
        </div>
        <button
          @click="
            emit('profile');
            more = false;
          "
        >
          个人信息
          <WorkspaceIcon name="edit" :size="15" />
        </button>
        <button @click="shortcuts = !shortcuts">
          快捷键一览
          <WorkspaceIcon name="keyboard" :size="15" />
        </button>
        <button
          @click="
            emit('memory');
            more = false;
          "
        >
          个人记忆
          <WorkspaceIcon name="brain" :size="15" />
        </button>
        <p v-if="shortcuts" class="dsh-shortcuts">
          Enter 发送 · Shift+Enter 换行
          <br />
          / 调用技能 · @ 引用文件或子 Agent
        </p>
        <button v-if="canManage" @click="emit('management')">返回管理后台</button>
        <button @click="emit('logout')">退出登录</button>
      </div>
    </footer>
  </aside>
</template>
