import { useBrandStore } from '@/store/modules/branding';
import { useSettingsStore } from '@/store/modules/settings';

/**
 * 动态修改标题
 */
export const useDynamicTitle = () => {
  const settingsStore = useSettingsStore();
  const brandStore = useBrandStore();
  const appTitle = brandStore.siteName;
  if (settingsStore.dynamicTitle && settingsStore.title) {
    document.title = settingsStore.title + ' - ' + appTitle;
  } else {
    document.title = appTitle;
  }
};
