<script setup lang="ts">
import { addToSlip, state } from '../store'
import { formatPrice } from '../lib/odds'

function startTime(iso: string) {
  return new Date(iso).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
}
</script>

<template>
  <div class="card">
    <h2>Live odds</h2>
    <p v-if="state.markets.length === 0" class="muted">Loading markets…</p>
    <div v-for="m in state.markets" :key="m.id" class="market" :data-testid="`market-${m.id}`">
      <div class="market-head">
        <span class="sport">{{ m.sport }}</span>
        <span class="name">{{ m.name }}</span>
        <span v-if="m.status === 'SETTLED'" class="pill settled" data-testid="market-settled">Settled</span>
        <span v-else class="muted">{{ startTime(m.startsAt) }}</span>
      </div>
      <div class="selections">
        <button
          v-for="s in m.selections"
          :key="s.id"
          class="price"
          :class="[
            state.flashes[s.id],
            { selected: state.slip?.selectionId === s.id, winner: m.winningSelectionId === s.id },
          ]"
          :disabled="m.status !== 'OPEN'"
          :data-testid="`price-${s.id}`"
          @click="addToSlip(m, s.id)"
        >
          <span class="sel-name">{{ s.name }}</span>
          <span class="sel-price" :data-testid="`price-value-${s.id}`">
            {{ formatPrice(s.price) }}
            <span v-if="state.flashes[s.id] === 'up'" class="arrow">▲</span>
            <span v-else-if="state.flashes[s.id] === 'down'" class="arrow">▼</span>
          </span>
        </button>
      </div>
    </div>
  </div>
</template>
