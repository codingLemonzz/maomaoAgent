<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  downloadSharedFile,
  getSharedSession,
  previewSharedFilePdf,
  type SessionShareDetail
} from '@/api/multiAgent/share';
import type { Id, SessionFile } from '@/api/multiAgent/types';
import { useBrandStore } from '@/store/modules/branding';
import MessageContent from '../components/MessageContent.vue';
import FilePreview from '../workspace/components/FilePreview.vue';
import WorkspaceIcon from '../workspace/components/WorkspaceIcon.vue';
import { exportSessionToPdf, exportSessionToWord } from '../workspace/exportDoc';
import { formatFileSize } from '../workspace/presentation';

defineOptions({ name: 'MultiAgentShareView' });

const route = useRoute();
const router = useRouter();
const brandStore = useBrandStore();
const token = computed(() => String(route.params.token || ''));

const loading = ref(true);
const errorText = ref('');
const detail = ref<SessionShareDetail>();
const previewFile = ref<SessionFile>();

const sharedDownloader = (fileId: Id, signal?: AbortSignal) => downloadSharedFile(token.value, fileId, signal);
const sharedPdfPreviewer = (fileId: Id, signal?: AbortSignal) => previewSharedFilePdf(token.value, fileId, signal);

async function load() {
  if (!token.value) {
    errorText.value = '分享链接无效';
    loading.value = false;
    return;
  }
  loading.value = true;
  errorText.value = '';
  try {
    const { data } = await getSharedSession(token.value);
    detail.value = data;
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '分享链接不存在、已过期或已撤销';
  } finally {
    loading.value = false;
  }
}

function handleExportWord() {
  if (!detail.value) return;
  exportSessionToWord({
    title: detail.value.share.title,
    agentName: detail.value.agentName,
    ownerName: detail.value.ownerNickName,
    messages: detail.value.messages
  });
}

function handleExportPdf() {
  if (!detail.value) return;
  const ok = exportSessionToPdf({
    title: detail.value.share.title,
    agentName: detail.value.agentName,
    ownerName: detail.value.ownerNickName,
    messages: detail.value.messages
  });
  if (!ok) ElMessage.warning('浏览器拦截了打印窗口，请允许弹窗后重试');
}

onMounted(() => void load());
</script>

<template>
  <div class="share-page">
    <header class="share-topbar">
      <div class="share-topbar-left">
        <span class="share-brand-pill">{{ brandStore.shortName }}</span>
        <strong>{{ brandStore.siteName }}</strong>
        <span class="share-readonly-badge">企业内只读分享</span>
      </div>
      <div class="share-topbar-actions">
        <button v-if="detail" type="button" class="share-btn" @click="handleExportWord">
          <WorkspaceIcon name="file-word" :size="14" />
          <span>导出 Word</span>
        </button>
        <button v-if="detail" type="button" class="share-btn" @click="handleExportPdf">
          <WorkspaceIcon name="export" :size="14" />
          <span>导出 PDF</span>
        </button>
        <button type="button" class="share-btn is-primary" @click="router.push('/workspace')">
          进入我的工作台
        </button>
      </div>
    </header>

    <main class="share-main">
      <div v-if="loading" class="share-state-card">正在验证企业身份并加载分享内容…</div>
      <div v-else-if="errorText" class="share-state-card is-error">
        <h3>无法访问该分享</h3>
        <p>{{ errorText }}</p>
        <button type="button" class="share-btn is-primary" @click="router.push('/workspace')">返回工作台</button>
      </div>
      <div v-else-if="detail" class="share-layout" :class="{ 'has-preview': !!previewFile }">
        <div class="share-article">
          <section class="share-hero">
            <h1>{{ detail.share.title }}</h1>
            <div class="share-meta">
              <span>分享人：<strong>{{ detail.ownerNickName }}</strong></span>
              <span>·</span>
              <span>主脑：{{ detail.agentName }}</span>
              <span>·</span>
              <span>浏览 {{ detail.share.viewCount }} 次</span>
              <span v-if="detail.share.expireTime">· 有效期至 {{ detail.share.expireTime.slice(0, 16) }}</span>
            </div>
          </section>

          <section v-if="detail.files?.length" class="share-files-bar">
            <div class="share-files-label">关联文件与交付物（{{ detail.files.length }}）</div>
            <div class="share-files-chips">
              <button
                v-for="file in detail.files"
                :key="file.id"
                type="button"
                class="share-file-chip"
                :class="{ active: previewFile && String(previewFile.id) === String(file.id) }"
                @click="previewFile = file"
              >
                <WorkspaceIcon name="file" :size="14" />
                <span>{{ file.fileName }}</span>
                <small>{{ formatFileSize(file.fileSize) }}</small>
              </button>
            </div>
          </section>

          <div class="share-messages">
            <article
              v-for="msg in detail.messages"
              :key="msg.id"
              class="share-msg"
              :class="msg.role.toUpperCase() === 'USER' ? 'is-user' : 'is-assistant'"
            >
              <div class="share-msg-head">
                <span class="share-role-dot">{{ msg.role.toUpperCase() === 'USER' ? '提问' : 'AI 回答' }}</span>
                <time v-if="msg.createTime">{{ msg.createTime }}</time>
              </div>
              <div v-if="msg.role.toUpperCase() === 'USER'" class="share-user-text">{{ msg.content }}</div>
              <MessageContent
                v-else
                :content="msg.content"
                :files="detail.files"
                :file-downloader="sharedDownloader"
                @preview="previewFile = $event"
              />
            </article>
          </div>
        </div>

        <aside v-if="previewFile" class="share-preview-pane">
          <div class="share-preview-close-bar">
            <span>在线预览</span>
            <button type="button" class="share-btn" @click="previewFile = undefined">关闭预览</button>
          </div>
          <FilePreview
            :file="previewFile"
            readonly
            :downloader="sharedDownloader"
            :pdf-previewer="sharedPdfPreviewer"
          />
        </aside>
      </div>
    </main>
  </div>
</template>

<style scoped>
.share-page {
  min-height: 100vh;
  background: #f8fafc;
  color: #0f172a;
  display: flex;
  flex-direction: column;
}
.share-topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  height: 58px;
  padding: 0 24px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(8px);
  border-bottom: 1px solid #e5e7eb;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}
.share-topbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
}
.share-brand-pill {
  padding: 2px 8px;
  border-radius: 6px;
  background: #e11d48;
  color: #fff;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.04em;
}
.share-topbar-left strong {
  font-size: 15px;
  font-weight: 700;
}
.share-readonly-badge {
  padding: 2px 8px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 11.5px;
  font-weight: 600;
}
.share-topbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.share-btn {
  height: 34px;
  padding: 0 12px;
  border-radius: 8px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
  font-size: 12.5px;
  font-weight: 500;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  transition: all 0.15s ease;
}
.share-btn:hover {
  border-color: #cbd5e1;
  color: #0f172a;
}
.share-btn.is-primary {
  background: #0f172a;
  border-color: #0f172a;
  color: #fff;
}
.share-btn.is-primary:hover {
  background: #1e293b;
}
.share-main {
  flex: 1;
  padding: 24px;
  max-width: 1440px;
  width: 100%;
  margin: 0 auto;
}
.share-state-card {
  max-width: 480px;
  margin: 72px auto;
  padding: 36px 28px;
  text-align: center;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  color: #475569;
}
.share-state-card.is-error h3 {
  margin: 0 0 8px;
  color: #0f172a;
}
.share-state-card.is-error p {
  margin: 0 0 18px;
  color: #64748b;
  font-size: 13.5px;
}
.share-layout {
  display: grid;
  grid-template-columns: minmax(0, 880px);
  justify-content: center;
  gap: 20px;
}
.share-layout.has-preview {
  grid-template-columns: minmax(0, 1fr) minmax(380px, 520px);
}
.share-article {
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  padding: 28px 32px;
  box-shadow: 0 4px 20px rgba(15, 23, 42, 0.04);
}
.share-hero {
  padding-bottom: 18px;
  border-bottom: 1px solid #f1f5f9;
  margin-bottom: 20px;
}
.share-hero h1 {
  margin: 0 0 10px;
  font-size: 22px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.4;
}
.share-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12.5px;
  color: #64748b;
}
.share-files-bar {
  margin-bottom: 22px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
}
.share-files-label {
  font-size: 12px;
  font-weight: 600;
  color: #475569;
  margin-bottom: 10px;
}
.share-files-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.share-file-chip {
  padding: 6px 11px;
  border-radius: 8px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
  font-size: 12.5px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;
}
.share-file-chip small {
  color: #94a3b8;
  font-size: 11px;
}
.share-file-chip.active,
.share-file-chip:hover {
  border-color: #3b82f6;
  color: #1d4ed8;
  background: #eff6ff;
}
.share-messages {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.share-msg {
  padding: 16px 20px;
  border-radius: 12px;
}
.share-msg.is-user {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
}
.share-msg.is-assistant {
  background: #ffffff;
  border: 1px solid #f1f5f9;
}
.share-msg-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  font-size: 12px;
  color: #94a3b8;
}
.share-role-dot {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.share-msg.is-user .share-role-dot {
  background: #e0e7ff;
  color: #3730a3;
}
.share-msg.is-assistant .share-role-dot {
  background: #ecfdf5;
  color: #047857;
}
.share-user-text {
  white-space: pre-wrap;
  line-height: 1.7;
  font-size: 14px;
  color: #0f172a;
}
.share-preview-pane {
  position: sticky;
  top: 78px;
  height: calc(100vh - 104px);
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.share-preview-close-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 10px;
  margin-bottom: 10px;
  border-bottom: 1px solid #f1f5f9;
  font-size: 13px;
  font-weight: 600;
}
.share-preview-pane :deep(.dsh-file-preview) {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.share-preview-pane :deep(.dsh-preview-seat),
.share-preview-pane :deep(.dsh-preview-content) {
  flex: 1;
  min-height: 0;
  overflow: auto;
}
</style>
