from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
import json
import os
import re
import subprocess
import sys
import time
from xml.etree import ElementTree


adb = [os.environ.get("RUMMATE_ADB", "adb"), "-s", "emulator-5564"]
app = 'com.group6.roommate'
activity = f'{app}/.MainActivity'
out = Path(os.environ["RUMMATE_SHOTS"])
out.mkdir(exist_ok=True)


def run(*args):
    return subprocess.check_output([*adb, *args], text=True, timeout=40).strip()


def bounds(node):
    return tuple(map(int, re.findall(r'\d+', node.attrib['bounds'])))


def layout():
    run('shell', 'uiautomator', 'dump', '/data/local/tmp/rummate-navigation.xml')
    return ElementTree.fromstring(run('shell', 'cat', '/data/local/tmp/rummate-navigation.xml'))


def matching(tree, label):
    return [node for node in tree.iter('node')
            if label in (node.get('text'), node.get('content-desc'))]


def has(label):
    for _ in range(3):
        tree = layout()
        nodes = matching(tree, label)
        if nodes:
            return nodes
    raise AssertionError(f'{label!r} not visible')


def tap(label, last=False):
    nodes = sorted(has(label), key=lambda node: bounds(node)[1])
    left, top, right, bottom = bounds(nodes[-1] if last else nodes[0])
    run('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
    time.sleep(0.55)


def screenshot(name):
    with (out / f'{name}.png').open('wb') as png:
        subprocess.run([*adb, 'exec-out', 'screencap', '-p'], check=True, stdout=png, timeout=30)


def enter_room():
    run('shell', 'am', 'start', '-W', '-n', activity)
    has('Chào mừng')
    tap('Dùng phòng mẫu')
    has('Chọn phòng')
    tap('Phòng 302')
    for label in ('Chat', 'Chi tiêu', 'Việc nhà', 'Nhà', 'Phòng'):
        has(label)


class AuthApiFixture(BaseHTTPRequestHandler):
    def reply(self, code, value):
        body = json.dumps(value).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        data = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        account = {'email': 'test@example.com', 'password': 'password1'}
        if self.path == '/api/v1/auth/register' and data == {**account, 'displayName': 'Minh'}:
            code = 201
        elif self.path == '/api/v1/auth/login' and data == account:
            code = 200
        else:
            self.reply(401, {'statusCode': 401, 'error': 'Unauthorized', 'message': 'Invalid credentials'})
            return
        self.reply(code, {'accessToken': 'acceptance-access', 'refreshToken': 'acceptance-refresh'})

    def do_GET(self):
        if self.path == '/api/v1/me/rooms' and self.headers.get('Authorization') == 'Bearer acceptance-access':
            self.reply(200, [])
        else:
            self.reply(403, {'statusCode': 403, 'error': 'Forbidden', 'message': 'Missing session'})


def type_field(label, value):
    tap(label)
    run('shell', 'input', 'text', value)
    run('shell', 'input', 'keyevent', '4')  # Hide the keyboard.


def check_auth():
    with ThreadingHTTPServer(('127.0.0.1', 3000), AuthApiFixture) as api:
        thread = Thread(target=api.serve_forever, daemon=True)
        thread.start()
        try:
            run('shell', 'pm', 'clear', app)
            run('shell', 'am', 'start', '-W', '-n', activity)
            tap('Bắt đầu')
            has('Nhập lại mật khẩu')
            screenshot('auth-register-light')
            type_field('Tên hiển thị', 'Minh')
            type_field('Email', 'test@example.com')
            type_field('Mật khẩu', 'password1')
            type_field('Nhập lại mật khẩu', 'password1')
            tap('Tạo tài khoản')
            has('Chọn phòng')
            run('shell', 'am', 'force-stop', app)
            run('shell', 'am', 'start', '-W', '-n', activity)
            has('Chọn phòng')

            run('shell', 'pm', 'clear', app)
            run('shell', 'am', 'start', '-W', '-n', activity)
            tap('Tôi đã có tài khoản')
            has('Quên mật khẩu?')
            screenshot('auth-login-light')
            tap('Tiếp tục với Google')
            has('Đăng nhập Google chưa sẵn sàng')
            tap('Đăng nhập', last=True)
            has('Email')
            assert not matching(layout(), 'Chọn phòng')
            type_field('Email', 'test@example.com')
            type_field('Mật khẩu', 'password1')
            tap('Đăng nhập', last=True)
            has('Chọn phòng')
        finally:
            api.shutdown()
            thread.join()
            run('shell', 'pm', 'clear', app)


if run('shell', 'getprop', 'sys.boot_completed') != '1':
    sys.exit('Android is still booting')

if len(sys.argv) > 1:
    print(run('install', '--no-streaming', '-r', sys.argv[1]), flush=True)
run('shell', 'am', 'force-stop', app)
run('shell', 'cmd', 'uimode', 'night', 'no')
run('shell', 'input', 'keyevent', '82')
check_auth()
print('Login, registration and session persistence verified against the fixture', flush=True)
enter_room()
print('Welcome, demo RoomPicker and five tabs verified', flush=True)
screenshot('navigation-light')

tap('Việc nhà', last=True)
tap('Đổi ca trực')
has('Quay lại')
tap('Quay lại')
print('Chores tab and swap placeholder verified', flush=True)

tap('Chi tiêu', last=True)
expanded = min(bounds(node)[1] for node in has('Chi tiêu'))
size = run('shell', 'wm', 'size')
width, height = map(int, re.findall(r'(\d+)x(\d+)', size)[-1])
run('shell', 'input', 'swipe', str(width // 2), str(height * 2 // 3),
    str(width // 2), str(height // 3), '350')
time.sleep(0.5)
collapsed = min(bounds(node)[1] for node in has('Chi tiêu'))
assert collapsed < expanded, (expanded, collapsed)
tap('Báo cáo')
has('Báo cáo')
tap('Nhà', last=True)
has('Nhà mình')
tap('Chi tiêu', last=True)
has('Báo cáo')
tap('Quay lại')
has('Chi tiêu')
print('Collapsing title and restored expense detail/back stack verified', flush=True)

tap('Bật giao diện tối')
has('Bật giao diện sáng')
screenshot('navigation-dark')
run('shell', 'am', 'force-stop', app)
enter_room()
has('Bật giao diện sáng')
tap('Phòng', last=True)
tap('Theo hệ thống')
has('Bật giao diện tối')
print('Light/dark toggle, restart persistence and system-mode reset verified', flush=True)
