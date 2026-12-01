<script setup lang="ts">
import { reactive, ref } from 'vue'
import { api } from '../api'
import { state, toast } from '../store'

const open = ref(false)
const winners = reactive<Record<string, string>>({})

async function nudge(selectionId: string, current: number, factor: number) {
  try {
    await api.setPrice(selectionId, Math.max(1.02, Math.round(current * factor * 100) / 100))
  } catch (e) {
    toast('error', (e as Error).message)
  }
}

async function settle(marketId: string) {
  const winner = winners[marketId]
  if (!winner) return
  try {
    await api.settle(marketId, winner)
    toast('info', 'Result sent; bets settle as the events flow through')
  } catch (e) {
    toast('error', (e as Error).message)
  }
}
</script>

<template>
  <div class="card admin">
    <button class="link" data-testid="admin-toggle" @click="open = !open">
      {{ open ? '▾' : '▸' }} Trader console (demo controls)
    </button>
    <div v-if="open" class="admin-body">
      <p class="muted">
        Move prices by hand or record a result. In a real system these come from a trading feed and a results feed.
      </p>
      <div v-for="m in state.markets" :key="m.id" class="admin-market">
        <div class="name">{{ m.name }}</div>
        <div class="admin-row">
          <span v-for="s in m.selections" :key="s.id" class="nudge">
            {{ s.name }}
            <button :disabled="m.status !== 'OPEN'" :data-testid="`nudge-down-${s.id}`" @click="nudge(s.id, s.price, 0.9)">−</button>
            <button :disabled="m.status !== 'OPEN'" :data-testid="`nudge-up-${s.id}`" @click="nudge(s.id, s.price, 1.1)">+</button>
          </span>
        </div>
        <div v-if="m.status === 'OPEN'" class="admin-row">
          <select v-model="winners[m.id]" :data-testid="`winner-select-${m.id}`">
            <option disabled value="">Winner…</option>
            <option v-for="s in m.selections" :key="s.id" :value="s.id">{{ s.name }}</option>
          </select>
          <button :disabled="!winners[m.id]" :data-testid="`settle-${m.id}`" @click="settle(m.id)">Settle market</button>
        </div>
      </div>
    </div>
  </div>
</template>
