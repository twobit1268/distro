<script setup lang="ts">
import { computed } from 'vue'
import { acceptCurrentPrice, newSubmission, placeBet, state } from '../store'
import { formatMoney, formatPrice, policyAccepts, potentialReturn } from '../lib/odds'

const slip = computed(() => state.slip)
const moved = computed(() => !!slip.value && slip.value.currentPrice !== slip.value.quotedPrice)
const direction = computed(() =>
  slip.value && slip.value.currentPrice > slip.value.quotedPrice ? 'up' : 'down',
)
/** What the server would do right now with these settings; shown before the user clicks. */
const wouldAccept = computed(() =>
  !!slip.value && policyAccepts(slip.value.policy, slip.value.quotedPrice, slip.value.currentPrice),
)
const toWin = computed(() => {
  if (!slip.value) return 0
  const price = moved.value && wouldAccept.value ? slip.value.currentPrice : slip.value.quotedPrice
  return potentialReturn(slip.value.stake, price)
})
const tooMuch = computed(() => !!slip.value && state.balance !== null && slip.value.stake > state.balance)
</script>

<template>
  <div class="card slip" data-testid="bet-slip">
    <h2>Bet slip</h2>
    <p v-if="!slip" class="muted">Pick a price to start a bet.</p>
    <template v-else>
      <div class="slip-sel">
        <div class="muted">{{ slip.marketName }}</div>
        <div class="slip-line">
          <strong data-testid="slip-selection">{{ slip.selectionName }}</strong>
          <span class="slip-price" data-testid="slip-price">@ {{ formatPrice(slip.quotedPrice) }}</span>
        </div>
      </div>

      <!-- Odds moved while the slip was open (pushed over SSE). -->
      <div v-if="moved && slip.state !== 'priceChanged'" class="notice" :class="direction" data-testid="odds-moved-banner">
        Odds changed: {{ formatPrice(slip.quotedPrice) }} → <strong>{{ formatPrice(slip.currentPrice) }}</strong>
        <span v-if="wouldAccept"> (your setting accepts this)</span>
        <button class="link" data-testid="accept-odds" @click="acceptCurrentPrice">Accept {{ formatPrice(slip.currentPrice) }}</button>
      </div>

      <!-- The server refused the quote: odds moved between our last update and placement. -->
      <div v-if="slip.state === 'priceChanged'" class="notice down" role="alert" data-testid="price-changed-dialog">
        <p>
          The odds changed before your bet was placed:
          <s>{{ formatPrice(slip.quotedPrice) }}</s> → <strong>{{ formatPrice(slip.currentPrice) }}</strong>.
          Nothing was charged.
        </p>
        <button class="primary" data-testid="accept-and-place" @click="acceptCurrentPrice(); placeBet()">
          Accept {{ formatPrice(slip.currentPrice) }} and place
        </button>
      </div>

      <label class="field">
        Stake
        <input
          v-model.number="slip.stake"
          type="number" min="0.10" max="1000" step="0.50"
          data-testid="stake-input"
          @input="newSubmission"
        />
      </label>

      <label class="field">
        If the odds change
        <select v-model="slip.policy" data-testid="policy-select" @change="newSubmission">
          <option value="HIGHER">Accept higher odds</option>
          <option value="ANY">Accept any odds</option>
          <option value="NONE">Never accept a change</option>
        </select>
      </label>

      <div class="to-win">Potential return <strong data-testid="potential-return">{{ formatMoney(toWin) }}</strong></div>
      <p v-if="tooMuch" class="warn">Stake is more than your balance; the wallet will reject it.</p>
      <p v-if="slip.error" class="error" data-testid="slip-error">{{ slip.error }}</p>

      <div class="slip-actions">
        <button class="ghost" @click="state.slip = null">Clear</button>
        <button
          class="primary"
          data-testid="place-bet"
          :disabled="slip.state === 'placing' || !(slip.stake > 0)"
          @click="placeBet"
        >
          {{ slip.state === 'placing' ? 'Placing…' : 'Place bet' }}
        </button>
      </div>
    </template>
  </div>
</template>
