#!/usr/bin/env python3
"""Check Talaria's mobile coverage matrix against a local Hermes source checkout."""
import argparse
import ast
import difflib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/java/me/zerot2/talaria"
MATRIX = ROOT / "docs/api/native-coverage.md"
MARKER = "<!-- native-route-inventory -->"
OP = re.compile(r'Operation\(R\.string\.(\w+), Method\.(\w+), "([^"]+)"')
VERBS = {"head", "get", "post", "put", "patch", "delete", "websocket"}
# Interactive features have their own transports and typically share several calls in one UI action.
INTERACTIVE = {
    "ChatApi.kt": {"GET": "/api/sessions/{session_id}/latest-descendant", "POST": "/api/chat/file-upload"},
    "ChatConnection.kt": {
        "RPC": "session.create session.resume session.events.since slash.exec prompt.submit session.mutate session.interrupt session.steer session.redirect approval.respond clarify.respond subagent.list subagent.tail subagent.steer subagent.interrupt session.context_breakdown process.list process.kill approval.received client.activity",
    },
    "Blueprints.kt": {"GET": "/api/cron/blueprints", "POST": "/api/cron/blueprints/instantiate"},
    "Speech.kt": {"POST": "/api/audio/transcribe /api/audio/speak", "WS": "/api/audio/transcribe-stream /api/audio/speak-stream"},
    "LiveVoiceApi.kt": {"GET": "/api/audio/elevenlabs/voices /api/audio/voice-live/status", "POST": "/api/audio/voice-live/session"},
    "AuthApi.kt": {"POST": "/api/webapp/socket-ticket"},
    "DashboardTerminal.kt": {"WS": "/api/console /api/pty"},
    "EnvironmentVariables.kt": {"GET": "/api/env", "PUT": "/api/env", "DELETE": "/api/env", "POST": "/api/env/reveal"},
    "HostTerminal.kt": {"WS": "/api/host-terminal"},
    "BoardEvents.kt": {"WS": "/api/plugins/kanban/events"},
    "PluginSettings.kt": {"RPC": "plugins.manage"},
    "BotDisplay.kt": {"RPC": "display.observe display.lease.acquire display.lease.release", "WS": "/api/display/ws"},
    "Documents.kt": {"GET": "/api/sessions/{session_id}/export /api/plugins/kanban/attachments/{attachment_id}",
                     "POST": "/api/sessions/import /api/plugins/kanban/tasks/{task_id}/attachments"},
    "OpsApi.kt": {"POST": "/api/cron/jobs/{job_id}/cancel"},
    "Archives.kt": {"GET": "/api/ops/backup/download", "POST": "/api/ops/import-upload"},
}


def route_key(method, route):
    return method, re.sub(r"\{[^}]+}", "{}", route)


def upstream(root):
    """Index registrations and their handler or declared parameter type without importing server code."""
    sources = [root / "plugins/kanban/dashboard/plugin_api.py", root / "plugins/hermes-achievements/dashboard/plugin_api.py",
               root / "hermes_cli/memory_oauth.py"]
    for folder in ("hermes_cli/web_routers", "tui_gateway/contracts"):
        if not (root / folder).is_dir():
            raise ValueError(f"Missing upstream source directory: {root / folder}")
        sources.extend(sorted((root / folder).glob("*.py")))
    found = {}
    for path in sources:
        if path.name.startswith("."):
            continue
        tree = ast.parse(path.read_text(), filename=str(path))
        for node in tree.body:
            if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
                for item in node.decorator_list:
                    if not isinstance(item, ast.Call) or not isinstance(item.func, ast.Attribute) or item.func.attr not in VERBS:
                        continue
                    first = item.args[0] if item.args else None
                    if not isinstance(first, ast.Constant) or not isinstance(first.value, str):
                        continue
                    route = first.value
                    if path.name == "plugin_api.py":
                        route = f"/api/plugins/{path.parents[1].name}" + route
                    if path.name == "memory_oauth.py":
                        route = "/api/memory/providers" + route
                    verb = "WS" if item.func.attr == "websocket" else item.func.attr.upper()
                    found[route_key(verb, route)] = (route, path.relative_to(root), ast.unparse(node.args))
            elif isinstance(node, ast.Expr):
                item = node.value
                if not isinstance(item, ast.Call) or not isinstance(item.func, ast.Name) or item.func.id not in ("canonical_method", "method"):
                    continue
                first = item.args[0] if item.args else None
                if not isinstance(first, ast.Constant) or not isinstance(first.value, str):
                    continue
                shape = ", ".join(ast.unparse(kw.value) for kw in item.keywords if kw.arg in ("params", "result"))
                found[route_key("RPC", first.value)] = (first.value, path.relative_to(root), shape)
    return found


def android():
    records = []
    for path in sorted((SOURCE / "management").glob("*.kt")):
        if path.name.startswith("."):
            continue
        for match in OP.finditer(path.read_text()):
            label, method, route = match.groups()
            records.append((method, route, path, label))
    for filename, verbs in INTERACTIVE.items():
        path, = SOURCE.rglob(filename)
        for verb, routes in verbs.items():
            records.extend((verb, route, path, None) for route in routes.split())
    return records


def inventory(registrations, release):
    records = android()
    missing = [f"{method} {route}" for method, route, _, _ in records if route_key(method, route) not in registrations]
    if missing:
        raise ValueError("Android entries missing from upstream declarations:\n" + "\n".join(sorted(set(missing))))
    rows = ["", "## Route inventory", "",
            "Each row links to the Android implementation and the upstream declaration in the pinned release. Multiple controls may share one route.",
            "", "| Method | Wire name | Android source | Hermes declaration |", "| --- | --- | --- | --- |"]
    for method, route, path in sorted({(method, route, path) for method, route, path, _ in records}):
        _, upstream_path, _ = registrations[route_key(method, route)]
        android_path = path.relative_to(ROOT)
        rows.append(f"| {method} | `{route}` | [{path.stem}](../../{android_path}) | "
                    f"[{upstream_path.name}](https://github.com/NousResearch/hermes-agent/blob/{release}/{upstream_path}) |")
    return "\n".join(rows) + "\n"


def compare(before, after):
    keys = set(before) | set(after)
    for key in sorted(keys):
        left, right = before.get(key), after.get(key)
        if left is None or right is None:
            change = "added" if left is None else "removed"
        elif left[2] != right[2]:
            change = "signature changed"
        else:
            continue
        print(f"{change}: {key[0]} {(right or left)[0]}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--hermes", type=Path, default=ROOT / "refs/hermes-agent")
    parser.add_argument("--compare", type=Path, help="Compare all indexed router and Gateway declarations with another checkout")
    parser.add_argument("--write", action="store_true", help="Refresh the inventory section after reviewing source changes")
    args = parser.parse_args()
    base = upstream(args.hermes)
    if args.compare:
        compare(base, upstream(args.compare))
    current = MATRIX.read_text()
    overview, marker, _ = current.partition(MARKER)
    if not marker:
        raise ValueError("Coverage matrix is missing its inventory marker")
    pinned = re.search(r"server baseline is \[Hermes [^]]+\]\(https://github.com/NousResearch/hermes-agent/tree/([^ )]+)\)", overview)
    if pinned is None:
        raise ValueError("Coverage matrix must name the pinned Hermes baseline")
    wanted = overview + marker + "\n" + inventory(base, pinned.group(1))
    if args.write:
        MATRIX.write_text(wanted)
    elif wanted != current:
        sys.stdout.writelines(difflib.unified_diff(current.splitlines(True), wanted.splitlines(True),
                                                   fromfile="checked in", tofile="from source"))
        return 1
    print(f"Verified {len({route_key(m, r) for m, r, _, _ in android()})} mobile route contracts.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, SyntaxError, ValueError) as error:
        sys.exit(str(error))
