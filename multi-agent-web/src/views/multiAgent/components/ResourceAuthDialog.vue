<script setup lang="ts">
import { computed, getCurrentInstance, ref, watch } from 'vue';
import type { Id, ResourceAuth, ResourceType, ScopeType } from '@/api/multiAgent/types';
import type { DeptTreeVO } from '@/api/system/dept/types';
import type { RoleVO } from '@/api/system/role/types';
import type { UserVO } from '@/api/system/user/types';
import * as agentApi from '@/api/multiAgent/agent';
import * as mcpApi from '@/api/multiAgent/mcp';
import * as modelApi from '@/api/multiAgent/model';
import * as skillApi from '@/api/multiAgent/skill';
import { listRole, optionSelect as roleOptions } from '@/api/system/role';
import { deptTreeSelect, listUser, optionSelect as userOptions } from '@/api/system/user';

const emit = defineEmits<{ (event: 'saved'): void }>();
const { proxy } = getCurrentInstance()!;

const scopeCards: { value: ScopeType; title: string; desc: string }[] = [
  { value: 'ALL', title: '全员可见', desc: '所有已登录员工可用' },
  { value: 'DEPT', title: '指定部门', desc: '按部门白名单授权' },
  { value: 'ROLE', title: '指定角色', desc: '按角色白名单授权' },
  { value: 'PRIVATE', title: '仅创建人', desc: '仅本人可见与使用' }
];

const visible = ref(false);
const loading = ref(false);
const saving = ref(false);
const ready = ref(false);
const grantsLoaded = ref(false);
const title = ref('资源授权');
const scope = ref<ScopeType>('ALL');
const resourceType = ref<ResourceType>('AGENT');
const resourceId = ref<Id>('');
const departments = ref<DeptTreeVO[]>([]);
const roles = ref<RoleVO[]>([]);
const users = ref<UserVO[]>([]);
const deptIds = ref<Id[]>([]);
const roleIds = ref<Id[]>([]);
const userIds = ref<Id[]>([]);
const api = { AGENT: agentApi, SKILL: skillApi, MCP: mcpApi, MODEL: modelApi };
let loadVersion = 0;

const needsGrants = computed(() => scope.value === 'DEPT' || scope.value === 'ROLE');
const selectedCount = computed(() => {
  if (scope.value === 'DEPT') return deptIds.value.length + userIds.value.length;
  if (scope.value === 'ROLE') return roleIds.value.length + userIds.value.length;
  return 0;
});

async function loadGrantOptions() {
  if (grantsLoaded.value) {
    ready.value = true;
    return;
  }
  const version = ++loadVersion;
  loading.value = true;
  ready.value = false;
  try {
    const [auth, dept] = await Promise.all([api[resourceType.value].getAuth(resourceId.value), deptTreeSelect()]);
    if (version !== loadVersion) return;
    departments.value = dept.data || [];
    const grants = auth.data || [];
    deptIds.value = grants.filter(item => item.targetType === 'DEPT').map(item => item.targetId);
    roleIds.value = grants.filter(item => item.targetType === 'ROLE').map(item => item.targetId);
    userIds.value = grants.filter(item => item.targetType === 'USER').map(item => item.targetId);
    const [role, user] = await Promise.all([
      roleIds.value.length
        ? roleOptions(roleIds.value)
        : listRole({ pageNum: 1, pageSize: 50, roleName: '', roleKey: '', status: '0' }).then(r => ({
            data: r.data?.rows || []
          })),
      userIds.value.length ? userOptions(userIds.value) : Promise.resolve({ data: [] as UserVO[] })
    ]);
    if (version !== loadVersion) return;
    roles.value = role.data || [];
    users.value = user.data || [];
    grantsLoaded.value = true;
    ready.value = true;
  } catch {
    if (version === loadVersion) proxy?.$modal.msgError('授权数据加载失败，请关闭后重试；当前禁止保存以保留已有授权');
  } finally {
    if (version === loadVersion) loading.value = false;
  }
}

async function open(type: ResourceType, id: Id, name: string, scopeType: ScopeType) {
  loadVersion++;
  resourceType.value = type;
  resourceId.value = id;
  title.value = `${name} · 可见范围与授权`;
  scope.value = scopeType || 'ALL';
  deptIds.value = [];
  roleIds.value = [];
  userIds.value = [];
  roles.value = [];
  users.value = [];
  grantsLoaded.value = false;
  visible.value = true;
  ready.value = true;
  if (scope.value === 'DEPT' || scope.value === 'ROLE') {
    await loadGrantOptions();
  } else {
    loading.value = false;
  }
}

watch(scope, next => {
  if (visible.value && (next === 'DEPT' || next === 'ROLE')) {
    void loadGrantOptions();
  } else if (visible.value) {
    ready.value = true;
  }
});

async function searchRoles(keyword: string) {
  const { data } = await listRole({ pageNum: 1, pageSize: 50, roleName: keyword, roleKey: '', status: '0' });
  const options = new Map(
    roles.value.filter(item => roleIds.value.includes(item.roleId)).map(item => [String(item.roleId), item])
  );
  data?.rows.forEach(item => options.set(String(item.roleId), item));
  roles.value = [...options.values()];
}

async function searchUsers(keyword: string) {
  const { data } = await listUser({ pageNum: 1, pageSize: 50, userName: keyword, status: '0' });
  const options = new Map(
    users.value.filter(item => userIds.value.includes(item.userId)).map(item => [String(item.userId), item])
  );
  data?.rows.forEach(item => options.set(String(item.userId), item));
  users.value = [...options.values()];
}

async function save() {
  if (!ready.value || saving.value) return;
  if (needsGrants.value && selectedCount.value === 0) {
    try {
      await proxy?.$modal.confirm(
        `当前可见范围为「${scope.value === 'ROLE' ? '指定角色' : '指定部门'}」但未选择任何授权对象，保存后普通用户将均不可见，确认继续保存？`
      );
    } catch {
      return;
    }
  }
  saving.value = true;
  try {
    const grants: ResourceAuth[] = needsGrants.value
      ? [
          ...(scope.value === 'DEPT' ? deptIds.value.map(targetId => ({ targetType: 'DEPT' as const, targetId })) : []),
          ...(scope.value === 'ROLE' ? roleIds.value.map(targetId => ({ targetType: 'ROLE' as const, targetId })) : []),
          ...userIds.value.map(targetId => ({ targetType: 'USER' as const, targetId }))
        ]
      : [];
    await api[resourceType.value].saveAuth(resourceId.value, grants, scope.value);
    proxy?.$modal.msgSuccess('可见范围与授权已生效');
    visible.value = false;
    emit('saved');
  } finally {
    saving.value = false;
  }
}
defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="title"
    width="660px"
    append-to-body
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    :show-close="!saving"
  >
    <div v-loading="loading" class="auth-dialog-body">
      <div class="section-label">选择可见范围</div>
      <div class="scope-card-grid" role="radiogroup" aria-label="可见范围">
        <button
          v-for="item in scopeCards"
          :key="item.value"
          type="button"
          role="radio"
          class="scope-card"
          :class="{ 'is-active': scope === item.value, 'is-disabled': saving }"
          :aria-checked="scope === item.value"
          :disabled="saving"
          @click="scope = item.value"
        >
          <div class="scope-card-head">
            <span class="scope-card-title">{{ item.title }}</span>
            <span class="scope-card-indicator" aria-hidden="true"></span>
          </div>
          <span class="scope-card-desc">{{ item.desc }}</span>
        </button>
      </div>

      <div v-if="needsGrants" class="scope-grant-panel">
        <div v-if="!loading && selectedCount === 0" class="scope-inline-notice is-warning">
          <span class="notice-dot"></span>
          <span>尚未选择任何授权对象，保存后普通用户将均不可见。</span>
        </div>
        <div class="grant-fields">
          <div v-if="scope === 'DEPT'" class="grant-field">
            <label class="grant-label">授权部门</label>
            <el-tree-select
              v-model="deptIds"
              :data="departments"
              :props="{ label: 'label', children: 'children' }"
              node-key="id"
              multiple
              show-checkbox
              check-strictly
              filterable
              clearable
              :disabled="!ready || saving"
              class="w-full"
              placeholder="选择可见部门（不自动包含下级部门）"
            />
          </div>
          <div v-if="scope === 'ROLE'" class="grant-field">
            <label class="grant-label">授权角色</label>
            <el-select
              v-model="roleIds"
              multiple
              filterable
              remote
              :remote-method="searchRoles"
              :disabled="!ready || saving"
              class="w-full"
              placeholder="选择或搜索可见角色"
              @visible-change="open => open && searchRoles('')"
            >
              <el-option v-for="role in roles" :key="role.roleId" :value="role.roleId" :label="role.roleName" />
            </el-select>
          </div>
          <div class="grant-field">
            <label class="grant-label">补充指定员工 <span class="grant-optional">（可选）</span></label>
            <el-select
              v-model="userIds"
              multiple
              filterable
              remote
              :remote-method="searchUsers"
              :disabled="!ready || saving"
              class="w-full"
              placeholder="额外指定可见的员工（按用户名搜索）"
              @visible-change="open => open && searchUsers('')"
            >
              <el-option
                v-for="user in users"
                :key="user.userId"
                :value="user.userId"
                :label="`${user.nickName || user.userName} (${user.userName})`"
              />
            </el-select>
          </div>
        </div>
      </div>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!ready" @click="save">保存生效</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.auth-dialog-body {
  padding: 4px 2px 6px;
}
.section-label {
  font-size: 13px;
  font-weight: 500;
  color: var(--el-text-color-regular, #4b5563);
  margin-bottom: 10px;
}
.scope-card-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}
.scope-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--el-border-color-light, #e4e7ed);
  background: var(--el-bg-color, #fff);
  text-align: left;
  cursor: pointer;
  transition: border-color 0.16s ease, background-color 0.16s ease, box-shadow 0.16s ease;
  line-height: 1.35;
}
.scope-card:hover:not(.is-disabled) {
  border-color: #b8cdfa;
  background: #fafcff;
}
.scope-card.is-active {
  border-color: var(--el-color-primary, #409eff);
  background: #f3f8ff;
  box-shadow: 0 0 0 1px rgba(64, 158, 255, 0.12);
}
.scope-card.is-disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.scope-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  gap: 6px;
}
.scope-card-title {
  font-size: 13px;
  font-weight: 500;
  color: var(--el-text-color-primary, #1f2937);
}
.scope-card.is-active .scope-card-title {
  color: var(--el-color-primary, #2563eb);
  font-weight: 600;
}
.scope-card-indicator {
  width: 14px;
  height: 14px;
  border-radius: 999px;
  border: 1.5px solid #cfd6e4;
  flex-shrink: 0;
  position: relative;
}
.scope-card.is-active .scope-card-indicator {
  border-color: var(--el-color-primary, #409eff);
  background: var(--el-color-primary, #409eff);
}
.scope-card.is-active .scope-card-indicator::after {
  content: '';
  position: absolute;
  inset: 3px;
  border-radius: 999px;
  background: #fff;
}
.scope-card-desc {
  font-size: 11px;
  color: var(--el-text-color-secondary, #8a94a6);
  line-height: 1.4;
}
.scope-grant-panel {
  margin-top: 14px;
  padding: 14px 16px 16px;
  border-radius: 10px;
  background: var(--el-fill-color-lighter, #f8fafc);
  border: 1px solid var(--el-border-color-lighter, #e6ecf5);
}
.scope-inline-notice {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #b45309;
  margin-bottom: 12px;
}
.notice-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
  flex-shrink: 0;
}
.grant-fields {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.grant-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.grant-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--el-text-color-regular, #4b5563);
}
.grant-optional {
  font-weight: 400;
  color: var(--el-text-color-secondary, #9ca3af);
}
@media (max-width: 640px) {
  .scope-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
