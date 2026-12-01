#!/usr/bin/env bash
# End-to-end API smoke test: markets load, a bet goes PENDING -> ACCEPTED, the wallet is debited.
#   ./scripts/smoke.sh http://localhost:3000     (compose)
#   ./scripts/smoke.sh http://localhost:8088     (kind)
set -euo pipefail
BASE=${1:-http://localhost:3000}
USER_ID="smoke-$(date +%s)-$RANDOM"

fail() { echo "SMOKE FAIL: $*" >&2; exit 1; }

markets=$(curl -fsS "$BASE/api/markets") || fail "markets endpoint"
sel=$(jq -r '[.[] | select(.status=="OPEN")][0].selections[0].id' <<<"$markets")
price=$(jq -r "[.[].selections[]] | map(select(.id==\"$sel\"))[0].price" <<<"$markets")
[ "$sel" != "null" ] || fail "no open market"

key=$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)
code=$(curl -s -o /tmp/smoke-bet.json -w '%{http_code}' -X POST "$BASE/api/bets?userId=$USER_ID" \
  -H "Idempotency-Key: $key" -H 'Content-Type: application/json' \
  -d "{\"selectionId\":\"$sel\",\"stake\":10,\"quotedPrice\":$price,\"acceptPriceChange\":\"ANY\"}")
[ "$code" = "202" ] || fail "place bet returned $code: $(cat /tmp/smoke-bet.json)"

for _ in $(seq 1 30); do
  status=$(curl -fsS "$BASE/api/bets?userId=$USER_ID" | jq -r '.[0].status')
  [ "$status" = "ACCEPTED" ] && break
  sleep 1
done
[ "$status" = "ACCEPTED" ] || fail "bet stuck in $status"

balance=$(curl -fsS "$BASE/api/wallet?userId=$USER_ID" | jq -r '.balance')
[ "$balance" = "990.00" ] || [ "$balance" = "990.0" ] || [ "$balance" = "990" ] || fail "balance $balance, expected 990.00"
echo "SMOKE OK: $sel @ $price accepted, balance $balance"
