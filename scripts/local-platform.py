"""Start the local inspection stack from a private, persistent macOS profile."""
import argparse
from datetime import datetime
import fcntl
import json
import os
from pathlib import Path
import socket
import subprocess
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
HOME = Path(os.environ.get("INSPECTION_HOME", Path.home() / "Library/Application Support/Inspection")).expanduser().resolve()
PLATFORM = HOME / "platform"
BRIDGE = HOME / "bridge"
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def config(name):
    path = (PLATFORM if name == "backend" else BRIDGE) / "config" / (name + ".json")
    if not path.is_file() or path.stat().st_mode & 0o077:
        raise SystemExit(f"需要本机配置 {path}，权限 600")
    return json.loads(path.read_text())


def listening(host, port):
    try:
        with socket.create_connection((host, port), timeout=1):
            return True
    except OSError:
        return False


def probe(url, token=None):
    headers = {"Authorization": "Bearer " + token} if token else {}
    with HTTP.open(urllib.request.Request(url, headers=headers), timeout=3) as res:
        return json.load(res)


def service(name, port, check, args, cwd, env, status):
    host = "127.0.0.1"
    proc = None
    log = (BRIDGE if name == "bridge" else PLATFORM) / "logs" / (name + ".log")
    if not listening(host, port) and not status:
        with log.open("ab") as out:
            proc = subprocess.Popen(args, cwd=cwd, env={**os.environ, **env}, start_new_session=True,
                                    stdin=subprocess.DEVNULL, stdout=out, stderr=out)
        (HOME / "run" / (name + ".pid")).write_text(str(proc.pid))
    deadline = time.monotonic() + (120 if proc else 0)
    while True:
        try:
            if check():
                print(f"{name} {host}:{port} {'已启动' if proc else '正常'}", flush=True)
                return
        except (OSError, ValueError):
            pass
        if time.monotonic() >= deadline or (proc and proc.poll() is not None):
            raise SystemExit(f"{name} 未通过健康检查，请检查端口 {port} 和 {log}")
        time.sleep(0.5)


def lan(status):
    # Only use explicitly configured interfaces and their existing robot IP allowlists.
    active = False
    for conf in sorted((BRIDGE / "config").glob("bridge-*.conf")):
        addr, = [line.split()[1] for line in conf.read_text().splitlines() if line.startswith("Listen ")]
        host, port = addr.rsplit(":", 1)
        with socket.socket() as sock:
            try:
                sock.bind((host, 0))
            except OSError:
                continue
        if not listening(host, int(port)) and not status:
            subprocess.run(["/usr/sbin/httpd", "-f", str(conf), "-k", "start"], check=True)
        if not listening(host, int(port)):
            raise SystemExit(f"局域网入口未启动 {addr}")
        print(f"局域网入口 {addr} 已监听")
        active = True
    if not active:
        raise SystemExit("本机地址未匹配任何 Bridge 局域网配置。请检查 Wi-Fi 和 bridge/config/bridge-*.conf。")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--status", action="store_true")
    parser.add_argument("--bridge-only", action="store_true")
    args = parser.parse_args()
    os.umask(0o077)
    for folder in ("platform/logs", "bridge/logs", "run"):
        (HOME / folder).mkdir(parents=True, exist_ok=True)
    lock = (HOME / "run" / "startup.lock").open("a")
    fcntl.flock(lock, fcntl.LOCK_EX)
    backend = config("backend")
    devices = config("device")
    options = config("bridge")
    if not (BRIDGE / "data" / "inspection-bridge.db").is_file():
        raise SystemExit("缺少已迁移的 inspection-bridge.db，取消启动以免误用空库")
    if not devices or not all(devices.values()) or not backend.get("APP_ROBOT_BRIDGE_ADMIN_TOKEN") or not backend.get("APP_ROBOT_BRIDGE_PLATFORM_TOKEN"):
        raise SystemExit("缺少 Bridge 凭据")
    admin = backend["APP_ROBOT_BRIDGE_ADMIN_TOKEN"]
    bridge = {
        **options,
        "PLATFORM_BASE_URL": "http://127.0.0.1:18083",
        "PLATFORM_BEARER_TOKEN": backend["APP_ROBOT_BRIDGE_PLATFORM_TOKEN"],
        "BRIDGE_API_TOKEN": admin,
        "ROBOT_AUTH_TOKENS_JSON": json.dumps(devices),
        "INSPECTION_BRIDGE_STORAGE_ROOT": str(BRIDGE / "storage"),
        "ROBOT_BRIDGE_STORAGE_PATH": str(BRIDGE / "data" / "inspection-bridge.db"),
        **{f"BRIDGE_{kind}_UPLOAD_TEMP_DIR": str(BRIDGE / "staging" / kind.lower())
           for kind in ("MAP", "SCENE", "INSPECTION_IMAGE")},
    }
    service("bridge", 18081,
            lambda: probe("http://127.0.0.1:18081/bridge/v1/health", admin) == {"ok": True, "robots": sorted(devices)},
            [BRIDGE / "venv/bin/python", "-m", "uvicorn", "app.main:app", "--host", "127.0.0.1",
             "--port", "18081", "--no-access-log"], ROOT / "integration/robot-bridge", bridge, args.status)
    if not args.bridge_only:
        mvn = Path(backend["MAVEN_HOME"]) / "bin/mvn" if backend.get("MAVEN_HOME") else "mvn"
        service("backend", 18083,
                lambda: probe("http://127.0.0.1:18083/api/v1/health")["data"]["ok"],
                [mvn, "spring-boot:test-run"], ROOT / "backend", backend, args.status)
        service("web", 15175,
                lambda: probe("http://127.0.0.1:15175/api/v1/health")["data"]["ok"],
                ["npm", "run", "dev", "--", "--host", "127.0.0.1", "--port", "15175", "--strictPort"],
                ROOT / "frontend/web", {"INSPECTION_DEV_BACKEND": "http://127.0.0.1:18083"}, args.status)
    lan(args.status)
    if args.status:
        for device in devices:
            info = probe(f"http://127.0.0.1:18081/bridge/v1/robots/{device}", admin)
            stamp = info.get("lastSeen")
            seen = datetime.fromisoformat(stamp.replace("Z", "+00:00")).astimezone() if stamp else "无"
            print(device, "在线" if info.get("online") else "离线", "最近心跳", seen)


if __name__ == "__main__":
    main()
