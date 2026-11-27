from pathlib import Path
import os
import subprocess
import sys
import time


adb = [os.environ.get("RUMMATE_ADB", "adb"), "-s", "emulator-5564"]
app = 'com.group6.roommate'
preview = f'{app}/androidx.compose.ui.tooling.PreviewActivity'
composable = f'{app}.ui.components.ComponentPreviewsKt.ComponentsPreview'
out = Path(os.environ["RUMMATE_SHOTS"])
out.mkdir(exist_ok=True)


def run(*args, timeout=40):
    return subprocess.check_output([*adb, *args], text=True, timeout=timeout).strip()


if run('shell', 'getprop', 'sys.boot_completed') != '1':
    sys.exit('Android is still booting')

print('Installing integrated debug APK', flush=True)
print(run('install', '--no-streaming', '-r', sys.argv[1], timeout=100), flush=True)
run('shell', 'input', 'keyevent', '82')
run('shell', 'wm', 'size', '1152x660')
run('shell', 'wm', 'density', '160')
for night, name in [('no', 'light'), ('yes', 'dark')]:
    run('shell', 'cmd', 'uimode', 'night', night)
    run('shell', 'am', 'force-stop', app)
    print(run('shell', 'am', 'start', '-W', '-n', preview, '-e', 'composable', composable), flush=True)
    run('shell', 'uiautomator', 'dump', '/data/local/tmp/rummate-preview.xml')
    layout = run('shell', 'cat', '/data/local/tmp/rummate-preview.xml')
    if 'Xác nhận khoản chi' not in layout or 'Co.op Mart Lý Thường Kiệt' not in layout:
        sys.exit(f'Expected component catalogue did not render in {name} mode')
    with (out / f'components-{name}.png').open('wb') as png:
        subprocess.run([*adb, 'exec-out', 'screencap', '-p'], check=True, stdout=png, timeout=20)
    time.sleep(0.3)

run('shell', 'wm', 'size', 'reset')
run('shell', 'wm', 'density', 'reset')
run('shell', 'cmd', 'uimode', 'night', 'no')
print('Captured both component previews', flush=True)
