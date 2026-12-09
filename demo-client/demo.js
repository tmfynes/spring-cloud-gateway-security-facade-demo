'use strict';
// Sends one clean and one "rogue message" POST through the gateway.
// Usage: GATEWAY_URL=https://gateway-facade.homelab1.fynesy.com node demo.js
const base = (process.env.GATEWAY_URL || 'http://localhost:8080').replace(/\/$/, '');
const url = `${base}/echo/`;

async function send(label, body, expected) {
  const res = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'text/plain' }, body });
  const text = await res.text();
  const ok = res.status === expected;
  console.log(`\n[${label}] POST ${url}\n  body sent : ${JSON.stringify(body)}\n  status    : ${res.status} (expected ${expected}) ${ok ? 'OK' : 'MISMATCH'}\n  response  : ${text.replace(/\s+/g, ' ').slice(0, 200)}`);
  return ok;
}

(async () => {
  const a = await send('clean', 'hello from a well-behaved client', 200);
  const b = await send('rogue', 'payload with a rogue message inside', 403);
  console.log(`\nResult: ${a && b ? 'PASS - clean 200, rogue 403' : 'FAIL'}`);
  process.exit(a && b ? 0 : 1);
})().catch((e) => { console.error('Request failed:', e.message); process.exit(2); });
