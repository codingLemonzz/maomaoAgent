<script setup lang="ts">
import maoMaoLogo from '@/assets/multiAgent/maomao-logo.png';
withDefaults(defineProps<{ size?: number }>(), { size: 22 });
</script>
<template>
  <span class="dsh-brand-mark" :style="{ height: `${size}px`, width: `${size}px` }">
    <img :src="maoMaoLogo" alt="MaoMaoAgent" />
  </span>
</template>
