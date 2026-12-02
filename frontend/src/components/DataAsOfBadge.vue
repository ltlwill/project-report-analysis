<script setup lang="ts">
import { NTag } from 'naive-ui'

defineProps<{
  type: 'default' | 'success' | 'warning' | 'error'
  text: string
}>()
</script>

<template>
  <span class="badge-slot">
    <n-tag :type="type" size="small" round>{{ text }}</n-tag>
  </span>
</template>

<style scoped>
.badge-slot {
  display: inline-flex;
  /* min-width: 180px; */
  justify-content: center;
}
</style>
