<script setup lang="ts">
import { state } from '../store'
import { formatMoney, formatPrice } from '../lib/odds'

function selectionName(selectionId: string) {
  for (const m of state.markets) {
    const s = m.selections.find((x) => x.id === selectionId)
    if (s) return s.name
  }
  return selectionId
}
</script>

<template>
  <div class="card">
    <h2>My bets</h2>
    <p v-if="state.bets.length === 0" class="muted">No bets yet.</p>
    <ul class="bets" data-testid="bet-history">
      <li v-for="b in state.bets" :key="b.id" class="bet" :data-testid="`bet-${b.id}`" :data-status="b.status">
        <div class="bet-line">
          <strong>{{ selectionName(b.selectionId) }}</strong>
          <span class="pill" :class="b.status.toLowerCase()" data-testid="bet-status">{{ b.status }}</span>
        </div>
        <div class="bet-line muted">
          <span>{{ formatMoney(b.stake) }} @ {{ formatPrice(b.price) }}</span>
          <span v-if="b.price !== b.requestedPrice" class="moved" data-testid="bet-price-moved">
            (asked {{ formatPrice(b.requestedPrice) }})
          </span>
          <span v-if="b.status === 'WON'" class="won">+{{ formatMoney(b.payout) }}</span>
          <span v-else-if="b.status === 'REJECTED'" class="error">{{ b.rejectReason }}</span>
          <span v-else-if="b.status !== 'LOST'">to return {{ formatMoney(b.potentialPayout) }}</span>
        </div>
      </li>
    </ul>
  </div>
</template>
