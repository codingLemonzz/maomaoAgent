<script setup lang="ts">
import { useBrandStore } from '@/store/modules/branding';

withDefaults(defineProps<{ size?: number }>(), { size: 22 });
const brandStore = useBrandStore();
</script>
<template>
  <span class="dsh-brand-mark" :style="{ height: `${size}px`, width: `${size}px` }">
    <img :src="brandStore.logoSrc" :alt="brandStore.shortName" />
  </span>
</template>
