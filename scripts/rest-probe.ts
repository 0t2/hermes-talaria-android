// REST probe: signs in to the local test dashboard and makes each "METHOD path" ['json-body'] call in
// order, printing the status and the answer. Fields that hold a preview of a secret are left out.
// Usage: set -a; . .dev/test-login.env; set +a; bun run scripts/rest-probe.ts 'GET /api/skills?profile=work' 'PUT /api/skills/toggle' '{"name":"x","enabled":false}'
// Never point it at /api/config, /api/config/raw or /api/env/reveal: those answer with secrets in full.
const B = "http://127.0.0.1:9119";
const u = process.env.HERMES_DASHBOARD_BASIC_AUTH_USERNAME!, p = process.env.HERMES_DASHBOARD_BASIC_AUTH_PASSWORD!;
const login = await fetch(`${B}/auth/password-login`, { method: "POST", redirect: "error", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ provider: "basic", username: u, password: p }) });
const cookie = login.headers.getSetCookie().map(c => c.split(";")[0]).join("; ");
const max = Number(process.env.PROBE_MAX || 900);
const SECRET = new Set(["redacted_value", "token_preview", "api_key_preview", "env", "value", "api_key", "bearer_token", "access_token", "refresh_token", "password", "client_secret", "token", "ticket", "authorization", "cookie"]);
const scrub = (v: any): any => Array.isArray(v) ? v.map(scrub) : v && typeof v === "object" ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, SECRET.has(k.toLowerCase()) ? "<left out>" : scrub(x)])) : v;

function probeUrl(path: string): URL | undefined {
  if (!path?.startsWith("/")) return;
  try {
    const url = new URL(path, B);
    if (url.origin !== B || url.username || url.password || url.hash) return;
    const decoded = decodeURIComponent(url.pathname);
    if (decoded.includes("%") || decoded.includes("\\") || decoded.startsWith("//")) return;
    const route = new URL(decoded, B).pathname.replace(/\/+$/g, "");
    if (!route.startsWith("/api/") || /^\/api\/(config(?:\/raw)?|env\/reveal)$/.test(route)) return;
    return url;
  } catch {
    return;
  }
}
// PROBE_SHAPE=1 prints what an answer is made of instead of the answer: keys, types, and the first row of each list.
const shape = (v: any, depth = 0): any => Array.isArray(v) ? (v.length ? [shape(v[0], depth + 1), `…${v.length}`] : []) : v && typeof v === "object" ? (depth > 3 ? "{…}" : Object.fromEntries(Object.entries(v).slice(0, 40).map(([k, x]) => [k, shape(x, depth + 1)]))) : v === null ? "null" : typeof v;
const args = process.argv.slice(2);
for (let i = 0; i < args.length; i++) {
  const [method, path] = args[i].split(" ");
  const body = args[i + 1]?.startsWith("{") ? args[++i] : undefined;
  const url = probeUrl(path);
  if (!url) { console.log("Request refused by the probe"); continue; }
  const r = await fetch(url, { method, redirect: "error", headers: { Cookie: cookie, ...(body ? { "Content-Type": "application/json" } : {}) }, body });
  let shown: string;
  try { const parsed = scrub(await r.json()); shown = process.env.PROBE_SHAPE ? JSON.stringify(shape(parsed)) : JSON.stringify(parsed, null, 1); } catch { shown = "<non-JSON response omitted>"; }
  console.log(`${method} ${url.pathname} -> ${r.status}`, shown.length > max ? shown.slice(0, max) + "…" : shown);
}
