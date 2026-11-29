import argparse
import base64
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import re
import ssl
import subprocess
import tempfile
import threading
import time
import xml.etree.ElementTree as ET


APP_ID = "io.github.zinohome.selkiesdesk"
AUTHORIZATION = "Basic " + base64.b64encode(b"desk:desk123").decode()
authenticated = threading.Event()
unavailable = threading.Event()
magpie_unavailable = threading.Event()
magpie_keyed_path = "/magpie/keyed?k=magpie%2Bfixture"


class DesktopFixture(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/certificate":
            self.page("TLS fixture connected")
            return
        if self.path == "/parity/download":
            if self.headers.get("Authorization") != AUTHORIZATION:
                self.send_error(401)
                return
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Disposition", 'attachment; filename="selkies-parity.txt"')
            self.end_headers()
            self.wfile.write(b"authenticated remote download")
            return
        if self.path == "/magpie/plain":
            self.page("Magpie plain fixture connected")
            return
        if self.path in ("/magpie/login/alpha", "/magpie/login/bravo"):
            account = self.path.rsplit("/", 1)[-1]
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Set-Cookie", f"account={account}; Max-Age=86400; Path=/; HttpOnly")
            self.end_headers()
            self.wfile.write(f"""
                <script>
                localStorage.setItem('account', '{account}');
                location.replace('/magpie/account');
                </script>
            """.encode())
            return
        if self.path == "/magpie/account":
            account = self.headers.get("Cookie", "").removeprefix("account=")
            if account not in ("alpha", "bravo"):
                self.page("Magpie signed out", """
                    <meta name="viewport" content="width=device-width,initial-scale=1">
                    <p><a style="display:block;padding:16px" href="/magpie/login/alpha">Sign in as alpha</a></p>
                    <p><a style="display:block;padding:16px" href="/magpie/login/bravo">Sign in as bravo</a></p>
                """)
            else:
                self.page(f"Cookie: {account}", """
                    <p id="storage"></p><button onclick="this.textContent = 'Unsent draft'">Start draft</button>
                    <script>document.querySelector('#storage').textContent =
                        'Storage: ' + localStorage.getItem('account');</script>
                """)
            return
        if self.path.startswith("/magpie/keyed"):
            if self.path != magpie_keyed_path or magpie_unavailable.is_set():
                self.send_error(401)
            else:
                self.page("Magpie keyed fixture connected")
            return
        if self.path not in ("/desktop", "/parity"):
            self.send_error(404)
            return
        if unavailable.is_set():
            self.send_error(503)
            return
        if self.headers.get("Authorization") != AUTHORIZATION:
            self.send_response(401)
            self.send_header("WWW-Authenticate", 'Basic realm="Desk fixture"')
            self.end_headers()
            return
        authenticated.set()
        if self.path == "/parity":
            self.page("Parity fixture", """
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <p id="video"></p><p id="paste"></p>
                <p><button onclick="navigator.clipboard.writeText('fixture clipboard')">Send fixture clipboard</button></p>
                <p><a href="/parity/download">Download fixture file</a></p>
                <p><a id="blob-file" download="selkies-blob.txt">Download blob fixture</a></p>
                <script>
                    document.querySelector('#blob-file').href = URL.createObjectURL(
                        new Blob(['browser generated file'], {type: 'text/plain'}));
                    const prefix = (location.origin + location.pathname).replace(/[^a-zA-Z0-9._-]/g, '_');
                    document.querySelector('#video').textContent =
                        'Video: ' + localStorage.getItem(prefix + '_encoder') + ' / ' +
                        localStorage.getItem(prefix + '_framerate');
                    document.addEventListener('paste', event => {
                        document.querySelector('#paste').textContent = 'Received: ' + event.clipboardData.getData('text/plain');
                    });
                </script>
            """)
            return
        self.page("Desk fixture connected", """
            <button onclick="this.textContent = 'Desk draft in progress'">Start desk draft</button>
        """)

    def page(self, title, body=""):
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.end_headers()
        self.wfile.write(f"<h1>{title}</h1>{body}".encode())

    def log_message(self, *_):
        pass


class Emulator:
    def __init__(self, adb, serial):
        self.command = [adb, "-s", serial]

    def run(self, *arguments):
        return subprocess.check_output([*self.command, *arguments], text=True, timeout=45)

    def shell(self, *arguments):
        return self.run("shell", *arguments)

    def launch(self):
        self.shell("am", "start", "-W", "-n", f"{APP_ID}/.MainActivity")

    def find(self, text, timeout=25, widget_class=None):
        choices = (text,) if isinstance(text, str) else text
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                dump = self.shell("uiautomator", "dump", "--compressed", "/data/local/tmp/selkies-desk-smoke.xml")
            except subprocess.CalledProcessError as error:
                if error.returncode != 137:
                    raise
                time.sleep(0.25)
                continue
            if "dumped to" in dump:
                tree = ET.fromstring(self.run("exec-out", "cat", "/data/local/tmp/selkies-desk-smoke.xml"))
                for node in tree.iter("node"):
                    if widget_class and node.get("class") != widget_class:
                        continue
                    values = (node.get("text", ""), node.get("content-desc", ""))
                    if isinstance(text, re.Pattern) and any(text.fullmatch(value) for value in values):
                        return node
                    if not isinstance(text, re.Pattern) and any(value in choices for value in values):
                        return node
            time.sleep(0.25)
        raise AssertionError(f"Missing {text!r}")

    def center(self, text, widget_class=None):
        bounds = self.find(text, widget_class=widget_class).get("bounds")
        left, top, right, bottom = map(int, re.findall(r"\d+", bounds))
        return ((left + right) // 2, (top + bottom) // 2)

    def tap(self, text, widget_class=None):
        self.shell("input", "tap", *map(str, self.center(text, widget_class)))

    def type(self, label, text):
        self.tap(label)
        self.shell("input", "text", text)

    def search(self, name):
        self.type("搜索连接", name)
        self.shell("input", "keyevent", "KEYCODE_BACK")

    def open_connection(self, name):
        self.tap(name, widget_class="android.widget.TextView")

    def checked(self, label):
        self.find(label)
        tree = ET.fromstring(self.run("exec-out", "cat", "/data/local/tmp/selkies-desk-smoke.xml"))
        return next(node.get("checked") == "true" for node in tree.iter("node")
                    if node.get("checkable") == "true" and
                    any(child.get("text") == label for child in node.iter("node")))


def smoke(emulator, port):
    emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.tap("新建连接")
        emulator.type("连接名称", f"DeskFixture{port}")
        emulator.type("Selkies 地址", f"http://127.0.0.1:{port}/desktop")
        emulator.shell("input", "keyevent", "4")
        emulator.tap("保存连接")
        emulator.type("搜索连接", "no-such-connection")
        emulator.find("没有匹配的连接")
        emulator.tap("清除")
        emulator.shell("input", "keyevent", "4")
        emulator.search(f"DeskFixture{port}")
        emulator.tap(f"编辑 DeskFixture{port}")
        emulator.tap("连接后进入全屏")
        assert emulator.checked("连接后进入全屏"), "Fullscreen option did not turn on"
        emulator.tap("保存连接")
        emulator.find(f"编辑 DeskFixture{port}")
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.search(f"DeskFixture{port}")
        emulator.open_connection(f"DeskFixture{port}")
        emulator.find("登录远程桌面")
        emulator.type("用户名", "desk")
        emulator.type("密码", "desk123")
        emulator.shell("input", "keyevent", "4")
        emulator.tap("登录")
        assert authenticated.wait(15), "The fixture did not receive valid HTTP Basic credentials"
        emulator.find("Desk fixture connected")
        fullscreen = emulator.find(("全屏会话操作", "Got it"))
        if fullscreen.get("text") == "Got it":
            emulator.tap("Got it")
        emulator.shell("wm", "user-rotation", "lock", "1")
        emulator.find("全屏会话操作")
        emulator.find("Desk fixture connected")
        ball_x, ball_y = emulator.center("全屏会话操作")
        hierarchy = ET.fromstring(emulator.run("exec-out", "cat", "/data/local/tmp/selkies-desk-smoke.xml"))
        _, _, width, _ = map(int, re.findall(r"\d+", hierarchy[0].get("bounds")))
        drag_left = ball_x >= width / 2
        target_x = 52 if drag_left else width - 52
        emulator.shell("input", "swipe", *map(str, (ball_x, ball_y, target_x, ball_y, 600)))
        moved_x, _ = emulator.center("全屏会话操作")
        assert (moved_x < width / 2) == drag_left, "Assist ball did not snap to the opposite edge"
        emulator.tap("全屏会话操作")
        emulator.tap("退出全屏")
        emulator.tap("全屏")
        restored_x, _ = emulator.center("全屏会话操作")
        assert abs(restored_x - moved_x) < 8, "Assist ball did not keep its position"
        emulator.shell("input", "keyevent", "KEYCODE_BACK")
        emulator.shell("input", "keyevent", "KEYCODE_HOME")
        emulator.launch()
        emulator.find("Desk fixture connected")
        emulator.tap("Start desk draft")
        emulator.find("Desk draft in progress")
        emulator.shell("input", "keyevent", "KEYCODE_BACK")
        emulator.find("搜索连接")
        emulator.open_connection(f"DeskFixture{port}")
        emulator.find("Desk draft in progress", timeout=12)
        emulator.shell("input", "keyevent", "KEYCODE_BACK")
        emulator.tap("返回当前会话")
        emulator.find("Desk draft in progress")
        unavailable.set()
        emulator.tap("重连")
        emulator.find("服务器返回 HTTP 503。")
        unavailable.clear()
        emulator.tap("重连")
        emulator.find("Desk fixture connected")
        emulator.run("reverse", "--remove", f"tcp:{port}")
        emulator.tap("重连")
        emulator.find("停止自动重连")
        emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
        emulator.find("Desk fixture connected", timeout=40)
        print("PASS: search, saved fullscreen, HTTP Basic login, rotation, foreground and connection-list resume, HTTP 503 recovery, network auto-reconnect")
    finally:
        emulator.shell("wm", "user-rotation", "free")
        emulator.run("reverse", "--remove", f"tcp:{port}")


def parity_smoke(emulator, port):
    name = f"Parity{port}"
    remote_path = "/sdcard/Download/selkies-parity.txt"
    blob_path = "/sdcard/Download/selkies-blob.txt"
    emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        emulator.shell("rm", "-f", remote_path, blob_path)
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.tap("新建连接")
        emulator.type("连接名称", name)
        emulator.type("Selkies 地址", f"http://127.0.0.1:{port}/parity")
        emulator.shell("input", "keyevent", "4")
        emulator.tap("保存连接")
        emulator.search(name)
        emulator.open_connection(name)
        emulator.type("用户名", "desk")
        emulator.type("密码", "desk123")
        emulator.shell("input", "keyevent", "4")
        emulator.tap("记住密码（Android Keystore 加密）")
        emulator.tap("登录")
        emulator.find("Video: h264enc / 45")
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.search(name)
        emulator.open_connection(name)
        emulator.find("Video: h264enc / 45")
        emulator.tap("Send fixture clipboard")
        emulator.tap("会话选项")
        emulator.tap("远端剪贴板 → 本机")
        emulator.tap("会话选项")
        emulator.tap("本机剪贴板 → 远端")
        emulator.find("Received: fixture clipboard")
        for label, path, expected in (
            ("Download fixture file", remote_path, "authenticated remote download"),
            ("Download blob fixture", blob_path, "browser generated file"),
        ):
            emulator.tap(label)
            emulator.tap(("Save", "SAVE"))
            deadline = time.monotonic() + 20
            while time.monotonic() < deadline:
                if emulator.shell("sh", "-c", f"'test -s {path} && cat {path} || true'") == expected:
                    break
                time.sleep(0.5)
            else:
                raise AssertionError(f"Downloaded document {path} not found or contents did not match")
        print("PASS: video settings before page scripts, remembered Basic authentication after restart, clipboard round trip, authenticated and blob downloads")
    finally:
        emulator.run("reverse", "--remove", f"tcp:{port}")
        emulator.shell("rm", "-f", remote_path, blob_path)


def certificate_smoke(emulator, server, tls, replacement):
    port = server.server_port
    name = f"TLSFixture{port}"
    emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.tap("新建连接")
        emulator.type("连接名称", name)
        emulator.type("Selkies 地址", f"https://127.0.0.1:{port}/certificate")
        emulator.shell("input", "keyevent", "4")
        emulator.tap("保存连接")
        emulator.search(name)
        emulator.open_connection(name)
        emulator.find("信任服务器证书？")
        fingerprint = re.compile(r"指纹：([0-9a-f]{64})")
        original = emulator.find(fingerprint).get("text")
        emulator.tap("信任")
        emulator.find("TLS fixture connected")
        emulator.tap("重连")
        emulator.find("TLS fixture connected")
        tls.load_cert_chain(*replacement)
        emulator.tap("重连")
        emulator.find("服务器证书已变更")
        assert emulator.find(fingerprint).get("text") != original
        emulator.tap("拒绝")
        emulator.find("已拒绝服务器证书。")
        print("PASS: self-signed TLS trust, same-certificate reconnect and changed-certificate rejection")
    finally:
        emulator.run("reverse", "--remove", f"tcp:{port}")


def magpie_smoke(emulator, port, inspect_debug_storage):
    emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        plain = f"MagpiePlain{port}"
        keyed = f"MagpieKeyed{port}"
        for name, path in ((plain, "/magpie/plain"), (keyed, magpie_keyed_path)):
            emulator.tap("新建连接")
            emulator.tap("Magpie")
            emulator.type("连接名称", name)
            emulator.type("Magpie 地址", f"http://127.0.0.1:{port}{path}")
            emulator.shell("input", "keyevent", "4")
            emulator.tap("保存连接")
            emulator.search(name)
            emulator.find(f"编辑 {name}")
            emulator.tap("清除")

        if inspect_debug_storage:
            preferences = emulator.run("exec-out", "run-as", APP_ID, "cat", "shared_prefs/connections.xml")
            assert "encryptedQuery" in preferences and "magpie%2Bfixture" not in preferences
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.search(plain)
        emulator.open_connection(plain)
        emulator.find("Magpie plain fixture connected")
        emulator.tap("断开")

        emulator.tap("清除")
        emulator.search(keyed)
        emulator.tap(f"编辑 {keyed}")
        emulator.find("保留已保存的访问密钥")
        emulator.tap("保存连接")
        magpie_unavailable.set()
        emulator.open_connection(keyed)
        emulator.find("服务器返回 HTTP 401。请检查 Magpie 地址和访问密钥后重连。")
        magpie_unavailable.clear()
        emulator.tap("重连")
        emulator.find("Magpie keyed fixture connected")
        emulator.tap("断开")
        print("PASS: Magpie plain URL, stored key retained after restart and editing, HTTP 401 recovery")
    finally:
        emulator.run("reverse", "--remove", f"tcp:{port}")


def web_profiles(emulator, port, screenshot, first_kind="Magpie"):
    emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
    alpha, bravo = f"Alpha{port}", f"Bravo{port}"
    accounts = ((alpha, "alpha", first_kind), (bravo, "bravo", "Magpie"))
    try:
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        for name, _, kind in accounts:
            emulator.tap("新建连接")
            emulator.tap(kind)
            emulator.type("连接名称", name)
            emulator.type(f"{kind} 地址", f"http://127.0.0.1:{port}/magpie/account")
            emulator.shell("input", "keyevent", "4")
            emulator.tap("保存连接")
        for name, account, _ in accounts:
            emulator.search(name)
            emulator.open_connection(name)
            emulator.find("Magpie signed out")
            emulator.tap(f"Sign in as {account}")
            emulator.find(f"Cookie: {account}")
            emulator.find(f"Storage: {account}")
            if account == "alpha":
                emulator.tap("Start draft")
                emulator.tap("从连接列表打开网页标签")
                emulator.tap("清除")

        emulator.tap(f"切换到 {alpha}，页面已加载")
        emulator.find("Unsent draft")
        emulator.find("Storage: alpha")
        emulator.tap(f"切换到 {bravo}，页面已加载")
        emulator.find("Storage: bravo")
        if screenshot:
            emulator.shell("input", "keycombination", "113", "57", "39")
            emulator.find("快速切换")
            emulator.tap("关闭")
            emulator.find(f"切换到 {bravo}，页面已加载")
            emulator.shell("input", "keyevent", "KEYCODE_F11")
            emulator.find("全屏会话操作")
            emulator.shell("input", "keyevent", "KEYCODE_F11")
            emulator.find(f"切换到 {bravo}，页面已加载")
            with open(screenshot, "wb") as image:
                subprocess.run([*emulator.command, "exec-out", "screencap", "-p"], stdout=image,
                               check=True, timeout=30)
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.tap("恢复网页标签")
        emulator.find("Cookie: bravo")
        emulator.find("Storage: bravo")
        emulator.tap(f"切换到 {alpha}，页面已加载")
        emulator.find("Cookie: alpha")
        emulator.find("Storage: alpha")
        emulator.tap(f"关闭标签 {alpha}")
        emulator.find("Cookie: bravo")
        emulator.tap(f"关闭标签 {bravo}")
        emulator.find("搜索连接")
        print(f"PASS: {first_kind} and Magpie keep separate cookies and localStorage, preserve live tabs, and restore after restart")
    finally:
        emulator.run("reverse", "--remove", f"tcp:{port}")


def management_smoke(emulator, port):
    filename = f"connection-fixture-{port}.json"
    source = "/sdcard/Download/" + filename
    exported = "selkies-desk-connections.json"
    remote_export = "/sdcard/Download/" + exported
    emulator.shell("test", "!", "-e", remote_export)
    emulator.run("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        fixture = {
            "version": 1,
            "connections": [
                {"name": f"Research{port}", "url": f"http://127.0.0.1:{port}/magpie/account", "group": "Research",
                 "kind": "magpie", "autoConnect": True, "notes": "Operations fixture"},
                {"name": f"Support{port}", "url": f"http://127.0.0.1:{port}/magpie/plain", "group": "Support",
                 "kind": "magpie"}
            ]
        }
        with tempfile.TemporaryDirectory() as directory:
            fixture_path = os.path.join(directory, filename)
            with open(fixture_path, "w", encoding="utf-8") as file:
                json.dump(fixture, file)
            emulator.run("push", fixture_path, source)
        emulator.shell("am", "force-stop", APP_ID)
        emulator.launch()
        emulator.tap("连接配置")
        emulator.tap("连接")
        emulator.tap("导入连接")
        picker = emulator.find((filename, "Show roots", "Show roots drawer"))
        if picker.get("text") != filename:
            emulator.tap(("Show roots", "Show roots drawer"))
            emulator.tap("Downloads")
        emulator.tap(filename)
        emulator.find("导入 2 条连接？")
        emulator.tap("确认导入")
        emulator.find("已导入 2 条连接。")
        emulator.tap("导出连接")
        emulator.tap(("Save", "SAVE"))
        emulator.find(re.compile(r"已导出 \d+ 条连接。"))
        result = json.loads(emulator.run("exec-out", "cat", remote_export))
        imported = next(connection for connection in result["connections"] if connection["name"] == f"Research{port}")
        assert imported["group"] == "Research" and imported["notes"] == "Operations fixture"
        assert imported["autoConnect"] is False
        assert "encryptedQuery" not in json.dumps(result)
        emulator.tap("保存")
        emulator.search("Research")
        emulator.find(f"编辑 Research{port}")
        print("PASS: Android file picker imports and exports connection configuration without credentials")
    finally:
        emulator.run("reverse", "--remove", f"tcp:{port}")
        emulator.shell("rm", "-f", source, remote_export)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--serial", required=True)
    parser.add_argument("--magpie", action="store_true")
    parser.add_argument("--magpie-profiles", action="store_true")
    parser.add_argument("--multica", action="store_true")
    parser.add_argument("--management", action="store_true")
    parser.add_argument("--parity", action="store_true")
    parser.add_argument("--certificate", action="store_true")
    parser.add_argument("--screenshot")
    parser.add_argument("--inspect-debug-storage", action="store_true")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as directory, ThreadingHTTPServer(("127.0.0.1", 0), DesktopFixture) as server:
        if args.certificate:
            certificates = []
            for index in range(2):
                cert = os.path.join(directory, f"cert-{index}.pem")
                key = os.path.join(directory, f"key-{index}.pem")
                subprocess.run([
                    "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-subj", "/CN=127.0.0.1", "-addext", "subjectAltName=IP:127.0.0.1", "-keyout", key, "-out", cert
                ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                certificates.append((cert, key))
            tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            tls.options |= ssl.OP_NO_TICKET
            tls.num_tickets = 0
            tls.load_cert_chain(*certificates[0])
            server.socket = tls.wrap_socket(server.socket, server_side=True)
        worker = threading.Thread(target=server.serve_forever)
        worker.start()
        try:
            emulator = Emulator(args.adb, args.serial)
            if args.management:
                management_smoke(emulator, server.server_port)
            elif args.parity:
                parity_smoke(emulator, server.server_port)
            elif args.certificate:
                certificate_smoke(emulator, server, tls, certificates[1])
            elif args.multica or args.magpie_profiles:
                web_profiles(emulator, server.server_port, args.screenshot, "Multica" if args.multica else "Magpie")
            elif args.magpie:
                magpie_smoke(emulator, server.server_port, args.inspect_debug_storage)
            else:
                smoke(emulator, server.server_port)
        finally:
            server.shutdown()
            worker.join()
