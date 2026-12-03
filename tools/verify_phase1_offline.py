from pathlib import Path
from subprocess import run, PIPE
from time import sleep
import hashlib
import re
import xml.etree.ElementTree as ET

PACKAGE = "com.lunarmod.app"
COMPONENT = PACKAGE + "/.MainActivity"
SCREENS = Path("evidence/phase-1/screens")
SCREENS.mkdir(parents=True, exist_ok=True)
APK = Path("app/build/outputs/apk/debug/app-debug.apk")
TARGET = "files/lunarmod-library/violet-orbit/target/resources/preview.webp"

def adb(*args, allow=False, binary=False):
    result = run(["adb", "-s", "emulator-5554", *args], stdout=PIPE, stderr=PIPE, check=not allow)
    if binary:
        return result.stdout
    return result.stdout.decode("utf-8", errors="replace").strip().replace("\r", "")

def ui():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/lunarmod-ui.xml", allow=True)
    raw = adb("shell", "cat", "/data/local/tmp/lunarmod-ui.xml")
    return ET.fromstring(raw)

def find(label, tap=False, attempts=7):
    for _ in range(attempts):
        for node in ui().iter("node"):
            if node.get("package") == PACKAGE and label in (node.get("text"), node.get("content-desc")):
                if tap:
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
                    if x2 <= x1 or y2 <= y1:
                        continue
                    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
                print(("TAP " if tap else "VISIBLE ") + label, flush=True)
                return
        sleep(0.5)
    raise RuntimeError("Could not find " + label)

def capture(name):
    data = adb("exec-out", "screencap", "-p", binary=True)
    assert data.startswith(b"\x89PNG"), name
    (SCREENS / name).write_bytes(data)
    print("SCREEN " + name, flush=True)

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def installed_digest():
    local_file = adb("exec-out", "run-as", PACKAGE, "cat", TARGET, binary=True)
    return hashlib.sha256(local_file).hexdigest()

def launch():
    print(adb("shell", "am", "start", "-W", "-n", COMPONENT), flush=True)
    pid = adb("shell", "pidof", PACKAGE)
    print("LunarMod PID " + pid, flush=True)
    assert pid
    return pid

print(adb("install", "-r", str(APK)), flush=True)
print("APK SHA-256 " + digest(APK), flush=True)
print("Android API " + adb("shell", "getprop", "ro.build.version.sdk"), flush=True)
wifi = adb("shell", "settings", "get", "global", "wifi_on")
mobile = adb("shell", "settings", "get", "global", "mobile_data")
print("Previous wifi=" + wifi + " mobile_data=" + mobile, flush=True)
try:
    adb("shell", "svc", "wifi", "disable")
    adb("shell", "svc", "data", "disable")
    sleep(1.5)
    assert adb("shell", "settings", "get", "global", "wifi_on") == "0"
    assert adb("shell", "settings", "get", "global", "mobile_data") == "0"
    print("OFFLINE wifi=0 mobile_data=0", flush=True)
    first = launch()
    find("Một góc nhìn khác.")
    capture("01-home.png")
    find("Mở danh mục", True)
    find("Quỹ đạo Tím")
    capture("02-catalog.png")
    find("Quỹ đạo Tím", True)
    find("Cài vào LunarMod", True)
    find("Đã cài và xác minh")
    assert installed_digest() == digest(Path("app/src/main/assets/art/violet-orbit.webp"))
    print("INSTALL sha256=" + installed_digest(), flush=True)
    capture("03-installed-detail.png")
    adb("shell", "am", "force-stop", PACKAGE)
    assert not adb("shell", "pidof", PACKAGE, allow=True)
    print("FORCE STOP no running PID", flush=True)
    second = launch()
    assert first != second
    find("Thư viện", True)
    find("Đã cài và xác minh")
    capture("04-library-after-restart.png")
    find("Khôi phục bản gốc", True)
    find("Đã nhập")
    assert installed_digest() == digest(Path("app/src/main/assets/art/baseline.webp"))
    print("RESTORE sha256=" + installed_digest(), flush=True)
    find("Xóa khỏi thư viện", True)
    find("Xác nhận", True)
    find("Thư viện đang trống")
    capture("05-library-after-remove.png")
    find("Cài đặt", True)
    find("Giao diện")
    capture("06-settings.png")
    print("OFFLINE RESTART SMOKE PASS", flush=True)
finally:
    if wifi == "1":
        adb("shell", "svc", "wifi", "enable", allow=True)
    if mobile == "1":
        adb("shell", "svc", "data", "enable", allow=True)
    adb("shell", "rm", "-f", "/data/local/tmp/lunarmod-ui.xml", allow=True)
