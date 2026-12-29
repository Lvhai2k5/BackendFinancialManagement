import json
import os
import re
import subprocess
import time
import unicodedata
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path(__file__).parent
LD = r"C:/LDPlayer/LDPlayer9/ldconsole.exe"
APP = "ute.fit.financemanagement.finance_management"
results = {}


def adb(command):
    process = subprocess.run([LD, "adb", "--index", "0", "--command", command],
                             capture_output=True, timeout=35, check=True)
    return process.stdout.decode("utf-8", errors="replace")


def ui():
    adb("shell uiautomator dump /sdcard/finnest-qa.xml")
    xml = adb("shell cat /sdcard/finnest-qa.xml")
    return list(ET.fromstring(xml.strip()).iter("node"))


def norm(value):
    return "".join(c for c in unicodedata.normalize("NFD", value.lower().replace("đ", "d"))
                   if not unicodedata.combining(c))


def label(node):
    value = node.get("content-desc") or node.get("text") or ""
    try:
        raw = bytearray()
        for char in value:
            try:
                raw.extend(char.encode("cp1258"))
            except UnicodeEncodeError:
                raw.append(ord(char))
        return raw.decode("utf-8")
    except (UnicodeError, ValueError):
        return value


def matching(nodes, words):
    return [node for node in nodes if any(norm(word) in norm(label(node)) for word in words)]


def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb(f"shell input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")


def choose(words):
    candidates = matching(ui(), words)
    if not candidates:
        return False
    tap(next((node for node in candidates if node.get("clickable") == "true"), candidates[0]))
    return True


def record(ids, status, detail):
    for key in ids.split():
        results[key] = [status, "ADB / LDPlayer 9, APK release. " + detail]
    (OUT / "mobile-results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")


boot = adb("shell getprop sys.boot_completed").strip()
package = adb(f"shell pm path {APP}").strip()
device = adb("shell getprop ro.build.version.release").strip()
adb(f"shell am force-stop {APP}")
started = adb(f"shell am start -W -n {APP}/.MainActivity")
nodes = ui()
if boot == "1" and package.startswith("package:") and "Status: ok" in started and any(
        n.get("package") == APP and label(n) for n in nodes):
    record("MOBILE_E2E_001", "PASS", f"Ứng dụng đã cài, MainActivity mở thành công và UI có nội dung trên Android {device}.")
else:
    record("MOBILE_E2E_001", "FAIL", "Không xác nhận được ứng dụng lên màn hình sau khi cài.")

fields = [n for n in nodes if n.get("class") == "android.widget.EditText"]
if len(fields) < 2 and choose(["Bắt đầu ngay"]):
    nodes = ui()
    fields = [n for n in nodes if n.get("class") == "android.widget.EditText"]

if len(fields) >= 2:
    for index, value in enumerate((os.environ["QA_APP_USER"], os.environ["QA_APP_PASSWORD"])):
        field = [node for node in ui() if node.get("class") == "android.widget.EditText"][index]
        tap(field)
        adb("shell input text " + value)
    entered = [node for node in ui() if node.get("class") == "android.widget.EditText"]
    lengths = [len(node.get("text", "")) for node in entered]
    if lengths != [len(os.environ["QA_APP_USER"]), len(os.environ["QA_APP_PASSWORD"])]:
        record("MOBILE_E2E_002", "BLOCKED", "ADB không nhập đủ hai trường. Độ dài UI quan sát được: " + str(lengths))
        raise SystemExit()
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", entered[1].get("bounds")))
    eye = f"shell input tap {x2 - (x2 - x1) // 14} {(y1 + y2) // 2}"
    adb(eye)
    visible = [node.get("text", "") for node in ui() if node.get("class") == "android.widget.EditText"]
    adb(eye)
    if visible != [os.environ["QA_APP_USER"], os.environ["QA_APP_PASSWORD"]]:
        record("MOBILE_E2E_002", "BLOCKED", "Không xác nhận được các ký tự ADB nhập khớp dữ liệu đăng nhập.")
        raise SystemExit()
    remember = matching(ui(), ["Ghi nhớ đăng nhập"])
    if remember:
        tap(remember[0])
    button_names = ["Đăng nhập ngay"]
    if not choose(button_names):
        adb("shell input keyevent 4")
        if not choose(button_names):
            record("MOBILE_E2E_002", "BLOCKED", "Không định vị được nút đăng nhập sau khi nhập thông tin.")
            raise SystemExit()
    for _ in range(6):
        nodes = ui()
        if len([n for n in nodes if n.get("class") == "android.widget.EditText"]) < 2:
            break
        time.sleep(1)

navigation = matching(nodes, ["Tổng quan", "Tổ ấm", "Giao dịch", "Cá nhân", "Trang chủ", "Gia đình"])
if len(navigation) >= 2:
    record("MOBILE_E2E_002", "PASS", "Đăng nhập bằng tài khoản đã cấp, app hiển thị điều hướng chính.")
else:
    errors = matching(nodes, ["thất bại", "không chính xác", "máy chủ", "kết nối", "hết hạn", "không hợp lệ",
                              "lỗi", "không thể"])
    detail = label(errors[0]) if errors else "Ứng dụng chưa hiển thị điều hướng chính sau khi điền đủ và bấm đăng nhập."
    record("MOBILE_E2E_002", "FAIL", detail)
    raise SystemExit()

print("Navigation:", [label(n).splitlines()[0] for n in navigation], flush=True)
