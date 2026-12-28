<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus';
import { computed, onMounted, ref, watch } from 'vue';
import type { Agent, DefaultMainAgentRule, DefaultMainTargetType, Id } from '@/api/multiAgent/types';
import type { DeptTreeVO } from '@/api/system/dept/types';
import type { RoleVO } from '@/api/system/role/types';
import { deleteDefaultMainRule, listDefaultMainRules, saveDefaultMainRule } from '@/api/multiAgent/agent';
import { listRole } from '@/api/system/role';
import { deptTreeSelect } from '@/api/system/user';
import AgentUserSelect from './AgentUserSelect.vue';

const props = defineProps<{ agents: Agent[] }>();
defineEmits<{ closed: [] }>();
const tabs = [
  { label: '全局默认', value: 'GLOBAL' },
  { label: '按部门', value: 'DEPT' },
  { label: '按角色', value: 'ROLE' },
  { label: '按用户', value: 'USER' }
];
const tab = ref<DefaultMainTargetType>('GLOBAL');
const rules = ref<DefaultMainAgentRule[]>([]);
const rows = computed(() => rules.value.filter(rule => rule.targetType === tab.value));
const target = ref<Id>();
const current = computed(() =>
  rows.value.find(rule => tab.value === 'GLOBAL' || String(rule.targetId) === String(target.value))
);
const agent = ref<Id>();
const priority = ref(100);
const departments = ref<DeptTreeVO[]>([]);
const roles = ref<RoleVO[]>([]);
const busy = ref(false);
const ready = ref(false);
let roleSearch = 0;

watch(tab, async value => {
  target.value = undefined;
  if (value === 'DEPT' && !departments.value.length) departments.value = (await deptTreeSelect()).data || [];
});
watch([tab, current], () => {
  agent.value = props.agents.find(item => String(item.id) === String(current.value?.agentId))?.id;
  priority.value = current.value?.priority ?? 100;
});

async function searchRoles(roleName = '') {
  const seq = ++roleSearch;
  const { data } = await listRole({ pageNum: 1, pageSize: 50, roleName, roleKey: '', status: '0' });
  if (seq !== roleSearch) return;
  const options = new Map(
    roles.value.filter(r => String(r.roleId) === String(target.value)).map(r => [String(r.roleId), r])
  );
  data?.rows.forEach(r => options.set(String(r.roleId), r));
  roles.value = [...options.values()];
}

async function refresh() {
  ready.value = false;
  rules.value = (await listDefaultMainRules()).data || [];
  ready.value = true;
}
onMounted(refresh);

async function submit(remove?: DefaultMainAgentRule) {
  if (remove) {
    const confirmed = await ElMessageBox.confirm(
      `确认清除「${remove.targetName || '全局默认'}」的默认主脑规则？`,
      '清除规则',
      { type: 'warning' }
    ).catch(() => false);
    if (!confirmed) return;
  }
  busy.value = true;
  try {
    if (remove) {
      await deleteDefaultMainRule(remove.id);
    } else if (agent.value != null) {
      await saveDefaultMainRule({
        id: current.value?.id,
        targetType: tab.value,
        targetId: target.value,
        agentId: agent.value,
        priority: priority.value,
        remark: current.value?.remark
      });
    }
    ElMessage.success(remove ? '已清除规则' : '默认主脑已保存');
    if (tab.value !== 'GLOBAL') {
      target.value = undefined;
      agent.value = undefined;
      priority.value = 100;
    }
    await refresh();
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="true"
    title="默认主脑配置"
    width="920px"
    style="max-width: 100%"
    append-to-body
    :close-on-click-modal="false"
    @closed="$emit('closed')"
  >
    <div class="defaults" v-loading="busy">
      <div class="notice">
        指定用户 &gt; 指定角色（优先级数字越小越优先） &gt; 指定部门（子部门继承） &gt; 全局默认 &gt; 可见列表首个
        <br />
        始终遵循 4 级 RBAC 权限限制，员工无权使用的主脑将自动跳过。
      </div>
      <el-segmented v-model="tab" :options="tabs" :disabled="!ready" block />
      <div class="edit-row">
        <el-tree-select
          v-if="tab === 'DEPT'"
          v-model="target"
          :data="departments"
          :props="{ label: 'label', children: 'children' }"
          node-key="id"
          check-strictly
          filterable
          clearable
          placeholder="选择部门"
        />
        <el-select
          v-if="tab === 'ROLE'"
          v-model="target"
          filterable
          remote
          clearable
          :remote-method="searchRoles"
          placeholder="搜索角色"
          @visible-change="open => open && searchRoles()"
        >
          <el-option v-for="role in roles" :key="role.roleId" :label="role.roleName" :value="role.roleId" />
        </el-select>
        <AgentUserSelect v-if="tab === 'USER'" v-model="target" />
        <el-select v-model="agent" filterable placeholder="选择默认主脑" no-data-text="暂无启用的主脑">
          <el-option
            v-for="item in agents"
            :key="item.id"
            :value="item.id"
            :label="`${item.agentName} (${item.agentCode})`"
          />
        </el-select>
        <label v-if="tab === 'ROLE'">
          优先级
          <el-input-number v-model="priority" :min="1" :max="9999" :precision="0" controls-position="right" />
        </label>
        <div>
          <el-button
            type="primary"
            :disabled="!ready || agent == null || (tab !== 'GLOBAL' && target == null)"
            @click="submit()"
          >
            {{ tab === 'GLOBAL' ? '保存' : current ? '更新规则' : '新增规则' }}
          </el-button>
          <el-button v-if="tab === 'GLOBAL'" :disabled="!current || !ready" @click="submit(current)">清除</el-button>
        </div>
      </div>
      <template v-if="tab === 'GLOBAL'">
        <div v-if="current?.visibleWarning" class="warning">{{ current.visibleWarning }}</div>
        <div v-if="current && !agents.some(a => String(a.id) === String(current?.agentId))" class="warning">
          原默认主脑已不可用，请重新选择或清除。
        </div>
      </template>
      <el-table v-else :data="rows" max-height="350" empty-text="暂无规则，选择目标与主脑后即可新增">
        <el-table-column label="目标名称" prop="targetName" min-width="130" show-overflow-tooltip />
        <el-table-column label="默认主脑" prop="agentName" min-width="130" show-overflow-tooltip />
        <el-table-column label="优先级" prop="priority" width="82" />
        <el-table-column label="权限预警" min-width="150">
          <template #default="{ row }">
            <el-tag v-if="row.visibleWarning" type="warning" class="warning">{{ row.visibleWarning }}</el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" prop="updateTime" width="178" />
        <el-table-column label="操作" width="72">
          <template #default="{ row }">
            <el-button link type="danger" :disabled="!ready" @click="submit(row as DefaultMainAgentRule)">
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </el-dialog>
</template>

<style scoped>
.defaults {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 18px;
}
.notice {
  background: #f0f7ff;
  color: #345b88;
  padding: 12px 16px;
  border-radius: 10px;
  line-height: 1.8;
}
.el-segmented {
  --el-segmented-item-selected-bg-color: white;
  --el-segmented-item-selected-color: #245ac0;
  padding: 4px;
  min-height: 40px;
}
:deep(.el-segmented__item-selected) {
  box-shadow: 0 1px 4px #15294b1a;
}
.edit-row {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-items: center;
  padding: 16px;
  border: 1px solid #e5ebf4;
  border-radius: 12px;
}
.edit-row > :deep(.el-select) {
  flex: 1 1 190px;
  min-width: 0;
}
.el-input-number {
  width: 105px;
  margin-left: 6px;
}
.warning {
  color: #995904;
  white-space: normal;
  height: auto;
  line-height: 1.6;
}
</style>
