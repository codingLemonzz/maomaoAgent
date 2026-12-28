<template>
  <main class="auth-page">
    <div class="auth-shell">
      <section class="auth-brand" :aria-label="brandStore.siteName">
        <div class="brand-header">
          <img :src="brandStore.logoSrc" class="brand-logo" :alt="brandStore.shortName" />
          <span>{{ brandStore.siteName }}</span>
        </div>
        <div class="brand-copy">
          <p v-if="brandStore.subtitle" class="eyebrow">{{ brandStore.subtitle }}</p>
          <h1>
            让每一份灵感，
            <br />
            成为工作的下一步。
          </h1>
          <p class="brand-description">从一个问题开始，与 AI 一起探索、创造和完成。</p>
        </div>
        <div class="brand-capabilities">
          <div>
            <span class="capability-number">01</span>
            <p>
              <strong>多 Agent 自主编排</strong>
              <span>专业分工，让复杂任务有序推进</span>
            </p>
          </div>
          <div>
            <span class="capability-number">02</span>
            <p>
              <strong>个人长期记忆</strong>
              <span>积累工作上下文，延续每一次思考</span>
            </p>
          </div>
          <div>
            <span class="capability-number">03</span>
            <p>
              <strong>安全沙箱与工具协同</strong>
              <span>连接工具与知识，安心执行工作任务</span>
            </p>
          </div>
        </div>
      </section>
      <el-form
        ref="registerRef"
        :model="registerForm"
        :rules="registerRules"
        class="auth-form"
        label-position="top"
        @submit.prevent="handleRegister"
      >
        <div class="form-heading">
          <p class="eyebrow">开始新的协作</p>
          <h2>注册 {{ brandStore.siteName }}</h2>
          <p>创建账号，拥有你的专属 AI 工作空间。</p>
        </div>
        <el-form-item label="用户名" prop="username">
          <el-input v-model="registerForm.username" size="large" autocomplete="username" placeholder="请输入用户名" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="registerForm.password"
            type="password"
            size="large"
            autocomplete="new-password"
            show-password
            placeholder="请输入密码"
          />
        </el-form-item>
        <el-form-item label="确认密码" prop="confirmPassword">
          <el-input
            v-model="registerForm.confirmPassword"
            type="password"
            size="large"
            autocomplete="new-password"
            show-password
            placeholder="请再次输入密码"
          />
        </el-form-item>
        <el-button :loading="loading" size="large" type="primary" native-type="submit" class="submit-button">
          {{ loading ? '注册中…' : '注册' }}
        </el-button>
        <p class="form-note">
          已有账号？
          <router-link to="/login">立即登录</router-link>
        </p>
      </el-form>
    </div>
  </main>
</template>

<script setup lang="ts">
import { to } from 'await-to-js';
import { ElMessageBox } from 'element-plus';
import { ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { useRouter } from 'vue-router';
import type { RegisterForm } from '@/api/types';
import { register } from '@/api/login';
import { useBrandStore } from '@/store/modules/branding';

const brandStore = useBrandStore();
const router = useRouter();
const { t } = useI18n();
const registerForm = ref<RegisterForm>({
  username: '',
  password: '',
  confirmPassword: '',
  userType: 'sys_user'
});
const registerRules: ElFormRules = {
  username: [
    { required: true, trigger: 'blur', message: t('register.rule.username.required') },
    { min: 2, max: 20, trigger: 'blur', message: t('register.rule.username.length', { min: 2, max: 20 }) }
  ],
  password: [
    { required: true, trigger: 'blur', message: t('register.rule.password.required') },
    { min: 5, max: 20, trigger: 'blur', message: t('register.rule.password.length', { min: 5, max: 20 }) },
    {
      pattern: /^[^<>"'|\\]+$/,
      message: t('register.rule.password.pattern', { strings: '< > " \' \\ |' }),
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, trigger: 'blur', message: t('register.rule.confirmPassword.required') },
    {
      validator: (_rule, value, callback) => {
        callback(
          registerForm.value.password === value
            ? undefined
            : new Error(t('register.rule.confirmPassword.equalToPassword'))
        );
      },
      trigger: 'blur'
    }
  ]
};
const loading = ref(false);
const registerRef = ref<ElFormInstance>();
const handleRegister = () => {
  if (loading.value) return;
  registerRef.value?.validate(async (valid: boolean) => {
    if (!valid) return;
    loading.value = true;
    try {
      const [err] = await to(register(registerForm.value));
      if (!err) {
        const username = registerForm.value.username;
        await ElMessageBox.alert(t('register.registerSuccess', { username }), '注册成功', { type: 'success' });
        await router.push({ path: '/login', query: { username } });
      }
    } finally {
      loading.value = false;
    }
  });
};
</script>

<style lang="scss" scoped src="@/assets/styles/auth.scss"></style>
