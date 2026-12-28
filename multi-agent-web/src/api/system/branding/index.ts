import request from '@/utils/request';

export interface BrandingConfig {
  siteName: string;
  shortName: string;
  subtitle: string;
  logoUrl: string;
  hasCustomLogo: boolean;
  logoVersion: string;
}

export interface BrandingForm {
  siteName: string;
  shortName: string;
  subtitle: string;
}

/** 获取公开品牌配置（登录页/注册页/首屏免登录读取） */
export function getPublicBranding() {
  return request<BrandingConfig>({
    url: '/system/branding/public',
    method: 'get',
    headers: {
      isToken: false,
      repeatSubmit: false
    }
  });
}

/** 保存项目名称、简称与副标语 */
export function updateBranding(data: BrandingForm) {
  return request<BrandingConfig>({
    url: '/system/branding',
    method: 'put',
    data
  });
}

/** 上传裁剪后的自定义 Logo */
export function uploadBrandLogo(file: Blob, fileName = 'logo.png') {
  const formData = new FormData();
  formData.append('file', file, fileName);
  return request<BrandingConfig>({
    url: '/system/branding/logo',
    method: 'post',
    data: formData,
    headers: {
      'Content-Type': 'multipart/form-data',
      repeatSubmit: false
    }
  });
}

/** 恢复默认 Logo（保留名称配置） */
export function resetBrandLogo() {
  return request<BrandingConfig>({
    url: '/system/branding/logo',
    method: 'delete'
  });
}

/** 一键恢复全部默认品牌配置 */
export function resetBranding() {
  return request<BrandingConfig>({
    url: '/system/branding/reset',
    method: 'post'
  });
}
