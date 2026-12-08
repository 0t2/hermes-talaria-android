// Bot Mode probe against the local test dashboard (spec 06): dialect, the Bot Chat recipe on one profile,
// then a gateway group chat with two profiles: create, send, poll state/log until replies, stop, disband.
// Spends a few model tokens. Usage: set -a; . .dev/test-login.env; set +a; bun run scripts/bots-probe.ts alice bob
const B = "http://127.0.0.1:9119";
const [P1 = "alice", P2 = "bob"] = process.argv.slice(2);
const u = process.env.HERMES_DASHBOARD_BASIC_AUTH_USERNAME!, p = process.env.HERMES_DASHBOARD_BASIC_AUTH_PASSWORD!;
const login = await fetch(`${B}/auth/password-login`, { method: "POST", redirect: "error", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ provider: "basic", username: u, password: p }) });
const cookie = login.headers.getSetCookie().map(c => c.split(";")[0]).join("; ");
const t = await (await fetch(`${B}/api/auth/ws-ticket`, { method: "POST", redirect: "error", headers: { Cookie: cookie } })).json() as any;
const ws = new WebSocket(`ws://127.0.0.1:9119/api/ws?ticket=${t.ticket}`);
let nextId = 1; const pending = new Map<number, (v: any) => void>();
const call = (method: string, params: any) => new Promise<any>(res => { const id = nextId++; pending.set(id, res); ws.send(JSON.stringify({ jsonrpc: "2.0", id, method, params })); });
const short = (v: any, n = 400) => { const s = JSON.stringify(v); return s.length > n ? s.slice(0, n) + "…" : s; };
const events: Record<string, number> = {};
let ready: any = null;
ws.onmessage = (ev) => {
  const m = JSON.parse(String(ev.data));
  if (m.method === "event") { const ty = m.params.type; events[ty] = (events[ty] || 0) + 1; if (ty === "gateway.ready") ready = m.params.payload; }
  else if (m.method && typeof m.id === "string") { console.log(`  SERVER REQUEST ${m.method}`, short(m.params)); ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, error: { code: -32601, message: "no handler" } })); }
  else if (m.id != null && pending.has(m.id)) { pending.get(m.id)!(m); pending.delete(m.id); }
};
await new Promise<void>(r => (ws.onopen = () => r()));
await new Promise(r => setTimeout(r, 800));
const out = (label: string, r: any) => console.log(label, "->", short(r.result !== undefined ? { result: r.result } : { error: r.error }));
await call("client.capabilities", { server_requests: true });
console.log("gateway.ready session_authority:", ready?.session_authority, "keys:", Object.keys(ready ?? {}).join(","));

console.log("\n== Bot Chat recipe on", P1);
const find = () => call("session.list", { profile: P1, title: "Bot Chat", include_hidden: true, limit: 200 });
let r = await find(); out("session.list (before)", r);
let row = r.result?.sessions?.[0];
if (!row) {
  const c = await call("session.create", { profile: P1, title: "Bot Chat", hidden: true, follow_profile_config: true }); out("session.create", c);
  const sid = c.result?.session_id;
  out("session.title", await call("session.title", { session_id: sid, title: "Bot Chat" }));
  r = await find(); out("session.list (after)", r); row = r.result?.sessions?.[0];
}
const c2 = await call("session.create", { profile: P1, title: "Bot Chat", hidden: true, follow_profile_config: true });
out("second session.create", c2);
out("second session.title (expect 4022)", await call("session.title", { session_id: c2.result?.session_id, title: "Bot Chat" }));
const pl = await call("profiles.list", {});
console.log("profiles.list canonical_session for", P1, "->", short(pl.result?.profiles?.find((x: any) => x.name === P1)?.canonical_session));
out("session.list without include_hidden", await call("session.list", { profile: P1, title: "Bot Chat" }));

console.log("\n== Group chat", P1, "+", P2);
const room_id = crypto.randomUUID();
const members = [P1, P2].map(pr => ({ member_id: pr, profile: pr, handle: pr, display_name: pr, target: { kind: "local", profile: pr } }));
const create = { room_id, name: "probe room", members };
out("groups.create", await call("groups.create", create));
out("groups.create (same again)", await call("groups.create", create));
out("groups.create (1 member, expect refusal)", await call("groups.create", { room_id: crypto.randomUUID(), name: "x", members: members.slice(0, 1) }));
const event_id = crypto.randomUUID();
const send = { room_id, event_id, payload: { text: "Everyone: say hello in five words.", thread_id: event_id } };
out("groups.send", await call("groups.send", send));
out("groups.send (same event_id)", await call("groups.send", send));
out("groups.send (extra payload key)", await call("groups.send", { room_id, event_id: crypto.randomUUID(), payload: { text: "x", thread_id: "t1", bogus: 1 } }));
let seq = 0; const replies: string[] = []; const kinds: Record<string, number> = {};
for (let i = 0; i < 45 && replies.length < 2; i++) {
  await new Promise(res => setTimeout(res, 2000));
  const lg = await call("groups.log", { room_id, since_seq: seq, limit: 100 });
  if (lg.error) { out("groups.log", lg); break; }
  for (const e of lg.result.events) { kinds[e.kind] = (kinds[e.kind] || 0) + 1; if (e.kind === "message.member") replies.push(`${e.actor?.profile ?? e.payload?.member_id}: ${e.payload?.text}`); }
  seq = lg.result.cursor;
  if (i === 0) console.log("groups.log keys:", Object.keys(lg.result).join(","), "authority:", short(lg.result.authority));
  if (i % 5 === 0) { const st = await call("groups.state", { room_id }); console.log(`  t=${(i + 1) * 2}s state.driver_status:`, short(st.result?.driver_status, 300)); }
}
console.log("event kinds:", JSON.stringify(kinds)); console.log("replies:\n  " + replies.join("\n  "));
out("groups.state (final)", await call("groups.state", { room_id }));
const cancel_id = crypto.randomUUID();
out("groups.stop", await call("groups.stop", { room_id, cancel_id }));
out("groups.stop (same cancel_id)", await call("groups.stop", { room_id, cancel_id }));
out("groups.list", await call("groups.list", { limit: 5 }));
out("groups.disband", await call("groups.disband", { room_id }));
out("groups.disband (again)", await call("groups.disband", { room_id }));
out("groups.state after disband", await call("groups.state", { room_id }));
out("groups.state after disband, include_disbanded", await call("groups.state", { room_id, include_disbanded: true }));
out("groups.send after disband", await call("groups.send", { room_id, event_id: crypto.randomUUID(), payload: { text: "x", thread_id: "t2" } }));
console.log("push events seen:", JSON.stringify(events));
ws.close(); setTimeout(() => process.exit(0), 300);
