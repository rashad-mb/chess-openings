"""Goes through the installed release build on an emulator, with a public chess.com account, and keeps a screenshot of
each screen. Unlike the unit tests, this checks the APK that people download, and the real chess.com connection.

Usage: walkthrough.py <app.apk> <chess.com username> <folder for screenshots>
"""
import pathlib, re, subprocess, sys, time
import xml.etree.ElementTree as ET

apk, username, folder = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3])
folder.mkdir(parents=True, exist_ok=True)
APP = "com.rashadmb.chess"


def adb(*args):
    return subprocess.run(["adb", *args], check=True, capture_output=True).stdout


def nodes():
    """The texts on the screen with their centers."""
    try:
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml"))
    except (subprocess.CalledProcessError, ET.ParseError):
        return []
    found = []
    for node in root.iter("node"):
        a, b, c, d = map(int, re.findall(r"-?\d+", node.get("bounds")))
        found += [(text, (a, b, c, d)) for text in (node.get("text"), node.get("content-desc")) if text]
    return found


def wait(pattern, seconds=30):
    end = time.time() + seconds
    while True:
        seen = nodes()
        for text, box in seen:
            if re.search(pattern, text):
                return box
        # The emulator's own home screen sometimes hangs, and the message about it covers the app.
        if any(re.search("Launcher isn't responding", text) for text, _ in seen):
            x1, y1, x2, y2 = next(box for text, box in seen if text == "Close app")
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        if time.time() > end:
            snap("failed")
            crash = adb("logcat", "-d", "-b", "crash").decode()
            sys.exit(f"Never saw {pattern!r}, only {len(seen)} other texts.\n{crash}")
        time.sleep(1)


def tap(pattern, seconds=30):
    a, b, c, d = wait(pattern, seconds)
    adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
    time.sleep(1)


def snap(name):
    (folder / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


# Keeps most such messages away, but not those from before.
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("install", "-r", apk)
adb("logcat", "-c")
adb("shell", "monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
# The texts above the board take turns, so only the field is always there.
wait("^Your chess.com name$", 60)
snap("1-start")
tap("^Your chess.com name$")
adb("shell", "input", "text", username)
adb("shell", "input", "keyevent", "KEYCODE_ENTER")
started = time.time()

# The connection of an emulator that has just started isn't always there yet.
HOME = "^Next$"
for _ in range(5):
    wait(f"{HOME}|^Playing since$|^chess.com (?:has|is)|^Couldn.t reach", 120)
    if any(re.search(f"{HOME}|^Playing since$", text) for text, _ in nodes()):
        break
    print(adb("logcat", "-d", "-s", "ChessCom").decode())
    time.sleep(15)
    tap("^Find my mistakes$")
snap("2-searching")
wait(HOME, 900)
print(f"The first position came after {time.time() - started:.0f} seconds.")
# Checking the games must run at low priority, or it heats up the phone.
for _ in range(30):
    threads = adb("shell", f"ps -T -p $(pidof {APP}) -o TID,NI,CMD").decode()
    if len(re.findall(r"\s10 engine", threads)) > 1:
        break
    time.sleep(1)
else:
    sys.exit(f"The engine doesn't run at low priority:\n{threads}")

# The mistake plays itself, and then it is the player's turn.
time.sleep(6)
snap("3-mistake")
# The move behind the first three is a text of its own.
TASK = r"^(?:Stop|Don.t allow|Better than)\b|^Your move$"
wait(TASK, 120)
time.sleep(2)
snap("4-task")
tap("^Hint$", 60)
time.sleep(2)
tap("^Hint$", 60)
time.sleep(2)
snap("5-hint")
tap("^Engine$")
time.sleep(4)
snap("6-engine")
tap("^Engine$")

tap("^All mistakes$")
time.sleep(1)
snap("7-holes")

tap("^Tree$")
tap("^My games$")
tap("^Went wrong$")
time.sleep(1)
snap("8-games")

tap("^Tree$")
wait("^All openings$")
snap("9-lines")
tap("^Black$")
time.sleep(1)
snap("10-lines-black")
tap("^Train$")
wait(HOME, 60)
time.sleep(5)
snap("11-branch")

# Lichess has to know some of the positions, or its evaluations don't arrive.
tap("^Profile$")
wait("^Last sync$")
snap("12-profile")
log = adb("logcat", "-d", "-v", "time", "-s", "Lichess").decode()
print(log)
if "Knows" not in log:
    sys.exit("Nothing came from Lichess")
tap("^Walnut$")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(1)
snap("13-walnut")

# Saved games and the theme survive a restart.
adb("shell", "am", "force-stop", APP)
adb("shell", "monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
# It opens with the openings.
wait("^Italian Game$", 60)
time.sleep(1)
snap("14-restarted")

# A lesson: the first goal, and a hint.
tap("^Italian Game$")
wait("^Learn it$")
snap("15-opening")
tap("^Learn it$")
wait("^Put a pawn", 60)
tap("^Hint$")
time.sleep(2)
tap("^Hint$")
time.sleep(2)
snap("16-lesson")
tap("^Back$")
tap("^Mistakes$")
wait(HOME, 60)
snap("17-mistakes")
print("The walkthrough went well.")
