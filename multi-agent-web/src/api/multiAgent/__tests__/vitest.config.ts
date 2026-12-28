import vue from '@vitejs/plugin-vue';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vitest/config';

// 传输与工作台组件测试；不加载应用自动导入和真实后端。
export default defineConfig({
  plugins: [vue()],
  resolve: { alias: { '@': fileURLToPath(new URL('../../../', import.meta.url)) } },
  test: { environment: 'node', include: ['src/api/multiAgent/__tests__/*.test.ts'] }
});
