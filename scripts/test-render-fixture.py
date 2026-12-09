"""Seed a display-only chat in the QA dashboard container."""
import uuid
import os
from pathlib import Path

import requests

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
# Both Hermes dialects read this store. Seed directly so the rendering test needs no model.
from hermes_state import SessionDB

stored = "qa_ui_" + uuid.uuid4().hex[:16]
db = SessionDB()
db.create_session(stored, "desktop")
db.set_session_title(stored, "QA rendering fixture " + stored[-8:])
db.append_message(stored, "user", PROMPT)
db.append_message(stored, "assistant", content)
db.close()
marker.write_text(stored)
print(stored)
