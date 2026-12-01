/**
 * RFC 4122 v4 UUID for idempotency keys.
 *
 * crypto.randomUUID() exists only in secure contexts (HTTPS or localhost). Served over plain
 * HTTP from any other host (a LAN IP, a kind ingress, the E2E container's http://frontend) it is
 * undefined, and clicking a price threw before the bet slip opened. getRandomValues() is
 * available everywhere, so it is the fallback.
 */
export function uuid(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  const b = crypto.getRandomValues(new Uint8Array(16))
  b[6] = (b[6] & 0x0f) | 0x40 // version 4
  b[8] = (b[8] & 0x3f) | 0x80 // RFC 4122 variant
  const h = Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('')
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`
}
