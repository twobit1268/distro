<script setup lang="ts">
import { state } from '../store'
</script>

<template>
  <div class="toasts" aria-live="polite">
    <div v-for="t in state.toasts" :key="t.id" class="toast" :class="t.kind" data-testid="toast">{{ t.text }}</div>
  </div>
</template>
