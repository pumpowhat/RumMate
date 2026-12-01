from pathlib import Path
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


def enter_room(check_register=False):
    run('shell', 'am', 'start', '-W', '-n', activity)
    has('Chào mừng')
    if check_register:
        # "Bắt đầu" opens Register; the existing-account button opens Login.
        tap('Bắt đầu')
        has('Đăng ký')
        tap('Quay lại')
        has('Chào mừng')
    tap('Tôi đã có tài khoản')
    tap('Đăng nhập', last=True)
    has('Chọn phòng')
    tap('Phòng 302')
    for label in ('Chat', 'Chi tiêu', 'Việc nhà', 'Nhà', 'Phòng'):
        has(label)


if run('shell', 'getprop', 'sys.boot_completed') != '1':
    sys.exit('Android is still booting')

if len(sys.argv) > 1:
    print(run('install', '--no-streaming', '-r', sys.argv[1]), flush=True)
run('shell', 'am', 'force-stop', app)
run('shell', 'cmd', 'uimode', 'night', 'no')
run('shell', 'input', 'keyevent', '82')
enter_room(check_register=True)
print('Welcome, Login, Register, RoomPicker and five tabs verified', flush=True)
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
