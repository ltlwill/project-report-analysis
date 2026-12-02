<script setup lang="ts">
withDefaults(
  defineProps<{
    label: string
    value: string
    foot?: string
    footWrap?: boolean
    tone?: 'default' | 'ok' | 'bad' | 'warn' | 'info' | 'violet'
  }>(),
  {
    foot: '',
    footWrap: false,
    tone: 'default',
  },
)
</script>

<template>
  <div class="kpi-card">
    <div class="kpi-label">{{ label }}</div>
    <div class="kpi-value" :class="tone">{{ value }}</div>
    <div class="kpi-foot" :class="{ wrap: footWrap }">{{ foot || '&nbsp;' }}</div>
  </div>
</template>

<style scoped>
.kpi-card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 12px;
  box-shadow: var(--shadow);
  padding: 16px 18px;
  min-width: 0;
}

.kpi-label {
  font-size: 12px;
  color: var(--muted);
  display: flex;
  align-items: center;
  gap: 6px;
}

.kpi-value {
  font-size: 26px;
  font-weight: 650;
  letter-spacing: 0.3px;
  margin-top: 6px;
  font-variant-numeric: tabular-nums;
}

.kpi-value.ok {
  color: var(--ok);
}

.kpi-value.bad {
  color: var(--bad);
}

.kpi-value.warn {
  color: var(--warn);
}

.kpi-value.info {
  color: var(--accent);
}

.kpi-value.violet {
  color: #7c5cd6;
}

.kpi-foot {
  font-size: 12px;
  color: var(--muted);
  margin-top: 2px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kpi-foot.wrap {
  white-space: normal;
  overflow: visible;
  text-overflow: clip;
  line-height: 1.45;
}
</style>
