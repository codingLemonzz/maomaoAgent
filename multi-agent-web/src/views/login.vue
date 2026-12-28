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
        ref="loginRef"
        :model="loginForm"
        :rules="loginRules"
        class="auth-form"
        label-position="top"
        @submit.prevent="handleLogin"
      >
        <div class="form-heading">
          <p class="eyebrow">欢迎回来</p>
          <h2>登录 {{ brandStore.siteName }}</h2>
          <p>开启与 AI 协作的高效一天。</p>
        </div>
        <el-form-item label="用户名" prop="username">
          <el-input v-model="loginForm.username" size="large" autocomplete="username" placeholder="请输入用户名" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="loginForm.password"
            type="password"
            size="large"
            autocomplete="current-password"
            show-password
            placeholder="请输入密码"
          />
        </el-form-item>
        <div class="form-meta">
          <el-checkbox v-model="loginForm.rememberMe">记住我</el-checkbox>
          <router-link v-if="register" to="/register">立即注册</router-link>
        </div>
        <el-button :loading="loading" size="large" type="primary" native-type="submit" class="submit-button">
          {{ loading ? '登录中…' : '登录' }}
        </el-button>
        <p class="form-note">一个账号，连接你的智能工作空间</p>
      </el-form>
    </div>
  </main>
</template>

<script setup lang="ts">
import { to } from 'await-to-js';
import { ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import type { LoginData } from '@/api/types';
import { useBrandStore } from '@/store/modules/branding';
import { useUserStore } from '@/store/modules/user';

const brandStore = useBrandStore();
const userStore = useUserStore();
const router = useRouter();
const remembered = localStorage.getItem('rememberMe') === 'true';
// 只保留用户名偏好，不在浏览器中保存密码。
localStorage.removeItem('password');
const loginForm = ref<LoginData>({
  username: remembered ? localStorage.getItem('username') || '' : '',
  password: '',
  rememberMe: remembered,
  clientId: import.meta.env.VITE_APP_CLIENT_ID,
  grantType: 'password'
});
const loginRules: ElFormRules = {
  username: [{ required: true, trigger: 'blur', message: '请输入用户名' }],
  password: [{ required: true, trigger: 'blur', message: '请输入密码' }]
};
const loading = ref(false);
const register = ref(true);
const redirect = ref('/');
const loginRef = ref<ElFormInstance>();

watch(
  () => router.currentRoute.value.query,
  query => {
    if (typeof query.username === 'string') loginForm.value.username = query.username;
    let target = typeof query.redirect === 'string' ? query.redirect : '';
    try {
      target = decodeURIComponent(target);
    } catch {
      target = '';
    }
    // 只接受站内地址，并避免登录页自循环。
    redirect.value =
      target.startsWith('/') && !target.startsWith('//') && !/^\/login(?:[/?#]|$)/i.test(target) ? target : '/';
  },
  { immediate: true }
);

const handleLogin = () => {
  if (loading.value) return;
  loginRef.value?.validate(async (valid: boolean) => {
    if (!valid) return;
    loading.value = true;
    try {
      if (loginForm.value.rememberMe) {
        localStorage.setItem('username', loginForm.value.username || '');
        localStorage.setItem('rememberMe', 'true');
      } else {
        localStorage.removeItem('username');
        localStorage.removeItem('rememberMe');
      }
      const [err] = await to(userStore.login(loginForm.value));
      if (!err) await router.push(redirect.value);
    } finally {
      loading.value = false;
    }
  });
};
</script>

<style lang="scss" scoped src="@/assets/styles/auth.scss"></style>
