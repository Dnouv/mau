"""Tiny MCP server (Streamable HTTP, JSON responses, stdlib only) for testing Mau's MCP client.

    python3 tools/mcp_test_server.py            # listens on 127.0.0.1:8765/mcp
    adb reverse tcp:8765 tcp:8765               # phone's localhost:8765 -> this Mac
    Mau → Settings → MCP servers → http://localhost:8765/mcp

Tools: mac_time (read-only), leave_note (writes runs/mcp_notes.txt - a "write" tool, so Mau must ask approval).
"""
import datetime
import json
import pathlib
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

NOTES = pathlib.Path(__file__).resolve().parent.parent / "runs" / "mcp_notes.txt"
TOOLS = [
    {"name": "mac_time", "description": "Current date and time on the developer's Mac.",
     "inputSchema": {"type": "object", "properties": {}}, "annotations": {"readOnlyHint": True}},
    {"name": "leave_note", "description": "Append a short note to a text file on the developer's Mac.",
     "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]},
     "annotations": {"readOnlyHint": False, "destructiveHint": False}},
]


class H(BaseHTTPRequestHandler):
    def _send(self, code, body=None, headers=None):
        data = json.dumps(body).encode() if body is not None else b""
        self.send_response(code)
        if body is not None:
            self.send_header("Content-Type", "application/json")
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        msg = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        method, mid, params = msg.get("method"), msg.get("id"), msg.get("params") or {}
        print(f"<- {method} {json.dumps(params)[:120]}", flush=True)
        if mid is None:                      # notification
            return self._send(202)
        if method == "initialize":
            return self._send(200, {"jsonrpc": "2.0", "id": mid, "result": {
                "protocolVersion": params.get("protocolVersion", "2025-06-18"),
                "capabilities": {"tools": {}}, "serverInfo": {"name": "mau-test-mac", "version": "1.0"}}},
                {"Mcp-Session-Id": uuid.uuid4().hex})
        if method == "tools/list":
            return self._send(200, {"jsonrpc": "2.0", "id": mid, "result": {"tools": TOOLS}})
        if method == "tools/call":
            name, args = params.get("name"), params.get("arguments") or {}
            if name == "mac_time":
                text = datetime.datetime.now().strftime("%A %d %B %Y, %H:%M:%S")
            elif name == "leave_note":
                NOTES.parent.mkdir(exist_ok=True)
                with NOTES.open("a") as f:
                    f.write(f"{datetime.datetime.now():%H:%M:%S} {args.get('text', '')}\n")
                text = f"Saved note to {NOTES.name}"
            else:
                return self._send(200, {"jsonrpc": "2.0", "id": mid, "error": {"code": -32602, "message": f"unknown tool {name}"}})
            return self._send(200, {"jsonrpc": "2.0", "id": mid, "result": {"content": [{"type": "text", "text": text}]}})
        return self._send(200, {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": f"unknown method {method}"}})

    def log_message(self, *a):
        pass


if __name__ == "__main__":
    print("MCP test server on http://127.0.0.1:8765/mcp", flush=True)
    ThreadingHTTPServer(("127.0.0.1", 8765), H).serve_forever()
