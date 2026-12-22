"""Seed a QA transcript or operate a second native client inside the QA dashboard container."""
import json
import os
from pathlib import Path
import sys
import time
import uuid

import requests
from websockets.sync.client import connect

base = "http://127.0.0.1:9119"


def dashboard():
    http = requests.Session()
    http.post(base + "/auth/password-login", json={
        "provider": "basic",
        "username": os.environ["HERMES_DASHBOARD_BASIC_AUTH_USERNAME"],
        "password": os.environ["HERMES_DASHBOARD_BASIC_AUTH_PASSWORD"],
    }, timeout=10).raise_for_status()
    return http


mode = sys.argv[1]
if mode == "local-preview":
    stored = "qa_preview_" + uuid.uuid4().hex[:16]
    stamp = int(time.time())
    args = {"action": "open", "url": "http://127.0.0.1:3010/report?sample=1", "label": "Test report"}
    wrapper = {"calls": [{"name": "desktop_preview", "arguments": args}]}
    messages = [
        {"role": "user", "content": "Preview the report"},
        {"role": "assistant", "content": "Prepare", "tool_calls": [{"id": "preview", "type": "function",
         "function": {"name": "tool_call", "arguments": json.dumps(wrapper)}}]},
        {"role": "tool", "tool_call_id": "preview", "tool_name": "tool_call", "content": "ok"},
        {"role": "assistant", "content": "Report ready"},
    ]
    for index, message in enumerate(messages):
        message["timestamp"] = stamp + index
    result = dashboard().post(base + "/api/sessions/import", json={
        "request_id": uuid.uuid4().hex, "expected_revision": 0,
        "sessions": [{"id": stored, "title": "Preview QA", "source": "desktop",
                      "started_at": stamp, "messages": messages}],
    }, timeout=15)
    result.raise_for_status()
    print(stored)
    sys.exit(0)

if mode == "create":
    from hermes_state import SessionDB

    fixture = sys.argv[2:]
    stored = "qa_cross_client_" + uuid.uuid4().hex[:16]
    words = "Initial message"
    if fixture == ["large"]:
        words = f"Read the attached notes {stored[-8:]}\n@file:notes.txt\n\n--- Attached Context ---\n" + "x" * (4_200 * 1024)
    reply = "Initial reply"
    if fixture == ["reading"]:
        reply = "Opening paragraph\n\n" + "A long answer for reading.\n\n" * 75 + "Closing paragraph"
    if fixture == ["commands"]:
        reply = "`/restart`\n\n`/model`\n\n`/compact`"
    if fixture == ["html-diagram"]:
        page = Path("/opt/data/talaria-qa-flow.html")
        page.write_text("""<!doctype html><meta charset="utf-8">
            <p id="legend">Project stages</p>
            <script src="https://cdn.example.org/mermaid.min.js"></script>
            <pre class="mermaid">flowchart TD
              A[Plan] --> B{Review}
              B -- Yes --> C[Deliver]:::team
              B -- No --> A
              classDef team fill:#10b981
            </pre>
            <script>
              new MutationObserver(function (_, observer) {
                if (document.querySelectorAll('.mermaid svg .node').length === 3) {
                  observer.disconnect();
                  document.getElementById('legend').textContent = 'Three stages drawn';
                }
              }).observe(document.body, {subtree:true, childList:true});
            </script>""", encoding="utf-8")
        reply = f'::preview{{file="{page}"}}'
    if fixture == ["documents"]:
        plan = Path("/opt/data/talaria-qa-preview.md")
        table = Path("/opt/data/talaria-qa-preview.csv")
        plan.write_text("# Preview heading\n\n**Formatted notes**\n", encoding="utf-8")
        table.write_text('Name,Amount\n"Tea, hot",123\n', encoding="utf-8")
        page = Path("/opt/data/talaria-qa-preview.html")
        page.write_text("""<!doctype html><button onclick="this.textContent='Page updated'">Try preview</button>""", encoding="utf-8")
        reply = f'::preview{{file="{plan}"}}\n\nMEDIA:{table}\n\nMEDIA:{page}'
    if fixture == ["viewer"]:
        pdf = Path("/opt/data/talaria-qa-large-preview.pdf")
        if not pdf.exists():
            # Only HEAD is needed. A sparse fixture crosses the size threshold without a big write.
            with pdf.open("wb") as stream:
                stream.truncate(101 * 1024 * 1024)
        reply = (
            "[Documentation](https://example.com/qa)\n\n"
            "[Large PDF fixture](%s)" % pdf
        )
    db = SessionDB()
    db.create_session(stored, "desktop")
    db.set_session_title(stored, "QA cross-client " + stored[-8:])
    db.append_message(stored, "user", words)
    if fixture == ["task-notice"]:
        http = dashboard()
        url = base + "/api/plugins/kanban"
        board = http.get(url + "/boards", timeout=10).json()["current"]
        created = http.post(url + "/tasks", params={"board": board}, timeout=10,
                            json={"title": "Review digest", "body": "Notes from the original task", "priority": 1})
        created.raise_for_status()
        task = created.json()["task"]["id"]
        text = f"[kanban] Task {task} blocked; needs attention.\nTitle: Review digest\nBoard: {board}"
        db.append_message(stored, "user", text, display_kind="internal_notification")
    if fixture and fixture[0] == "receipt":
        from cron.job_args import _format_job
        from tools.kanban_tools import _ok

        job = _format_job({"id": "qa_job", "name": "Daily digest", "schedule_display": "0 8 * * *",
                           "deliver": "local", "next_run_at": "2031-01-02T08:00:00+08:00"})
        name, args, result = {
            "job": ("cronjob_manage", {"action": "create"}, json.dumps({"success": True, "job": job})),
            "task": ("kanban_create", {"title": "Review digest", "assignee": "writer", "board": "ops"},
                     _ok(task_id="t_1234", status="todo", gated=True, gated_by="t_1233")),
            "memory": ("memory", {"target": "user", "operations": [{"action": "patch", "content": "private text"}]},
                       json.dumps({"success": True, "staged": True, "pending_id": "qa_pending"})),
        }[fixture[1]]
        db.append_message(stored, "assistant", "", tool_calls=[{
            "id": "qa-write", "type": "function", "function": {"name": name, "arguments": json.dumps(args)},
        }])
        db.append_message(stored, "tool", result, tool_call_id="qa-write", tool_name=name)
    if fixture == ["clarify"]:
        from tools.clarify_tool import _normalize_questions, _result

        questions = [{"question": "Pick targets?", "choices": ["Android", "Web", "Other"], "multi_select": True},
                     {"question": "Any notes?"}]
        rows, error = _normalize_questions(questions)
        assert not error
        result = _result(rows, {"outcome": "submitted", "answers": {"q0": ["Web", "Android"], "q1": None}})
        db.append_message(stored, "assistant", "", tool_calls=[{
            "id": "qa-clarify", "type": "function",
            "function": {"name": "clarify", "arguments": json.dumps({"questions": questions})},
        }])
        db.append_message(stored, "tool", result, tool_call_id="qa-clarify", tool_name="clarify")
    db.append_message(stored, "assistant", reply)
    db.close()
    print(stored)
    raise SystemExit(0)

http = dashboard()
ticket = http.post(base + "/api/auth/ws-ticket", timeout=10)
ticket.raise_for_status()


def call(ws, number, method, params):
    ws.send(json.dumps({"jsonrpc": "2.0", "id": number, "method": method, "params": params}))
    while True:
        frame = json.loads(ws.recv(timeout=120))
        if frame.get("id") != number:
            continue
        if "error" in frame:
            raise RuntimeError(f"{method} failed with RPC code {frame['error'].get('code')}")
        return frame["result"]


with connect("ws://127.0.0.1:9119/api/ws?ticket=" + ticket.json()["ticket"], open_timeout=10, max_size=16 * 1024 * 1024) as ws:
    ready = json.loads(ws.recv(timeout=10))
    if ready.get("params", {}).get("type") != "gateway.ready":
        raise RuntimeError("No gateway.ready")
    authority = ready["params"]["payload"].get("session_authority") is True
    if mode == "dialect":
        print("session_authority" if authority else "legacy")
    elif mode == "send":
        stored, words = sys.argv[2:4]
        resumed = call(ws, 1, "session.resume", {"session_id": stored, "cols": 80, "omit_messages": True})
        params = {"session_id": resumed["session_id"], "text": words}
        if authority:
            params["submission_id"] = str(uuid.uuid4())
        call(ws, 2, "prompt.submit", params)
        print("submitted")
    else:
        raise ValueError("Expected dialect or send")
