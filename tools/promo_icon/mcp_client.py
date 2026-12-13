"""通过 Blender 官方 MCP 插件（Blender Lab「MCP」扩展）的 bridge socket 执行 Python。

协议（读自扩展源码 mcp_to_blender_server.py）：
    request  = json.dumps({"type": "execute", "code": <python>, "strict_json": true}) + b"\\0"
    response = json.dumps({"status": "ok"|"error", "result": {...}, "stdout": ..., "stderr": ...}) + b"\\0"

被执行代码必须把结果写进 `result` 字典变量。

用法：
    python tools/promo_icon/mcp_client.py tools/promo_icon/blender_build.py [timeout]
"""

import json
import socket
import sys

HOST = "localhost"
PORT = 9876


def call(code, strict=True, timeout=600):
    sock = socket.create_connection((HOST, PORT), timeout=timeout)
    payload = {"type": "execute", "code": code, "strict_json": strict}
    sock.sendall((json.dumps(payload) + "\0").encode("utf-8"))
    buf = b""
    sock.settimeout(timeout)
    while b"\0" not in buf:
        chunk = sock.recv(65536)
        if not chunk:
            break
        buf += chunk
    sock.close()
    return json.loads(buf.rstrip(b"\0").decode("utf-8"))


def run_file(path, timeout=600):
    with open(path, "r", encoding="utf-8") as handle:
        code = handle.read()
    return call(code, timeout=timeout)


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print("usage: mcp_client.py <python_file> [timeout]")
        raise SystemExit(2)
    t = float(sys.argv[2]) if len(sys.argv) > 2 else 600.0
    response = run_file(sys.argv[1], timeout=t)
    print(json.dumps(response, indent=2, ensure_ascii=False))
    raise SystemExit(0 if response.get("status") == "ok" else 1)
