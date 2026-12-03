"""Offline integration check for the official V2 server, plugin, and App tool adapter.

The fake model uses only loopback endpoints. It verifies that V2 executes a real
registered phone tool and feeds the result into a second model request.
"""
import argparse
import base64
import json
import os
import pathlib
import queue
import re
import secrets
import shutil
import subprocess
import tempfile
import textwrap
import threading
import time
import urllib.request
import urllib.parse
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class FixtureState:
    def __init__(self):
        self.model_requests = []
        self.phone_requests = []
        self.lock = threading.Lock()


def json_response(handler, status, value):
    body = json.dumps(value, ensure_ascii=False).encode("utf-8")
    handler.send_response(status)
    handler.send_header("Content-Type", "application/json; charset=utf-8")
    handler.send_header("Content-Length", str(len(body)))
    handler.end_headers()
    handler.wfile.write(body)


def provider(handler, state):
    length = int(handler.headers.get("Content-Length", "0"))
    body = json.loads(handler.rfile.read(length) or b"{}")
    with state.lock:
        state.model_requests.append(body)
        index = len(state.model_requests)
    messages = body.get("messages") or []
    has_tool_result = any(item.get("role") in ("tool", "function") for item in messages)
    events = []
    if not has_tool_result and index == 1:
        events.append({
            "choices": [{
                "index": 0,
                "delta": {
                    "role": "assistant",
                    "tool_calls": [{
                        "index": 0,
                        "id": "call_phone_screen",
                        "type": "function",
                        "function": {"name": "phone_get_screen", "arguments": "{}"},
                    }],
                },
                "finish_reason": None,
            }],
        })
        events.append({"choices": [{"index": 0, "delta": {}, "finish_reason": "tool_calls"}]})
    else:
        for piece in ("PHONE_", "V2_", "TOOL_OK"):
            events.append({"choices": [{"index": 0, "delta": {"content": piece}, "finish_reason": None}]})
        events.append({"choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}]})
    handler.send_response(200)
    handler.send_header("Content-Type", "text/event-stream")
    handler.send_header("Cache-Control", "no-cache")
    handler.end_headers()
    for event in events:
        handler.wfile.write(("data: " + json.dumps(event, ensure_ascii=False) + "\n\n").encode("utf-8"))
    handler.wfile.write(b"data: [DONE]\n\n")
    handler.wfile.flush()


def phone(handler, state):
    length = int(handler.headers.get("Content-Length", "0"))
    body = json.loads(handler.rfile.read(length) or b"{}")
    token = handler.headers.get("X-Phone-Use-Token")
    with state.lock:
        state.phone_requests.append({"token": token, "body": body})
    if token != "fixture-phone-token":
        json_response(handler, 401, {"ok": False, "error": "bad token"})
        return
    if body.get("action") != "screen":
        json_response(handler, 400, {"ok": False, "error": "unexpected action"})
        return
    json_response(handler, 200, {
        "ok": True,
        "backend": "fixture",
        "screen": {"package": "fixture.app", "nodes": [{"text": "V2_TOOL_FIXTURE"}]},
    })


def make_handler(state):
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            if self.path == "/v1/chat/completions":
                provider(self, state)
            elif self.path == "/tool":
                phone(self, state)
            else:
                json_response(self, 404, {"error": "not found"})

        def log_message(self, fmt, *args):
            return

    return Handler


def start_http(state):
    server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(state))
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server


def extract_phone_tools(root):
    runtime = (root / "app/src/main/java/io/github/iamsbbushi/pocketagent/OpenCodeRuntime.java").read_text(encoding="utf-8")
    match = re.search(r'private static final String PHONE_TOOLS = """\s*\n(.*?)\n\s*""";', runtime, re.S)
    if not match:
        raise RuntimeError("PHONE_TOOLS source not found")
    return textwrap.dedent(match.group(1)) + "\n"


def prepare_project(root, folder):
    project = folder / "project"
    home = folder / "home"
    config = project / ".opencode"
    for item in (
        project,
        config / "tools",
        config / "plugins",
        home / "data",
        home / "config",
        home / "cache",
        home / "state",
        folder / "tmp",
    ):
        item.mkdir(parents=True, exist_ok=True)
    (config / "tools/phone.ts").write_text(extract_phone_tools(root), encoding="utf-8")
    assets = root / "app/src/main/assets"
    for name in ("memory", "skills", "vision", "android", "network"):
        shutil.copy2(assets / f"{name}-tools.ts", config / "tools" / f"{name}.ts")
    for name in ("phone-policy.mjs", "native-stream-events.mjs", "native-v2-plugin.mjs"):
        shutil.copy2(assets / name, config / name)
    (config / "plugins/native-stream.ts").write_text(
        "export { default } from '../native-v2-plugin.mjs'\n", encoding="utf-8"
    )
    (config / "plugins/phone-guard.ts").write_text(
        "export default { id: 'phone.legacy-guard-entry', setup() {} }\n", encoding="utf-8"
    )
    with zipfile.ZipFile(assets / "opencode-bootstrap-1.18.34.zip") as archive:
        base = config.resolve()
        for member in archive.infolist():
            target = (config / member.filename).resolve()
            if not target.is_relative_to(base):
                raise RuntimeError("unsafe bootstrap path")
        archive.extractall(config)
    return project, home


def write_config(project, provider_url):
    config = {
        "$schema": "https://opencode.ai/config.json",
        "model": "fixture/fake",
        "providers": {
            "fixture": {
                "name": "Loopback fixture",
                "env": ["FIXTURE_API_KEY"],
                "package": "@opencode/ai/providers/openai-compatible",
                "settings": {"baseURL": provider_url + "/v1"},
                "models": {
                    "fake": {
                        "name": "Fake",
                        "capabilities": {
                            "tools": True,
                            "input": ["text"],
                            "output": ["text"],
                            "reasoning": {"supported": False},
                            "temperature": True,
                        },
                        "limit": {"context": 32000, "output": 4096},
                    }
                },
            }
        },
        "permission": {"*": "allow"},
        "lsp": False,
        "formatter": False,
    }
    (project / "opencode.jsonc").write_text(json.dumps(config), encoding="utf-8")
    (project / "AGENTS.md").write_text(
        "Use phone_get_screen when asked. Report only the tool's actual result.\n", encoding="utf-8"
    )


def wait_url(process, lines):
    pending = queue.Queue()

    def reader():
        for line in process.stdout:
            lines.append(line)
            pending.put(line)
        pending.put(None)

    threading.Thread(target=reader, daemon=True).start()
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        try:
            line = pending.get(timeout=1)
        except queue.Empty:
            continue
        if line is None:
            break
        try:
            value = json.loads(line)
        except Exception:
            continue
        url = value.get("url")
        if isinstance(url, str) and url.startswith("http://127.0.0.1:"):
            return url
    raise RuntimeError("V2 server did not report readiness: " + "".join(lines)[-3000:])


def api_get(url, password, project, path):
    request = urllib.request.Request(
        url + path,
        headers={
            "Authorization": "Basic " + base64.b64encode(("opencode:" + password).encode()).decode(),
            "x-opencode-directory": urllib.parse.quote(str(project), safe=""),
        },
    )
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(request, timeout=20) as response:
        return json.loads(response.read())


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--opencode", required=True, type=pathlib.Path)
    parser.add_argument("--report", type=pathlib.Path)
    args = parser.parse_args()
    root = pathlib.Path(__file__).resolve().parents[1]
    folder = pathlib.Path(tempfile.mkdtemp(prefix="opencode-v2-tool-"))
    state = FixtureState()
    httpd = start_http(state)
    password = secrets.token_hex(24)
    server_process = None
    lines = []
    try:
        project, home = prepare_project(root, folder)
        write_config(project, f"http://127.0.0.1:{httpd.server_port}")
        env = os.environ.copy()
        env.update({
            "HOME": str(home),
            "USERPROFILE": str(home),
            "XDG_DATA_HOME": str(home / "data"),
            "XDG_CONFIG_HOME": str(home / "config"),
            "XDG_CACHE_HOME": str(home / "cache"),
            "XDG_STATE_HOME": str(home / "state"),
            "TMPDIR": str(folder / "tmp"),
            "OPENCODE_DB": str(folder / "v2.db"),
            "OPENCODE_PASSWORD": password,
            "OPENCODE_DISABLE_MODELS_FETCH": "1",
            "OPENCODE_DISABLE_AUTOUPDATE": "1",
            "OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER": "1",
            "OPENCODE_DISABLE_FFF": "1",
            "FIXTURE_API_KEY": "fixture-key",
            "PHONE_USE_ENABLED": "1",
            "PHONE_WORKSPACE_ENABLED": "1",
            "PHONE_OCR_ENABLED": "0",
            "PHONE_SEARCH_ENABLED": "1",
            "PHONE_MEMORY_ENABLED": "1",
            "PHONE_SKILLS_ENABLED": "1",
            "PHONE_SKILL_NAMES": "[]",
            "PHONE_USE_TOKEN": "fixture-phone-token",
            "PHONE_STREAM_TOKEN": "fixture-stream-token",
            "PHONE_USE_URL": f"http://127.0.0.1:{httpd.server_port}/tool",
            "PHONE_WORKSPACE_DIR": str(project),
            "PWD": str(project),
            "NO_COLOR": "1",
        })
        for key in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy"):
            env.pop(key, None)
        server_process = subprocess.Popen(
            [str(args.opencode), "serve", "--hostname", "127.0.0.1", "--port", "0", "--stdio"],
            cwd=project,
            env=env,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        url = wait_url(server_process, lines)
        config_snapshot = api_get(url, password, project, "/api/config")
        model_snapshot = api_get(url, password, project, "/api/model")
        command = [
            str(args.opencode), "run",
            "--server", url,
            "--title", "Phone Use",
            "--format", "json",
            "--model", "fixture/fake",
            "--auto",
            "--thinking",
        ]
        completed = subprocess.run(
            command,
            cwd=project,
            env=env,
            input="Call phone_get_screen once, then report its actual result.",
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=120,
        )
        events = []
        for line in completed.stdout.splitlines():
            try:
                events.append(json.loads(line))
            except Exception:
                pass
        stream_events = []
        for line in lines:
            try:
                value = json.loads(line)
                if value.get("type") == "phone_stream_event":
                    stream_events.append(value.get("event") or {})
            except Exception:
                pass
        text = "".join(
            event.get("part", {}).get("text", "")
            for event in events if event.get("type") == "text"
        )
        tool_events = [
            event for event in events
            if event.get("type") == "tool_use"
            and event.get("part", {}).get("tool") == "phone_get_screen"
        ]
        report = {
            "server": url,
            "client_exit": completed.returncode,
            "text": text,
            "tool_events": tool_events,
            "events": events,
            "stream_events": stream_events,
            "stream_event_count": len(stream_events),
            "config_has_fixture": "fixture" in json.dumps(config_snapshot),
            "config_snapshot": config_snapshot,
            "model_snapshot": model_snapshot,
            "model_requests": len(state.model_requests),
            "phone_requests": state.phone_requests,
            "stdout_tail": completed.stdout[-8000:],
            "stderr_tail": completed.stderr[-3000:],
            "server_tail": "".join(lines)[-5000:],
        }
        if args.report:
            args.report.parent.mkdir(parents=True, exist_ok=True)
            args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        print(json.dumps({
            "client_exit": completed.returncode,
            "text": text,
            "model_requests": len(state.model_requests),
            "phone_requests": len(state.phone_requests),
            "tool_events": len(tool_events),
        }, ensure_ascii=False))
        if completed.returncode != 0:
            raise SystemExit(completed.returncode)
        if "PHONE_V2_TOOL_OK" not in text:
            raise SystemExit("final assistant text missing")
        if len(state.model_requests) < 2:
            raise SystemExit("tool result was not sent back to the model")
        if len(state.phone_requests) != 1:
            raise SystemExit("phone endpoint was not called exactly once")
        if not tool_events:
            raise SystemExit("phone tool event missing")
        if not any(
            event.get("type") == "message.part.delta"
            and event.get("properties", {}).get("field") == "text"
            and event.get("properties", {}).get("delta")
            for event in stream_events
        ):
            raise SystemExit("V2 native stream delta missing")
        if not any(
            event.get("type") == "message.part.updated"
            and event.get("properties", {}).get("part", {}).get("type") == "tool"
            and event.get("properties", {}).get("part", {}).get("state", {}).get("status") == "completed"
            for event in stream_events
        ):
            raise SystemExit("V2 native completed-tool event missing")
    finally:
        httpd.shutdown()
        httpd.server_close()
        if server_process is not None:
            try:
                server_process.stdin.close()
                server_process.wait(timeout=10)
            except Exception:
                server_process.kill()
                server_process.wait(timeout=10)
        shutil.rmtree(folder, ignore_errors=True)


if __name__ == "__main__":
    main()
