<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { start, state } from './store'
import { formatMoney } from './lib/odds'
import MarketBoard from './components/MarketBoard.vue'
import BetSlip from './components/BetSlip.vue'
import BetHistory from './components/BetHistory.vue'
import AdminPanel from './components/AdminPanel.vue'
import Toasts from './components/Toasts.vue'

const userInput = ref(state.userId)

function switchUser() {
  const u = userInput.value.trim()
  if (u && u !== state.userId) location.search = `?user=${encodeURIComponent(u)}`
}

onMounted(start)
</script>

<template>
  <header class="topbar">
    <div class="brand">
      <span class="logo">●</span> distro <small>live betting demo · play money</small>
    </div>
    <div class="topbar-right">
      <span class="conn" :class="state.connection" data-testid="connection-status">{{ state.connection }}</span>
      <form class="user" @submit.prevent="switchUser">
        <label for="user">User</label>
        <input id="user" v-model="userInput" data-testid="user-input" size="10" />
      </form>
      <div class="balance" data-testid="wallet-balance">
        <span class="label">Balance</span>
        <strong>{{ state.balance === null ? '…' : formatMoney(state.balance) }}</strong>
        <span class="ccy">FUN</span>
      </div>
    </div>
  </header>

  <main class="layout">
    <section class="col-main">
      <MarketBoard />
      <AdminPanel />
    </section>
    <aside class="col-side">
      <BetSlip />
      <BetHistory />
    </aside>
  </main>

  <footer class="footer">
    Portfolio demo with fictional teams and play money. No real wagering takes place.
  </footer>
  <Toasts />
</template>
