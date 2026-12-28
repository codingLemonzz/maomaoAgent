<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { getUserProfile, updateUserProfile, updateUserPwd, uploadProfileAvatar } from '@/api/system/user';
import { useUserStore } from '@/store/modules/user';
import DshSelect from './DshSelect.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';

const emit = defineEmits<{ close: [] }>();
const userStore = useUserStore();
const dialog = ref<HTMLElement>();
const avatarInput = ref<HTMLInputElement>();
const tab = ref<'profile' | 'password'>('profile');
const loading = ref(true);
const loaded = ref(false);
const saving = ref(false);
const uploading = ref(false);
const errorText = ref('');
const previewUrl = ref('');
const account = reactive({ userName: '', deptName: '', roleGroup: '' });
const form = reactive({ nickName: '', phoneNumber: '', email: '', gender: '2' });
const password = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' });
const busy = computed(() => saving.value || uploading.value);
const previousFocus = document.activeElement as HTMLElement | null;
let disposed = false;

async function loadProfile() {
  loading.value = true;
  errorText.value = '';
  try {
    const { data } = await getUserProfile();
    if (disposed) return;
    if (!data?.user) throw new Error('未能获取个人资料，请重试');
    const user = data.user;
    Object.assign(account, { userName: user.userName, deptName: user.deptName || '', roleGroup: data.roleGroup || '' });
    Object.assign(form, {
      nickName: user.nickName || '',
      phoneNumber: user.phoneNumber || '',
      email: user.email || '',
      gender: user.gender || '2'
    });
    loaded.value = true;
  } catch (error) {
    if (!disposed) errorText.value = error instanceof Error ? error.message : '加载个人资料失败，请重试';
  } finally {
    if (!disposed) loading.value = false;
  }
}

async function saveProfile() {
  if (busy.value || !loaded.value) return;
  const nickName = form.nickName.trim();
  if (!nickName || nickName.length > 30) {
    errorText.value = '用户昵称须为 1–30 个字符';
    return;
  }
  if (form.phoneNumber && !/^1[3-9]\d{9}$/.test(form.phoneNumber.trim())) {
    errorText.value = '请输入正确的手机号码';
    return;
  }
  saving.value = true;
  errorText.value = '';
  try {
    await updateUserProfile({
      nickName,
      phoneNumber: form.phoneNumber.trim() || undefined,
      email: form.email.trim(),
      gender: form.gender
    });
    userStore.setNickname(nickName);
    form.nickName = nickName;
    if (!disposed) ElMessage.success('个人资料已保存');
  } catch (error) {
    if (!disposed) errorText.value = error instanceof Error ? error.message : '保存失败，请重试';
  } finally {
    saving.value = false;
  }
}

async function uploadAvatar(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || busy.value || !loaded.value) return;
  if (
    !file.size ||
    file.size > 5 * 1024 * 1024 ||
    !['image/png', 'image/jpeg', 'image/webp', 'image/gif'].includes(file.type) ||
    !/\.(jpe?g|png|webp|gif)$/i.test(file.name)
  ) {
    errorText.value = '仅支持上传 JPG、PNG、WEBP 或 GIF 格式的图片，且不超过 5MB';
    return;
  }
  uploading.value = true;
  errorText.value = '';
  try {
    previewUrl.value = URL.createObjectURL(file);
    const data = new FormData();
    data.append('file', file);
    const response = await uploadProfileAvatar(data);
    if (!response.data?.imgUrl) throw new Error('未能获取头像地址，请重试');
    userStore.setAvatar(response.data.imgUrl);
    if (!disposed) ElMessage.success('头像已更新');
  } catch (error) {
    if (!disposed) errorText.value = error instanceof Error ? error.message : '上传头像失败，请重试';
  } finally {
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
    previewUrl.value = '';
    uploading.value = false;
  }
}

async function savePassword() {
  if (busy.value) return;
  if (!password.oldPassword || password.newPassword.length < 6) {
    errorText.value = '请输入旧密码，新密码至少需要 6 个字符';
    return;
  }
  if (password.newPassword !== password.confirmPassword) {
    errorText.value = '两次输入的新密码不一致';
    return;
  }
  saving.value = true;
  errorText.value = '';
  try {
    await updateUserPwd(password.oldPassword, password.newPassword);
    Object.assign(password, { oldPassword: '', newPassword: '', confirmPassword: '' });
    if (!disposed) ElMessage.success('密码修改成功');
  } catch (error) {
    if (!disposed) errorText.value = error instanceof Error ? error.message : '修改密码失败，请重试';
  } finally {
    saving.value = false;
  }
}

function keydown(event: KeyboardEvent) {
  if ((event.target as HTMLElement).closest('.dsh-select')?.querySelector('[aria-expanded="true"]')) return;
  if (event.key === 'Escape' && !busy.value) emit('close');
  if (event.key !== 'Tab') return;
  const controls = dialog.value?.querySelectorAll<HTMLElement>(
    'button:not(:disabled), input:not(:disabled):not([hidden]), select:not(:disabled)'
  );
  if (!controls?.length) return;
  const first = controls[0],
    last = controls[controls.length - 1];
  if (event.shiftKey && (document.activeElement === first || document.activeElement === dialog.value)) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault();
    first.focus();
  }
}

onMounted(() => {
  dialog.value?.focus();
  void loadProfile();
});
onBeforeUnmount(() => {
  disposed = true;
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
  previousFocus?.focus();
});
</script>

<template>
  <div class="dsh-profile-overlay" @keydown.stop="keydown">
    <button class="dsh-profile-mask" aria-label="关闭个人信息遮罩" :disabled="busy" @click="emit('close')" />
    <section
      ref="dialog"
      class="dsh-profile-modal"
      role="dialog"
      aria-modal="true"
      aria-label="个人信息"
      tabindex="-1"
      :aria-busy="loading || busy"
    >
      <header class="dsh-profile-header">
        <div>
          <h2>个人信息</h2>
          <p>完善资料，让协作更有温度</p>
        </div>
        <button class="dsh-icon-button" aria-label="关闭个人信息" :disabled="busy" @click="emit('close')">
          <WorkspaceIcon name="close" :size="18" />
        </button>
      </header>
      <nav class="dsh-profile-tabs" role="tablist" aria-label="个人信息设置">
        <button
          role="tab"
          :aria-selected="tab === 'profile'"
          :disabled="busy"
          @click="
            tab = 'profile';
            errorText = '';
          "
        >
          基本资料
        </button>
        <button
          role="tab"
          :aria-selected="tab === 'password'"
          :disabled="busy"
          @click="
            tab = 'password';
            errorText = '';
          "
        >
          修改密码
        </button>
      </nav>
      <p v-if="errorText" class="dsh-profile-error" role="alert">{{ errorText }}</p>
      <div v-if="loading" class="dsh-profile-status" role="status">正在加载个人资料…</div>
      <div v-else-if="!loaded" class="dsh-profile-status">
        <button class="dsh-text-button" @click="loadProfile">重新加载</button>
      </div>
      <form v-else-if="tab === 'profile'" class="dsh-profile-form" @submit.prevent="saveProfile">
        <div class="dsh-profile-avatar-row">
          <button
            type="button"
            class="dsh-profile-avatar"
            aria-label="更换头像"
            :disabled="busy"
            @click="avatarInput?.click()"
          >
            <img v-if="previewUrl || userStore.avatar" :src="previewUrl || userStore.avatar" alt="个人头像" />
            <strong v-else>{{ (form.nickName || account.userName).slice(0, 1) }}</strong>
            <span :class="{ 'is-uploading': uploading }">{{ uploading ? '上传中…' : '更换头像' }}</span>
          </button>
          <div>
            <strong>{{ form.nickName || account.userName }}</strong>
            <p>JPG、PNG、WEBP 或 GIF，最大 5MB</p>
          </div>
          <input
            ref="avatarInput"
            type="file"
            aria-label="上传头像"
            accept="image/png,image/jpeg,image/webp,image/gif"
            hidden
            :disabled="busy"
            @change="uploadAvatar"
          />
        </div>
        <dl class="dsh-profile-metadata">
          <div>
            <dt>用户名</dt>
            <dd>{{ account.userName }}</dd>
          </div>
          <div v-if="account.deptName">
            <dt>所属部门</dt>
            <dd>{{ account.deptName }}</dd>
          </div>
          <div>
            <dt>角色</dt>
            <dd>{{ account.roleGroup || '—' }}</dd>
          </div>
        </dl>
        <fieldset :disabled="busy" class="dsh-profile-fields">
          <label>
            用户昵称
            <span>*</span>
            <input v-model="form.nickName" aria-label="用户昵称" required maxlength="30" autocomplete="nickname" />
          </label>
          <label>
            手机号码
            <input
              v-model="form.phoneNumber"
              aria-label="手机号码"
              type="tel"
              maxlength="11"
              autocomplete="tel"
              placeholder="填写手机号码"
            />
          </label>
          <label>
            邮箱
            <input
              v-model="form.email"
              aria-label="邮箱"
              type="email"
              maxlength="50"
              autocomplete="email"
              placeholder="填写邮箱地址"
            />
          </label>
          <label>
            性别
            <DshSelect
              v-model="form.gender"
              label="性别"
              :disabled="busy"
              :options="[
                { value: '0', label: '男' },
                { value: '1', label: '女' },
                { value: '2', label: '保密' }
              ]"
            />
          </label>
        </fieldset>
        <footer class="dsh-profile-actions">
          <button type="submit" class="dsh-primary-button" :disabled="busy">
            {{ saving ? '保存中…' : '保存资料' }}
          </button>
        </footer>
      </form>
      <form v-else class="dsh-profile-form" @submit.prevent="savePassword">
        <p class="dsh-profile-hint">定期更新密码，保护你的工作空间。</p>
        <fieldset :disabled="busy" class="dsh-profile-fields">
          <label>
            旧密码
            <input
              v-model="password.oldPassword"
              aria-label="旧密码"
              type="password"
              required
              autocomplete="current-password"
            />
          </label>
          <label>
            新密码
            <input
              v-model="password.newPassword"
              aria-label="新密码"
              type="password"
              required
              minlength="6"
              autocomplete="new-password"
              placeholder="至少 6 个字符"
            />
          </label>
          <label>
            确认新密码
            <input
              v-model="password.confirmPassword"
              aria-label="确认新密码"
              type="password"
              required
              minlength="6"
              autocomplete="new-password"
            />
          </label>
        </fieldset>
        <footer class="dsh-profile-actions">
          <button type="submit" class="dsh-primary-button" :disabled="busy">
            {{ saving ? '提交中…' : '更新密码' }}
          </button>
        </footer>
      </form>
    </section>
  </div>
</template>
