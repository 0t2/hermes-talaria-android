"""Seed a display-only chat via the stock gateway. Run inside talaria-qa."""
import json
import os
from pathlib import Path

import requests
from websockets.sync.client import connect

base = "http://127.0.0.1:9119"
http = requests.Session()
http.post(base + "/auth/password-login", json={
    "provider": "basic",
    "username": os.environ["HERMES_DASHBOARD_BASIC_AUTH_USERNAME"],
    "password": os.environ["HERMES_DASHBOARD_BASIC_AUTH_PASSWORD"],
}, timeout=10).raise_for_status()
PROMPT = "Display these samples."
content = """Talaria rendering fixture

```kotlin
val answer = 42
```

```mermaid
graph LR
A[Alpha] --> B[Beta]
```

$$
x^2
$$
"""


def untouched(chat):
    """The chat still holds just the seeded prompt and reply: the tests read the reply at the bottom of the chat."""
    reply = http.get(base + "/api/sessions/" + chat + "/messages", timeout=10)
    if not reply.ok:
        return False
    rows = reply.json()
    rows = rows.get("messages", []) if isinstance(rows, dict) else rows
    return [(row.get("role"), row.get("content")) for row in rows] == [("user", PROMPT), ("assistant", content)]


# Reuse the QA fixture between device runs, including after a gateway restart, unless something wrote to it.
marker = Path("/opt/data/talaria-ui-fixture-id")
if marker.is_file():
    previous = marker.read_text().strip()
    if untouched(previous):
        print(previous)
        raise SystemExit(0)
ticket = http.post(base + "/api/auth/ws-ticket", timeout=10)
ticket.raise_for_status()
with connect("ws://127.0.0.1:9119/api/ws?ticket=" + ticket.json()["ticket"], open_timeout=10) as ws:
    ws.send(json.dumps({"jsonrpc": "2.0", "id": 1, "method": "session.create", "params": {
        "cols": 80, "source": "desktop", "messages": [
            {"role": "user", "content": PROMPT}, {"role": "assistant", "content": content}]}}))
    while True:
        frame = json.loads(ws.recv(timeout=30))
        if frame.get("id") != 1:
            continue
        if "error" in frame:
            raise RuntimeError("Fixture creation failed with RPC code " + str(frame["error"].get("code")))
        result = frame["result"]
        stored = result.get("stored_session_id") or (result.get("info") or {}).get("stored_session_id")
        if not stored:
            raise RuntimeError("No stored chat ID in response fields " + str(sorted(result)))
        marker.write_text(stored)
        print(stored)
        break
