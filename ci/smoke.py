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

def events():
    """The app's log as (seconds, message)."""
    out = []
    for h, m, sec, msg in re.findall(r"(\d\d):(\d\d):(\d\d\.\d+) .*? BingoCaller: (.*)", adb("logcat", "-d", "-s", "BingoCaller")):
        out.append((int(h) * 3600 + int(m) * 60 + float(sec), msg.strip()))
    return out

def is_call(msg): return re.search(r"\] (?:\D*! )?[BINGO], \d+\.", msg)

def calls():
    # One line per spoken number, in order.
    return [int(n) for n in re.findall(r"say \[.*?\] (?:\D*! )?[BINGO], (\d+)\.", adb("logcat", "-d", "-s", "BingoCaller"))]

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
before = len(events()); find(f"{len(seen)} of 75 called"); time.sleep(10)
assert len(events()) == before, "something was said after Stop"
assert calls() == seen, "numbers were called after Stop"

log = events()
starts = [t for t, m in log if is_call(m)]
is_repeat = lambda m: re.search(r"\] [BINGO], [a-z ]+\.$", m)
gaps = []
for i, (t, m) in enumerate(log):
    if is_repeat(m):
        ended = max(a for a, x in log[:i] if x == "quiet")
        begun = [a for a, x in log[i:] if x == "playing"]
        if begun: gaps.append(begun[0] + 0.4 - ended)  # 0.4 s is the silent lead-in
opening = [tuple(map(float, re.findall(r"[\d.]+", m))) for _, m in log if m.startswith("opening")]
print("opening loudness before and after:", opening)
assert opening and "speaking directly" not in str(log)
cycles = [b - a for a, b in zip(starts, starts[1:])]
print("pause before repeat:", [round(g, 1) for g in gaps], "number to number:", [round(c, 1) for c in cycles])
assert len(gaps) >= 3 and all(2.8 <= g <= 3.9 for g in gaps), "the pause before the repeat is wrong"
assert all(7.8 <= c <= 9.5 for c in cycles), "the time between numbers is wrong"

def resumed():
    """Seconds from the latest resume to the number that followed it."""
    time.sleep(6)
    log = events()
    i = max(i for i, (t, m) in enumerate(log) if m == "start in 3000 ms")
    return next(t for t, m in log[i:] if is_call(m)) - log[i][0]

tap("Bingo!"); find("Game paused"); find(f"{len(seen)} of 75 called. Last one"); time.sleep(8)
assert calls() == seen, "numbers were called while paused"
shot("3-paused"); tap("Continue game"); wait = resumed(); print("resumed after", round(wait, 1))
assert 2.8 <= wait <= 4.5, "wrong pause after Continue"
tap("Bingo!"); tap("Confirm bingo"); find("Confirmed after"); shot("4-winner")
tap("Keep playing"); assert resumed() >= 2.8; tap("Settings"); shot("5-settings")
tap("Man"); time.sleep(4)
start = len(events())
for i in range(6): tap("Try a different man"); time.sleep(4)
men = [re.search(r"\[Man, (.*?), pitch (.*?)\]", m).groups() for _, m in events()[start:] if "[Man," in m]
raw = [m for _, m in events()[start:] if m.startswith("raw")]
print("men:", men); print("men audio:", raw)
assert len(set(men)) == 6 and len(set(raw)) == 6, "some men's voices are the same"
shot("5-man")
for v in ["Man", "Robot", "Cow", "Dog", "Cat", "Duck", "Chipmunk", "Bear", "Woman"]:
    tap(v, scroll=True); time.sleep(4)
adb("shell", "input", "keyevent", "BACK"); time.sleep(2); find("Stop")
tap("Stop"); tap("New game"); shot("6-dialog")
tap("NEW GAME") if any(n["text"] == "NEW GAME" for n in nodes()) else adb("shell", "input", "keyevent", "BACK")
log = adb("logcat", "-d")
print(adb("logcat", "-d", "-s", "BingoCaller"))
assert f"Process: {PKG}" not in log, "the app crashed:\n" + "\n".join(l for l in log.splitlines() if "AndroidRuntime" in l)
assert f"ANR in {PKG}" not in log, "the app froze"
print("SMOKE TEST PASSED")
