<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, onMounted, ref } from 'vue';
import type { Id } from '@/api/multiAgent/types';
import {
  createSessionShare,
  listSessionShares,
  revokeSessionShare,
  type SessionShareRecord
} from '@/api/multiAgent/share';
import { copyTextToClipboard } from '../browserCompat';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = defineProps<{
  sessionId: Id;
  sessionTitle: string;
}>();
const emit = defineEmits<{ close: [] }>();

const expireDays = ref<number>(7);
const shareTitle = ref(props.sessionTitle || 'AI 工作台对话分享');
const creating = ref(false);
const loading = ref(false);
const shares = ref<SessionShareRecord[]>([]);
const latestLink = ref('');

const expireOptions = [
  { label: '7 天有效', value: 7 },
  { label: '30 天有效', value: 30 },
  { label: '长期有效', value: 0 }
];

const activeShares = computed(() => shares.value.filter(item => !item.revoked));

function buildShareUrl(token: string): string {
  return `${window.location.origin}/share/${token}`;
}

async function fetchShares() {
  loading.value = true;
  try {
    const { data } = await listSessionShares(props.sessionId);
    shares.value = data || [];
  } catch {
    shares.value = [];
  } finally {
    loading.value = false;
  }
}

async function handleCreate() {
  creating.value = true;
  try {
    const { data } = await createSessionShare(props.sessionId, {
      expireDays: expireDays.value,
      title: shareTitle.value.trim() || props.sessionTitle
    });
    if (data) {
      latestLink.value = buildShareUrl(data.shareToken);
      shares.value = [data, ...shares.value];
      try {
        await copyTextToClipboard(latestLink.value);
        ElMessage.success('分享链接已生成并复制到剪贴板');
      } catch {
        ElMessage.success('分享链接已生成');
      }
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '生成分享链接失败');
  } finally {
    creating.value = false;
  }
}

async function copyShareLink(token: string) {
  try {
    await copyTextToClipboard(buildShareUrl(token));
    ElMessage.success('已复制企业内只读分享链接');
  } catch {
    ElMessage.error('复制失败，请手动选中链接复制');
  }
}

async function handleRevoke(record: SessionShareRecord) {
  try {
    await revokeSessionShare(record.id);
    record.revoked = true;
    ElMessage.success('已撤销该分享链接');
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '撤销失败');
  }
}

onMounted(() => void fetchShares());
</script>

<template>
  <div class="dsh-modal-backdrop" @click.self="emit('close')">
    <div class="dsh-share-modal" role="dialog" aria-modal="true" aria-label="企业内只读分享">
      <header class="dsh-share-head">
        <div>
          <h3>企业内只读分享</h3>
          <p>仅企业已登录员工可只读查看对话与交付文件，支持随时撤销</p>
        </div>
        <button type="button" class="dsh-icon-button" aria-label="关闭弹窗" @click="emit('close')">
          <WorkspaceIcon name="close" :size="16" />
        </button>
      </header>

      <div class="dsh-share-body">
        <div class="dsh-share-field">
          <label>分享标题</label>
          <input v-model="shareTitle" type="text" maxlength="120" placeholder="输入分享标题" />
        </div>

        <div class="dsh-share-field">
          <label>链接有效期</label>
          <div class="dsh-share-expire-row">
            <button
              v-for="opt in expireOptions"
              :key="opt.value"
              type="button"
              class="dsh-share-chip"
              :class="{ active: expireDays === opt.value }"
              @click="expireDays = opt.value"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="dsh-share-create-row">
          <button type="button" class="dsh-share-primary" :disabled="creating" @click="handleCreate">
            <WorkspaceIcon name="share" :size="15" />
            <span>{{ creating ? '生成中…' : '生成并复制只读链接' }}</span>
          </button>
        </div>

        <div v-if="latestLink" class="dsh-share-latest">
          <input :value="latestLink" readonly />
          <button type="button" @click="copyShareLink(latestLink.split('/').pop() || '')">复制</button>
        </div>

        <div class="dsh-share-list-section">
          <div class="dsh-share-list-title">
            <span>有效分享记录（{{ activeShares.length }}）</span>
          </div>
          <div v-if="loading" class="dsh-share-empty">加载分享记录…</div>
          <div v-else-if="!shares.length" class="dsh-share-empty">暂无历史分享记录</div>
          <ul v-else class="dsh-share-list">
            <li v-for="item in shares" :key="item.id" :class="{ 'is-inactive': item.revoked || item.expired }">
              <div class="dsh-share-item-info">
                <strong>{{ item.title }}</strong>
                <div class="dsh-share-item-meta">
                  <span>访问 {{ item.viewCount }} 次</span>
                  <span>·</span>
                  <span>{{ item.expireTime ? `有效期至 ${item.expireTime.slice(0, 16)}` : '长期有效' }}</span>
                  <span v-if="item.revoked" class="dsh-share-tag is-revoked">已撤销</span>
                  <span v-else-if="item.expired" class="dsh-share-tag is-expired">已过期</span>
                  <span v-else class="dsh-share-tag is-active">有效</span>
                </div>
              </div>
              <div class="dsh-share-item-actions">
                <button
                  v-if="!item.revoked && !item.expired"
                  type="button"
                  @click="copyShareLink(item.shareToken)"
                >
                  复制链接
                </button>
                <button
                  v-if="!item.revoked"
                  type="button"
                  class="is-danger"
                  @click="handleRevoke(item)"
                >
                  撤销
                </button>
              </div>
            </li>
          </ul>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.dsh-modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 2200;
  background: rgba(15, 23, 42, 0.42);
  backdrop-filter: blur(2px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}
.dsh-share-modal {
  width: 100%;
  max-width: 540px;
  background: #ffffff;
  border-radius: 16px;
  border: 1px solid #e5e7eb;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.18);
  overflow: hidden;
  color: #1e293b;
}
.dsh-share-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 20px 22px 14px;
  border-bottom: 1px solid #f1f5f9;
}
.dsh-share-head h3 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: #0f172a;
}
.dsh-share-head p {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: #64748b;
}
.dsh-share-body {
  padding: 18px 22px 22px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.dsh-share-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dsh-share-field label {
  font-size: 12.5px;
  font-weight: 600;
  color: #334155;
}
.dsh-share-field input {
  width: 100%;
  height: 38px;
  padding: 0 12px;
  border-radius: 9px;
  border: 1px solid #dbe2ea;
  font-size: 13.5px;
  color: #0f172a;
  outline: none;
  transition: border-color 0.15s ease;
}
.dsh-share-field input:focus {
  border-color: #2563eb;
}
.dsh-share-expire-row {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.dsh-share-chip {
  height: 36px;
  border-radius: 9px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
  color: #475569;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
}
.dsh-share-chip:hover {
  border-color: #cbd5e1;
  color: #0f172a;
}
.dsh-share-chip.active {
  background: #eff6ff;
  border-color: #3b82f6;
  color: #1d4ed8;
  font-weight: 600;
}
.dsh-share-primary {
  width: 100%;
  height: 40px;
  border-radius: 10px;
  border: none;
  background: #0f172a;
  color: #ffffff;
  font-size: 13.5px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  cursor: pointer;
  transition: background 0.15s ease;
}
.dsh-share-primary:hover:not(:disabled) {
  background: #1e293b;
}
.dsh-share-primary:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.dsh-share-latest {
  display: flex;
  gap: 8px;
  padding: 8px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #dbeafe;
}
.dsh-share-latest input {
  flex: 1;
  min-width: 0;
  border: none;
  background: transparent;
  font-size: 12.5px;
  color: #1d4ed8;
  outline: none;
}
.dsh-share-latest button {
  padding: 5px 12px;
  border-radius: 7px;
  border: 1px solid #bfdbfe;
  background: #ffffff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.dsh-share-list-section {
  border-top: 1px solid #f1f5f9;
  padding-top: 14px;
}
.dsh-share-list-title {
  font-size: 12.5px;
  font-weight: 600;
  color: #475569;
  margin-bottom: 10px;
}
.dsh-share-empty {
  padding: 16px 0;
  text-align: center;
  font-size: 12.5px;
  color: #94a3b8;
}
.dsh-share-list {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 220px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.dsh-share-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid #eef2f7;
  background: #fbfcfd;
}
.dsh-share-list li.is-inactive {
  opacity: 0.65;
}
.dsh-share-item-info {
  min-width: 0;
  flex: 1;
}
.dsh-share-item-info strong {
  display: block;
  font-size: 13px;
  color: #0f172a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dsh-share-item-meta {
  margin-top: 3px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 11.5px;
  color: #64748b;
}
.dsh-share-tag {
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.dsh-share-tag.is-active {
  background: #ecfdf5;
  color: #047857;
}
.dsh-share-tag.is-revoked {
  background: #f1f5f9;
  color: #64748b;
}
.dsh-share-tag.is-expired {
  background: #fef2f2;
  color: #dc2626;
}
.dsh-share-item-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.dsh-share-item-actions button {
  padding: 4px 10px;
  border-radius: 7px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
  font-size: 12px;
  cursor: pointer;
}
.dsh-share-item-actions button:hover {
  border-color: #cbd5e1;
  color: #0f172a;
}
.dsh-share-item-actions button.is-danger {
  color: #dc2626;
  border-color: #fecaca;
}
.dsh-share-item-actions button.is-danger:hover {
  background: #fef2f2;
}
</style>
