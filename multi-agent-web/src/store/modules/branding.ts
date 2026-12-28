import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { getPublicBranding, type BrandingConfig } from '@/api/system/branding';
import defaultLogo from '@/assets/logo/logo.png';

const STORAGE_KEY = 'maomao-brand-config';

export const DEFAULT_BRAND_SITE_NAME = import.meta.env.VITE_APP_TITLE || 'MaoMaoAgent 智能工作台';
export const DEFAULT_BRAND_SHORT_NAME = 'MaoMaoAgent';
export const DEFAULT_BRAND_SUBTITLE = 'MAOMAO AI WORKSPACE';

interface CachedBranding {
  siteName?: string;
  shortName?: string;
  subtitle?: string;
  logoUrl?: string;
  hasCustomLogo?: boolean;
  logoVersion?: string;
}

function readCachedBranding(): CachedBranding {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

function writeCachedBranding(data: CachedBranding) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(data));
  } catch {
    /* 忽略受限环境存储异常 */
  }
}

export function resolveBrandLogoUrl(rawUrl?: string): string {
  const url = (rawUrl || '').trim();
  if (!url) return defaultLogo;
  if (/^(https?:|data:|blob:)/i.test(url)) return url;
  const baseApi = (import.meta.env.VITE_APP_BASE_API || '').replace(/\/+$/, '');
  if (baseApi && url.startsWith(baseApi + '/')) return url;
  const normalized = url.startsWith('/') ? url : `/${url}`;
  return `${baseApi}${normalized}`;
}

export const useBrandStore = defineStore('branding', () => {
  const cached = readCachedBranding();
  const siteName = ref<string>(cached.siteName || DEFAULT_BRAND_SITE_NAME);
  const shortName = ref<string>(cached.shortName || DEFAULT_BRAND_SHORT_NAME);
  const subtitle = ref<string>(cached.subtitle ?? DEFAULT_BRAND_SUBTITLE);
  const logoUrl = ref<string>(cached.logoUrl || '');
  const hasCustomLogo = ref<boolean>(Boolean(cached.hasCustomLogo && cached.logoUrl));
  const logoVersion = ref<string>(cached.logoVersion || '');
  const loaded = ref<boolean>(false);

  const logoSrc = computed(() => (hasCustomLogo.value && logoUrl.value ? resolveBrandLogoUrl(logoUrl.value) : defaultLogo));

  const applyFavicon = () => {
    if (typeof document === 'undefined') return;
    const href = logoSrc.value;
    let link = document.querySelector<HTMLLinkElement>('link[rel~="icon"]');
    if (!link) {
      link = document.createElement('link');
      link.rel = 'icon';
      document.head?.appendChild(link);
    }
    link.href = href;
  };

  const applyBranding = (data?: Partial<BrandingConfig>) => {
    if (!data) return;
    if (typeof data.siteName === 'string' && data.siteName.trim()) {
      siteName.value = data.siteName.trim();
    }
    if (typeof data.shortName === 'string' && data.shortName.trim()) {
      shortName.value = data.shortName.trim();
    }
    if (typeof data.subtitle === 'string') {
      subtitle.value = data.subtitle.trim();
    }
    logoUrl.value = typeof data.logoUrl === 'string' ? data.logoUrl.trim() : '';
    hasCustomLogo.value = Boolean(data.hasCustomLogo && logoUrl.value);
    logoVersion.value = typeof data.logoVersion === 'string' ? data.logoVersion : '';

    writeCachedBranding({
      siteName: siteName.value,
      shortName: shortName.value,
      subtitle: subtitle.value,
      logoUrl: logoUrl.value,
      hasCustomLogo: hasCustomLogo.value,
      logoVersion: logoVersion.value
    });
    applyFavicon();
  };

  let inflight: Promise<void> | undefined;
  const loadPublicBranding = async (force = false) => {
    if (loaded.value && !force) return;
    if (inflight && !force) return inflight;
    inflight = getPublicBranding()
      .then(res => {
        if (res?.data) {
          applyBranding(res.data);
        }
        loaded.value = true;
      })
      .catch(() => {
        /* 公开接口不可用时静默回退默认品牌 */
      })
      .finally(() => {
        inflight = undefined;
      });
    return inflight;
  };

  return {
    siteName,
    shortName,
    subtitle,
    logoUrl,
    hasCustomLogo,
    logoVersion,
    logoSrc,
    loaded,
    defaultLogo,
    applyFavicon,
    applyBranding,
    loadPublicBranding
  };
});
