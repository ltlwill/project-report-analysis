<script setup lang="ts">
withDefaults(
  defineProps<{
    title: string
    hint?: string
    height?: number
  }>(),
  {
    hint: '',
    height: 280,
  },
)
</script>

<template>
  <section class="panel">
    <header>
      <h2>{{ title }}</h2>
      <p v-if="hint">{{ hint }}</p>
    </header>
    <div class="panel-body" :style="{ height: height + 'px' }">
      <slot>
        <div class="panel-empty">等待数据接入</div>
      </slot>
    </div>
  </section>
</template>
