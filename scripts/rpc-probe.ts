// RPC probe: signs in to the local test dashboard, opens /api/ws and calls each "method" 'json-params'
// pair in order, printing the full response and any events that arrive meanwhile.
// Usage: set -a; . .dev/test-login.env; set +a; bun run scripts/rpc-probe.ts groups.capabilities '{}' groups.list '{}'
// A params value may reference an earlier result with "$N.path" (N = 1-based call index), e.g. '{"room_id":"$2.rooms.0.room_id"}'.
const B = "http://127.0.0.1:9119";
const u = process.env.HERMES_DASHBOARD_BASIC_AUTH_USERNAME!, p = process.env.HERMES_DASHBOARD_BASIC_AUTH_PASSWORD!;
const login = await fetch(`${B}/auth/password-login`, { method: "POST", redirect: "error", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ provider: "basic", username: u, password: p }) });
const cookie = login.headers.getSetCookie().map(c => c.split(";")[0]).join("; ");
const t = await (await fetch(`${B}/api/auth/ws-ticket`, { method: "POST", redirect: "error", headers: { Cookie: cookie } })).json() as any;
const ws = new WebSocket(`ws://127.0.0.1:9119/api/ws?ticket=${t.ticket}`);
let nextId = 1; const pending = new Map<number, (v: any) => void>();
const call = (method: string, params: any) => new Promise<any>(res => { const id = nextId++; pending.set(id, res); ws.send(JSON.stringify({ jsonrpc: "2.0", id, method, params })); });
const max = Number(process.env.PROBE_MAX || 1500);
const show = (v: any) => { const s = JSON.stringify(v, null, 1); return s.length > max ? s.slice(0, max) + "…" : s; };
ws.onmessage = (ev) => {
  const m = JSON.parse(String(ev.data));
  if (m.method === "event") console.log(`  event ${m.params.type}`, JSON.stringify(m.params.payload ?? {}).slice(0, 200));
  else if (m.method && typeof m.id === "string") { console.log(`  SERVER REQUEST ${m.method}`); ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, error: { code: -32601, message: "no handler" } })); }
  else if (m.id != null && pending.has(m.id)) { pending.get(m.id)!(m); pending.delete(m.id); }
};
await new Promise<void>(r => (ws.onopen = () => r()));
await new Promise(r => setTimeout(r, 500));
await call("client.capabilities", { server_requests: true });
const results: any[] = [];
const pick = (path: string) => path.split(".").reduce((o: any, k) => o?.[k], results);
const resolve = (v: any): any => typeof v === "string" && /^\$\d+\./.test(v) ? pick(String(Number(v.slice(1, v.indexOf("."))) - 1) + v.slice(v.indexOf("."))) : Array.isArray(v) ? v.map(resolve) : v && typeof v === "object" ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, resolve(x)])) : v;
const args = process.argv.slice(2);
for (let i = 0; i < args.length; i += 2) {
  const method = args[i], params = resolve(JSON.parse(args[i + 1] ?? "{}"));
  const r = await call(method, params); results.push(r.result ?? r.error);
  console.log(`${method} ${JSON.stringify(params)} ->`, show(r.result !== undefined ? { result: r.result } : { error: r.error }));
}
await new Promise(r => setTimeout(r, 500));
ws.close(); setTimeout(() => process.exit(0), 300);
