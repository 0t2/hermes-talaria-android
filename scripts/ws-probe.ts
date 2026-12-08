// Protocol probe: signs in to the local test dashboard, opens /api/ws, creates a session and
// sends each argument as a prompt, printing the events that come back. Answers approvals with "deny".
// Usage: set -a; . .dev/test-login.env; set +a; bun run scripts/ws-probe.ts "Reply with exactly: pong"
const B = "http://127.0.0.1:9119";
const u = process.env.HERMES_DASHBOARD_BASIC_AUTH_USERNAME!, p = process.env.HERMES_DASHBOARD_BASIC_AUTH_PASSWORD!;
const login = await fetch(`${B}/auth/password-login`, { method: "POST", redirect: "error", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ provider: "basic", username: u, password: p }) });
const cookie = login.headers.getSetCookie().map(c => c.split(";")[0]).join("; ");
const t = await (await fetch(`${B}/api/auth/ws-ticket`, { method: "POST", redirect: "error", headers: { Cookie: cookie } })).json() as any;
const ws = new WebSocket(`ws://127.0.0.1:9119/api/ws?ticket=${t.ticket}`);
let nextId = 1; const pending = new Map<number, (v: any) => void>();
const call = (method: string, params: any) => new Promise<any>(res => { const id = nextId++; pending.set(id, res); ws.send(JSON.stringify({ jsonrpc: "2.0", id, method, params })); });
const short = (v: any) => { const s = JSON.stringify(v); return s.length > 230 ? s.slice(0, 230) + "…" : s; };
const counts: Record<string, number> = {}; let text = ""; let turnDone: (() => void) | null = null; let S = "";
const prompts = process.argv.slice(2);
ws.onmessage = async (ev) => {
  const m = JSON.parse(String(ev.data));
  if (m.method === "event") {
    const { type, payload } = m.params; counts[type] = (counts[type] || 0) + 1;
    if (type === "message.delta") { text += payload?.text ?? ""; if (counts[type] === 1) console.log("  event message.delta keys:", Object.keys(payload), "params keys:", Object.keys(m.params)); return; }
    if (["thinking.delta", "reasoning.delta"].includes(type)) { if (counts[type] === 1) console.log(`  event ${type} keys:`, Object.keys(payload ?? {})); return; }
    console.log(`  event ${type}`, short(payload));
    if (type === "session.info" && payload?.running === false && turnDone && counts["message.complete"]) { const d = turnDone; turnDone = null; d(); }
    if (type === "error" && turnDone) { const d = turnDone; turnDone = null; d(); }
  } else if (m.method && typeof m.id === "string") {
    console.log(`  SERVER REQUEST ${m.method} id=${m.id}`, short(m.params));
    if (m.method === "approval") { ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, result: { choice: "deny" } })); console.log("  -> answered deny"); }
    else ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, error: { code: -32601, message: "no handler" } }));
  } else if (m.id != null && pending.has(m.id)) { pending.get(m.id)!(m); pending.delete(m.id); }
  else console.log("  other frame", short(m));
};
ws.onclose = (e) => { console.log("closed", e.code, e.reason); };
await new Promise<void>(r => (ws.onopen = () => r()));
await new Promise(r => setTimeout(r, 500));
console.log("client.capabilities ->", short((await call("client.capabilities", { server_requests: true }))));
const c = await call("session.create", { cols: 80, idempotency_key: crypto.randomUUID() });
console.log("session.create ->", short(c)); S = c.result?.session_id;
for (const q of prompts) {
  text = ""; counts["message.complete"] = 0;
  const done = new Promise<void>(r => (turnDone = r));
  console.log(`prompt.submit "${q.slice(0, 60)}" ->`, short(await call("prompt.submit", { session_id: S, text: q })));
  await Promise.race([done, new Promise(r => setTimeout(r, 120000))]);
  console.log("  streamed text:", JSON.stringify(text.slice(0, 200)));
}
console.log("bad param ->", short(await call("prompt.submit", { session_id: S, text: "x", bogus: 1 })));
console.log("event counts:", JSON.stringify(counts));
ws.close(); setTimeout(() => process.exit(0), 300);
