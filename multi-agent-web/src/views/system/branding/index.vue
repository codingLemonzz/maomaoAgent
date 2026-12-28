<template>
  <div class="branding-page">
    <div class="branding-header">
      <div>
        <h2>品牌与外观</h2>
        <p>一键自定义系统 Logo 与项目名称，保存后全站侧边栏、登录页、工作台及浏览器页签实时生效。</p>
      </div>
      <div class="branding-header-actions">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button v-hasPermi="['system:branding:edit']" plain type="danger" :loading="resetting" @click="handleResetAll">
          一键恢复默认
        </el-button>
      </div>
    </div>

    <div class="branding-grid">
      <!-- 左侧编辑区 -->
      <el-card shadow="never" class="branding-card">
        <template #header>
          <div class="card-title">
            <span>基础品牌配置</span>
            <el-tag size="small" :type="brandStore.hasCustomLogo ? 'success' : 'info'" effect="light">
              {{ brandStore.hasCustomLogo ? '已使用自定义 Logo' : '使用默认 Logo' }}
            </el-tag>
          </div>
        </template>

        <div class="logo-editor">
          <div class="logo-thumb-wrap">
            <img :src="brandStore.logoSrc" :alt="form.shortName || brandStore.shortName" class="logo-thumb" />
          </div>
          <div class="logo-editor-body">
            <div class="logo-editor-title">系统 Logo</div>
            <p class="logo-editor-hint">
              支持 PNG / JPG / WebP，单文件不超过 2 MB。点击上传后可手动拖拽选框、缩放并旋转裁剪为 1:1 图标。
            </p>
            <div class="logo-editor-actions">
              <el-button v-hasPermi="['system:branding:edit']" type="primary" @click="openCropper()">
                <el-icon class="el-icon--left"><Crop /></el-icon>
                上传并裁剪 Logo
              </el-button>
              <el-button
                v-if="brandStore.hasCustomLogo"
                v-hasPermi="['system:branding:edit']"
                :loading="logoResetting"
                @click="handleResetLogo"
              >
                恢复默认 Logo
              </el-button>
            </div>
          </div>
        </div>

        <el-divider />

        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" :disabled="saving">
          <el-form-item label="项目名称（全称）" prop="siteName">
            <el-input
              v-model="form.siteName"
              maxlength="40"
              show-word-limit
              placeholder="例如：MaoMaoAgent 智能工作台"
            />
            <div class="field-hint">显示在浏览器标题栏、登录/注册页、侧边栏顶部、运营大盘与导出报告中。</div>
          </el-form-item>

          <el-form-item label="项目简称 / 角标名" prop="shortName">
            <el-input v-model="form.shortName" maxlength="24" show-word-limit placeholder="例如：MaoMaoAgent" />
            <div class="field-hint">用于只读分享页角标与图片替代文字。</div>
          </el-form-item>

          <el-form-item label="英文副标语（可选）" prop="subtitle">
            <el-input
              v-model="form.subtitle"
              maxlength="60"
              show-word-limit
              clearable
              placeholder="例如：MAOMAO AI WORKSPACE（留空则隐藏）"
            />
            <div class="field-hint">显示在登录页、注册页和运营大盘标题上方的小字标语。</div>
          </el-form-item>

          <div class="form-footer">
            <el-button v-hasPermi="['system:branding:edit']" type="primary" :loading="saving" @click="handleSave">
              保存配置
            </el-button>
            <el-button :disabled="saving" @click="syncFormFromStore">撤销未保存修改</el-button>
          </div>
        </el-form>
      </el-card>

      <!-- 右侧所见即所得实时预览区 -->
      <el-card shadow="never" class="branding-card">
        <template #header>
          <div class="card-title">
            <span>实时效果预览</span>
            <span class="card-subtitle">编辑文字或上传 Logo 后即时联动</span>
          </div>
        </template>

        <div class="preview-stack">
          <!-- 1. 浏览器标签页预览 -->
          <div class="preview-block">
            <div class="preview-label">浏览器标签页</div>
            <div class="preview-browser-bar">
              <div class="preview-tab">
                <img :src="brandStore.logoSrc" class="preview-favicon" alt="" />
                <span>{{ previewSiteName }}</span>
              </div>
            </div>
          </div>

          <!-- 2. 后台侧边栏预览 -->
          <div class="preview-block">
            <div class="preview-label">管理后台白色侧边栏</div>
            <div class="preview-sidebar">
              <div class="preview-sidebar-brand">
                <img :src="brandStore.logoSrc" class="preview-sidebar-logo" alt="" />
                <span>{{ previewSiteName }}</span>
              </div>
              <div class="preview-sidebar-item is-active">首页</div>
              <div class="preview-sidebar-item">多Agent管理</div>
              <div class="preview-sidebar-item">会话与数据</div>
            </div>
          </div>

          <!-- 3. 登录页 & 工作台预览 -->
          <div class="preview-block">
            <div class="preview-label">登录页与 AI 工作台抬头</div>
            <div class="preview-auth">
              <div class="preview-auth-brand">
                <img :src="brandStore.logoSrc" class="preview-auth-logo" alt="" />
                <span>{{ previewSiteName }}</span>
                <span class="preview-pill">{{ previewShortName }}</span>
              </div>
              <div v-if="previewSubtitle" class="preview-eyebrow">{{ previewSubtitle }}</div>
              <div class="preview-auth-heading">登录 {{ previewSiteName }}</div>
            </div>
          </div>
        </div>
      </el-card>
    </div>

    <!-- 手动拖拽裁剪 Logo 弹窗 -->
    <el-dialog
      v-model="cropOpen"
      title="上传并手动裁剪 Logo"
      width="780px"
      append-to-body
      destroy-on-close
      @opened="cropVisible = true"
      @closed="handleCropClosed"
    >
      <div class="cropper-layout">
        <div class="cropper-stage">
          <vue-cropper
            v-if="cropVisible"
            ref="cropperRef"
            :img="cropState.img"
            :info="true"
            :auto-crop="true"
            :auto-crop-width="240"
            :auto-crop-height="240"
            :fixed="true"
            :fixed-number="[1, 1]"
            :fixed-box="false"
            :can-move="true"
            :can-move-box="true"
            :center-box="true"
            :full="false"
            output-type="png"
            @real-time="handleRealTime"
          />
        </div>

        <div class="cropper-side">
          <div class="crop-preview-title">实时裁剪预览（1:1）</div>
          <div class="crop-preview-card">
            <div class="crop-preview-box is-lg">
              <div class="crop-preview-inner" :style="previewLgStyle">
                <img v-if="cropState.previews.url" :src="cropState.previews.url" :style="cropState.previews.img" alt="" />
              </div>
            </div>
            <span class="crop-preview-caption">侧边栏 / 登录页（64×64）</span>
          </div>

          <div class="crop-preview-card">
            <div class="crop-preview-box is-sm">
              <div class="crop-preview-inner" :style="previewSmStyle">
                <img v-if="cropState.previews.url" :src="cropState.previews.url" :style="cropState.previews.img" alt="" />
              </div>
            </div>
            <span class="crop-preview-caption">浏览器页签 / 工作台（28×28）</span>
          </div>

          <p class="crop-tip">拖拽图片可平移，拖动裁剪框四角可自由缩放选区，滚轮或下方按钮可微调倍率与旋转角度。</p>
        </div>
      </div>

      <div class="cropper-toolbar">
        <div class="cropper-tools-left">
          <el-upload
            action="#"
            accept="image/png,image/jpeg,image/webp"
            :http-request="noopUpload"
            :show-file-list="false"
            :before-upload="beforeSelectFile"
          >
            <el-button type="primary" plain>
              <el-icon class="el-icon--left"><Upload /></el-icon>
              选择图片
            </el-button>
          </el-upload>
          <el-button-group>
            <el-button title="放大" @click="changeScale(1)">
              <el-icon><Plus /></el-icon>
            </el-button>
            <el-button title="缩小" @click="changeScale(-1)">
              <el-icon><Minus /></el-icon>
            </el-button>
            <el-button title="向左旋转 90°" @click="rotateLeft">
              <el-icon><RefreshLeft /></el-icon>
            </el-button>
            <el-button title="向右旋转 90°" @click="rotateRight">
              <el-icon><RefreshRight /></el-icon>
            </el-button>
          </el-button-group>
        </div>

        <div class="cropper-tools-right">
          <el-button @click="cropOpen = false">取消</el-button>
          <el-button type="primary" :loading="uploadingLogo" @click="confirmCropAndUpload">确认裁剪并上传</el-button>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import 'vue-cropper/dist/index.css';
import type { FormInstance, FormRules, UploadRawFile } from 'element-plus';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Crop, Minus, Plus, RefreshLeft, RefreshRight, Upload } from '@element-plus/icons-vue';
import { computed, onMounted, reactive, ref } from 'vue';
import { VueCropper } from 'vue-cropper';
import {
  resetBrandLogo,
  resetBranding,
  updateBranding,
  uploadBrandLogo,
  type BrandingForm
} from '@/api/system/branding';
import { useBrandStore } from '@/store/modules/branding';
import { useDynamicTitle } from '@/utils/dynamicTitle';

defineOptions({ name: 'SystemBranding' });

const MAX_SELECT_BYTES = 8 * 1024 * 1024;
const MAX_UPLOAD_BYTES = 2 * 1024 * 1024;

const brandStore = useBrandStore();
const formRef = ref<FormInstance>();
const loading = ref(false);
const saving = ref(false);
const logoResetting = ref(false);
const resetting = ref(false);

const form = reactive<BrandingForm>({
  siteName: brandStore.siteName,
  shortName: brandStore.shortName,
  subtitle: brandStore.subtitle
});

const rules: FormRules = {
  siteName: [
    { required: true, whitespace: true, message: '请输入项目名称', trigger: 'blur' },
    { max: 40, message: '项目名称不能超过 40 个字符', trigger: 'blur' }
  ],
  shortName: [
    { required: true, whitespace: true, message: '请输入项目简称', trigger: 'blur' },
    { max: 24, message: '项目简称不能超过 24 个字符', trigger: 'blur' }
  ],
  subtitle: [{ max: 60, message: '副标语不能超过 60 个字符', trigger: 'blur' }]
};

const previewSiteName = computed(() => form.siteName.trim() || brandStore.siteName);
const previewShortName = computed(() => form.shortName.trim() || brandStore.shortName);
const previewSubtitle = computed(() => form.subtitle.trim());

function syncFormFromStore() {
  form.siteName = brandStore.siteName;
  form.shortName = brandStore.shortName;
  form.subtitle = brandStore.subtitle;
}

async function reload() {
  loading.value = true;
  try {
    await brandStore.loadPublicBranding(true);
    syncFormFromStore();
  } finally {
    loading.value = false;
  }
}

async function handleSave() {
  await formRef.value?.validate();
  saving.value = true;
  try {
    const res = await updateBranding({
      siteName: form.siteName.trim(),
      shortName: form.shortName.trim(),
      subtitle: form.subtitle.trim()
    });
    if (res.data) {
      brandStore.applyBranding(res.data);
      syncFormFromStore();
      useDynamicTitle();
    }
    ElMessage.success('品牌名称已更新并实时生效');
  } finally {
    saving.value = false;
  }
}

async function handleResetLogo() {
  await ElMessageBox.confirm('确定恢复为系统默认 Logo 吗？当前自定义项目名称将保留。', '恢复默认 Logo', {
    type: 'warning'
  });
  logoResetting.value = true;
  try {
    const res = await resetBrandLogo();
    if (res.data) {
      brandStore.applyBranding(res.data);
    }
    ElMessage.success('已恢复默认 Logo');
  } finally {
    logoResetting.value = false;
  }
}

async function handleResetAll() {
  await ElMessageBox.confirm('确定一键恢复默认 Logo 和默认项目名称吗？', '恢复默认品牌配置', {
    type: 'warning'
  });
  resetting.value = true;
  try {
    const res = await resetBranding();
    if (res.data) {
      brandStore.applyBranding(res.data);
      syncFormFromStore();
      useDynamicTitle();
    }
    ElMessage.success('已恢复全部默认品牌配置');
  } finally {
    resetting.value = false;
  }
}

// --- 手动拖拽裁剪逻辑 ---
const cropOpen = ref(false);
const cropVisible = ref(false);
const uploadingLogo = ref(false);
const cropperRef = ref<any>();
const cropState = reactive<{
  img: string;
  fileName: string;
  previews: { url?: string; w?: number; h?: number; img?: Record<string, string> };
}>({
  img: '',
  fileName: 'logo.png',
  previews: {}
});

function buildScaledPreviewStyle(targetPx: number) {
  const w = cropState.previews.w || 240;
  const h = cropState.previews.h || 240;
  const scale = targetPx / Math.max(w, h, 1);
  return {
    width: `${w}px`,
    height: `${h}px`,
    transform: `scale(${scale})`,
    transformOrigin: 'top left'
  };
}

const previewLgStyle = computed(() => buildScaledPreviewStyle(64));
const previewSmStyle = computed(() => buildScaledPreviewStyle(28));

function openCropper() {
  cropState.img = brandStore.logoSrc;
  cropState.fileName = 'logo.png';
  cropState.previews = {};
  cropOpen.value = true;
}

function handleCropClosed() {
  cropVisible.value = false;
  cropState.previews = {};
}

function noopUpload() {
  /* 由 beforeSelectFile 本地读取为 DataURL 进入裁剪器 */
}

function beforeSelectFile(file: UploadRawFile) {
  const allowedTypes = ['image/png', 'image/jpeg', 'image/webp'];
  if (!allowedTypes.includes(file.type)) {
    ElMessage.error('仅支持 PNG、JPG、WebP 格式的图片文件');
    return false;
  }
  if (file.size > MAX_SELECT_BYTES) {
    ElMessage.error('原图大小不能超过 8 MB');
    return false;
  }
  const reader = new FileReader();
  reader.onload = () => {
    if (typeof reader.result === 'string') {
      cropState.img = reader.result;
      cropState.fileName = file.name.replace(/\.[^.]+$/, '') + '.png';
    }
  };
  reader.readAsDataURL(file);
  return false;
}

function handleRealTime(data: any) {
  cropState.previews = data || {};
}

function changeScale(delta: number) {
  cropperRef.value?.changeScale(delta);
}

function rotateLeft() {
  cropperRef.value?.rotateLeft();
}

function rotateRight() {
  cropperRef.value?.rotateRight();
}

/** 将裁剪后的图像缩放至 256×256 PNG，兼顾清晰度与 2MB 体积上限。 */
function resizeBlobToSquarePng(blob: Blob, size = 256): Promise<Blob> {
  return new Promise((resolve, reject) => {
    const objectUrl = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      try {
        const canvas = document.createElement('canvas');
        canvas.width = size;
        canvas.height = size;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          URL.revokeObjectURL(objectUrl);
          resolve(blob);
          return;
        }
        ctx.clearRect(0, 0, size, size);
        ctx.drawImage(img, 0, 0, size, size);
        canvas.toBlob(
          out => {
            URL.revokeObjectURL(objectUrl);
            resolve(out || blob);
          },
          'image/png',
          0.95
        );
      } catch (err) {
        URL.revokeObjectURL(objectUrl);
        reject(err);
      }
    };
    img.onerror = () => {
      URL.revokeObjectURL(objectUrl);
      resolve(blob);
    };
    img.src = objectUrl;
  });
}

function confirmCropAndUpload() {
  if (!cropperRef.value) return;
  uploadingLogo.value = true;
  cropperRef.value.getCropBlob(async (rawBlob: Blob | null) => {
    try {
      if (!rawBlob || rawBlob.size === 0) {
        ElMessage.error('请先选择有效的图片区域');
        return;
      }
      const finalBlob = await resizeBlobToSquarePng(rawBlob, 256);
      if (finalBlob.size > MAX_UPLOAD_BYTES) {
        ElMessage.error('裁剪后的图片仍超过 2 MB，请缩小裁剪区域后重试');
        return;
      }
      const res = await uploadBrandLogo(finalBlob, cropState.fileName || 'logo.png');
      if (res.data) {
        brandStore.applyBranding(res.data);
      }
      cropOpen.value = false;
      ElMessage.success('Logo 已裁剪上传并全站生效');
    } catch {
      /* 错误提示已由拦截器处理 */
    } finally {
      uploadingLogo.value = false;
    }
  });
}

onMounted(() => {
  void reload();
});
</script>

<style lang="scss" scoped>
.branding-page {
  padding: 20px 24px 32px;
  max-width: 1200px;
  margin: 0 auto;
}

.branding-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;

  h2 {
    margin: 0 0 6px;
    font-size: 20px;
    font-weight: 600;
    color: var(--app-text-title, #0f172a);
  }

  p {
    margin: 0;
    font-size: 13px;
    color: var(--app-text-muted, #64748b);
  }
}

.branding-header-actions {
  display: flex;
  gap: 10px;
  flex-shrink: 0;
}

.branding-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 0.85fr);
  gap: 20px;
  align-items: start;

  @media (max-width: 960px) {
    grid-template-columns: 1fr;
  }
}

.branding-card {
  border-radius: 14px;
  border: 1px solid #e5e7eb;
}

.card-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-weight: 600;
  font-size: 15px;
}

.card-subtitle {
  font-size: 12px;
  font-weight: 400;
  color: #64748b;
}

.logo-editor {
  display: flex;
  align-items: center;
  gap: 18px;
}

.logo-thumb-wrap {
  width: 84px;
  height: 84px;
  border-radius: 18px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  overflow: hidden;
  padding: 6px;
}

.logo-thumb {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: 12px;
}

.logo-editor-body {
  flex: 1;
  min-width: 0;
}

.logo-editor-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
  margin-bottom: 4px;
}

.logo-editor-hint {
  margin: 0 0 12px;
  font-size: 12.5px;
  line-height: 1.5;
  color: #64748b;
}

.logo-editor-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.field-hint {
  margin-top: 4px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.4;
}

.form-footer {
  margin-top: 20px;
  display: flex;
  gap: 10px;
}

/* 右侧实时预览 */
.preview-stack {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.preview-label {
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
  margin-bottom: 8px;
}

.preview-browser-bar {
  background: #eef2f7;
  padding: 8px 10px 0;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
}

.preview-tab {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  background: #ffffff;
  padding: 6px 14px;
  border-radius: 8px 8px 0 0;
  font-size: 12.5px;
  color: #1e293b;
  max-width: 100%;

  span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.preview-favicon {
  width: 16px;
  height: 16px;
  border-radius: 4px;
  object-fit: cover;
  flex-shrink: 0;
}

.preview-sidebar {
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  padding: 12px;
  width: 240px;
  max-width: 100%;
}

.preview-sidebar-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e5e7eb;
  margin-bottom: 10px;

  span {
    font-size: 13.5px;
    font-weight: 600;
    color: #0f172a;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.preview-sidebar-logo {
  width: 26px;
  height: 26px;
  border-radius: 7px;
  object-fit: cover;
  flex-shrink: 0;
}

.preview-sidebar-item {
  font-size: 12.5px;
  color: #475569;
  padding: 7px 12px;
  border-radius: 8px;
  margin-top: 2px;

  &.is-active {
    background: #eff6ff;
    color: #2563eb;
    font-weight: 600;
  }
}

.preview-auth {
  background: linear-gradient(135deg, #f8fafc 0%, #eff6ff 100%);
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  padding: 16px;
}

.preview-auth-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;

  span {
    font-size: 14px;
    font-weight: 600;
    color: #0f172a;
  }
}

.preview-auth-logo {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  object-fit: cover;
}

.preview-pill {
  margin-left: auto;
  font-size: 11px !important;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  background: #e0e7ff;
  color: #3730a3 !important;
}

.preview-eyebrow {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
  color: #3b82f6;
  margin-bottom: 4px;
}

.preview-auth-heading {
  font-size: 16px;
  font-weight: 700;
  color: #0f172a;
}

/* 裁剪弹窗 */
.cropper-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 220px;
  gap: 20px;
  align-items: start;

  @media (max-width: 720px) {
    grid-template-columns: 1fr;
  }
}

.cropper-stage {
  height: 360px;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
}

.cropper-side {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.crop-preview-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}

.crop-preview-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 14px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
}

.crop-preview-box {
  overflow: hidden;
  border: 1px solid #cbd5e1;
  background: #ffffff;

  &.is-lg {
    width: 64px;
    height: 64px;
    border-radius: 14px;
  }

  &.is-sm {
    width: 28px;
    height: 28px;
    border-radius: 7px;
  }
}

.crop-preview-inner {
  overflow: hidden;
}

.crop-preview-caption {
  font-size: 12px;
  color: #64748b;
}

.crop-tip {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: #64748b;
}

.cropper-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid #f1f5f9;
}

.cropper-tools-left,
.cropper-tools-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
</style>
