from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.request import Request, urlopen
from xml.etree import ElementTree
import json
import os
import re
import subprocess
import time

ADB = ("adb", "-s", "emulator-5564")
APP = "com.group6.roommate"
ROOM = "F9 acceptance room"
OWNER_EMAIL = "poll-owner@example.com"
PASSWORD = "PollTest8025"
ARTIFACTS = Path("acceptance-artifacts")


def api(method, path, data=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    body = json.dumps(data).encode() if data is not None else None
    request = Request(f"http://127.0.0.1:3000/api/v1/{path}", body, headers, method=method)
    with urlopen(request, timeout=12) as response:
        raw = response.read()
    return json.loads(raw) if raw else None


def seed():
    def user(email, name):
        return api("POST", "auth/register", {
            "email": email, "password": PASSWORD, "displayName": name,
        })["accessToken"]

    owner = user(OWNER_EMAIL, "Tester One")
    member = user("poll-member@example.com", "Tester Two")
    room_id = api("POST", "rooms", {"name": ROOM, "maxMembers": 4}, owner)["id"]
    member_id = api("GET", "me", token=member)["id"]
    sql = f"INSERT INTO room_members (room_id, user_id) VALUES ('{room_id}', '{member_id}')"
    subprocess.run(["psql", "--dbname", os.environ["DATABASE_URL"], "-v", "ON_ERROR_STOP=1", "-c", sql], check=True)
    poll = api("POST", f"rooms/{room_id}/polls", {
        "question": "Laundry day", "options": ["Monday", "Tuesday"], "multiple": False,
        "deadline": (datetime.now(timezone.utc) + timedelta(days=2)).isoformat(),
        "postToChat": True,
    }, owner)
    return room_id, owner, member, poll


def adb(*args):
    return subprocess.check_output((*ADB, *args), text=True, timeout=40).strip()


def xml():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/f9-ui.xml")
    return ElementTree.fromstring(adb("shell", "cat", "/data/local/tmp/f9-ui.xml"))


def find(label, tries=5):
    for _ in range(tries):
        tree = xml()
        nodes = list(tree.iter("node"))
        exact = [n for n in nodes if label in (n.get("text"), n.get("content-desc"))]
        if exact:
            return exact
        merged = [n for n in nodes if any(label in (n.get(key) or "").splitlines() for key in ("text", "content-desc"))]
        if merged:
            return merged
    labels = sorted({s for n in tree.iter("node") for s in (n.get("text"), n.get("content-desc")) if s})
    raise AssertionError(f"{label!r} missing from {labels!r}")


def tap_node(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.6)


def tap(label, last=False, tries=5):
    nodes = find(label, tries)
    tap_node(nodes[-1 if last else 0])


def field(label, text):
    tap(label)
    adb("shell", "input", "text", text.replace(" ", "%s"))
    adb("shell", "input", "keyevent", "4")


def screenshot(name):
    with (ARTIFACTS / (name + ".png")).open("wb") as png:
        subprocess.run((*ADB, "exec-out", "screencap", "-p"), stdout=png, check=True, timeout=20)


room_id, owner, member, single = seed()
adb("install", "--no-streaming", "-r", "android/app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "cmd", "uimode", "night", "no")
adb("shell", "input", "keyevent", "82")
adb("shell", "am", "start", "-W", "-n", f"{APP}/.MainActivity")
tap("Tôi đã có tài khoản")
field("Email", OWNER_EMAIL)
field("Mật khẩu", PASSWORD)
tap("Đăng nhập", last=True)
tap(ROOM)
find("Laundry day")
screenshot("poll-card-light")
tap("Laundry day")
find("Đã bỏ phiếu 0/2")
tap("Monday")
tap("Bỏ phiếu")
find("Đã bỏ phiếu 1/2")
api("PUT", f"rooms/{room_id}/polls/{single['id']}/votes", {
    "optionIds": [single["options"][1]["id"]],
}, member)
find("Đã bỏ phiếu 2/2")
screenshot("poll-single-results-light")
tap("Rút phiếu")
find("Đã bỏ phiếu 1/2")
tap("Bật giao diện tối")
find("Bật giao diện sáng")
screenshot("poll-single-results-dark")
tap("Quay lại")
find("Laundry day")
screenshot("poll-card-dark")

tap("Nhà", last=True)
tap("Bảng tin & biểu quyết")
find("Chưa có thông báo nào.")
tap("Biểu quyết")
find("Laundry day")
tap("Tạo biểu quyết")
find("Câu hỏi")
screenshot("poll-form-dark")
tap("Bật giao diện sáng")
screenshot("poll-form-light")
field("Câu hỏi", "Cleanup teams")
field("Lựa chọn 1", "Kitchen")
field("Lựa chọn 2", "Hallway")
tap("Cho chọn nhiều")
tap("Chọn ngày hết hạn")
dates = [
    node for node in xml().iter("node")
    if node.get("enabled") == "true" and node.get("clickable") == "true"
    and re.search(r"\b\d{1,2}, \d{4}$", (node.get("text") or node.get("content-desc") or ""))
]
assert dates, "No selectable deadline visible"
tap_node(dates[-1])
tap("Chọn ngày")
try:
    tap("Tạo", tries=1)
except AssertionError:
    width, height = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
    adb("shell", "input", "swipe", str(width // 2), str(height * 3 // 4), str(width // 2), str(height // 2), "350")
    tap("Tạo")
tap("Cleanup teams")
tap("Kitchen")
tap("Hallway")
tap("Bỏ phiếu")
find("Đã bỏ phiếu 1/2")
polls = api("GET", f"rooms/{room_id}/polls", token=owner)
created = next(p for p in polls["items"] if p["question"] == "Cleanup teams")
result = api("GET", f"rooms/{room_id}/polls/{created['id']}", token=owner)
assert len(result["myOptionIds"]) == 2, result
screenshot("poll-multiple-results-light")
tap("Bật giao diện tối")
screenshot("poll-multiple-results-dark")
tap("Đóng biểu quyết")
tap("Đóng biểu quyết", last=True)
find("Đã đóng")
print("Poll card, single and multiple ballots, second-member realtime updates, closure and F8 board verified.")
