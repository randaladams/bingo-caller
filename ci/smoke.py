"""Drives the installed app on an emulator and fails on a crash or a wrong screen."""
import os, re, subprocess, time
import xml.etree.ElementTree as ET

PKG = "com.randaladams.bingocaller"
os.makedirs("shots", exist_ok=True)

def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=90)
    return r.stdout if binary else r.stdout.decode(errors="replace")

def nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/u.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        try:
            return [n.attrib for n in ET.fromstring(adb("exec-out", "cat", "/sdcard/u.xml")).iter("node")]
        except ET.ParseError:
            time.sleep(1)
    raise SystemExit("could not read the screen")

def find(label, scroll=False):
    for _ in range(6):
        for n in nodes():
            if label in n["text"] or label in n["content-desc"]:
                return n
        if scroll: adb("shell", "input", "swipe", "500", "1500", "500", "900", "300")
        time.sleep(1)
    shot("missing")
    print(adb("logcat", "-d", "-t", "200"))
    raise SystemExit(f"not on screen: {label}")

def tap(label, scroll=False):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(label, scroll)["bounds"]))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(1)

def shot(name):
    open(f"shots/{name}.png", "wb").write(adb("exec-out", "screencap", "-p", binary=True))

def calls():
    # One line per spoken number, in order.
    return [int(n) for n in re.findall(r"say \[.*?\] (?:\D*! )?[BINGO], (\d+)\. [BINGO],", adb("logcat", "-d", "-s", "BingoCaller"))]

# Slow emulators show "Pixel Launcher isn't responding" over the app. Our own failures are caught in the log below.
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
time.sleep(20)
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
time.sleep(4)
find("0 of 75 called"); shot("1-ready")
tap("Start"); time.sleep(45); shot("2-calling")
tap("Stop"); time.sleep(1)
seen = calls(); print("called:", seen)
assert len(seen) >= 4 and len(set(seen)) == len(seen), "expected several different numbers"
find(f"{len(seen)} of 75 called"); time.sleep(10)
assert calls() == seen, "numbers were called after Stop"

def enter(n):
    for d in str(n): key(d)
    key("Add")

def key(k):
    n = [n for n in nodes() if n["text"] == k and n["class"].endswith("Button")][0]
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)); time.sleep(0.6)

tap("Bingo!"); find("Game paused")
wrong = next(n for n in range(1, 76) if n not in seen)
enter(wrong); find("Not called"); find("A number was not called"); shot("3-not-called")
tap("Remove")
for n in seen[:4]: enter(n)
shot("4-check"); tap("Confirm bingo"); find("Confirmed after"); shot("5-winner")
tap("Keep playing"); time.sleep(3); tap("Settings"); shot("6-settings")
for v in ["Man", "Robot", "Cow", "Dog", "Cat", "Duck", "Chipmunk", "Bear", "Woman"]:
    tap(v, scroll=True); time.sleep(4)
shot("7-voices")
adb("shell", "input", "keyevent", "BACK"); time.sleep(2); find("Stop")
tap("Stop"); tap("New game"); shot("8-dialog")
tap("NEW GAME") if any(n["text"] == "NEW GAME" for n in nodes()) else adb("shell", "input", "keyevent", "BACK")
log = adb("logcat", "-d")
print(adb("logcat", "-d", "-s", "BingoCaller"))
assert f"Process: {PKG}" not in log, "the app crashed:\n" + "\n".join(l for l in log.splitlines() if "AndroidRuntime" in l)
assert f"ANR in {PKG}" not in log, "the app froze"
print("SMOKE TEST PASSED")
