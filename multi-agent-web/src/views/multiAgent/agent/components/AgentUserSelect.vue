<script setup lang="ts">
import { ref, onMounted } from 'vue';
import type { Id } from '@/api/multiAgent/types';
import type { UserVO } from '@/api/system/user/types';
import { listUser, optionSelect } from '@/api/system/user';

const selected = defineModel<Id>();
defineProps<{ initialName?: string }>();
const users = ref<UserVO[]>([]);
const loading = ref(false);
let sequence = 0;

async function search(keyword = '') {
  const current = ++sequence;
  loading.value = true;
  try {
    const query = { pageNum: 1, pageSize: 40, status: '0' };
    const results = await Promise.all([
      listUser({ ...query, userName: keyword }),
      ...(keyword ? [listUser({ ...query, nickName: keyword })] : [])
    ]);
    if (current !== sequence) return;
    const options = new Map(
      users.value.filter(u => String(u.userId) === String(selected.value)).map(u => [String(u.userId), u])
    );
    for (const result of results) {
      result.data?.rows.forEach(user => options.set(String(user.userId), user));
    }
    users.value = [...options.values()];
  } finally {
    if (current === sequence) loading.value = false;
  }
}
onMounted(async () => {
  if (selected.value == null) return;
  const { data } = await optionSelect([selected.value]);
  if (
    data?.length &&
    String(data[0].userId) === String(selected.value) &&
    !users.value.some(u => String(u.userId) === String(selected.value))
  )
    users.value.unshift(data[0]);
});
</script>

<template>
  <el-select
    v-model="selected"
    filterable
    remote
    clearable
    reserve-keyword
    :debounce="220"
    :remote-method="search"
    :loading="loading"
    placeholder="搜索昵称或账号"
    @visible-change="open => open && search()"
    @clear="search()"
  >
    <el-option
      v-if="selected != null && !users.some(u => String(u.userId) === String(selected))"
      :value="selected"
      :label="initialName || '已选员工'"
    />
    <el-option
      v-for="u in users"
      :key="u.userId"
      :value="u.userId"
      :label="u.nickName && u.nickName !== u.userName ? `${u.nickName} (${u.userName})` : u.userName"
    />
  </el-select>
</template>
