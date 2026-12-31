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
wait("What's your chess.com username")
snap("1-sign-in")
tap("^Username$")
adb("shell", "input", "text", username)
adb("shell", "input", "keyevent", "KEYCODE_ENTER")

# The connection of an emulator that has just started isn't always there yet.
HOME = "^Next game$"
for _ in range(5):
    wait(f"{HOME}|^Try again$", 600)
    if not any(text == "Try again" for text, _ in nodes()):
        break
    print(adb("logcat", "-d", "-s", "ChessCom").decode())
    time.sleep(15)
    tap("^Try again$")
wait(HOME, 600)
# Checking the games must run at low priority, or it heats up the phone.
for _ in range(30):
    threads = adb("shell", f"ps -T -p $(pidof {APP}) -o TID,NI,CMD").decode()
    if len(re.findall(r"\s10 engine", threads)) > 1:
        break
    time.sleep(1)
else:
    sys.exit(f"The engine doesn't run at low priority:\n{threads}")

# The game runs to the position, and then it is the player's turn.
wait("^You played .* What.s better|^You.ve had this|^(White|Black) plays ", 120)
time.sleep(3)
snap("2-board")
tap("^Hint$", 60)
time.sleep(2)
tap("^Hint$", 60)
time.sleep(2)
snap("3-hint")
tap("^Plan$")
time.sleep(3)
snap("4-plan")

tap("^My games$")
tap("^Mistakes$")
time.sleep(1)
snap("5-games")

tap("^Lines$")
wait("^All openings$")
snap("6-lines")
tap("^Black$")
time.sleep(1)
snap("7-lines-black")
tap("^Train$")
wait(HOME, 60)
time.sleep(5)
snap("8-branch")

# Lichess has to know some of the positions, or its evaluations don't arrive.
tap("^Profile$")
wait("^Positions from Lichess$")
found = next(text for text, _ in nodes() if re.search(r"^[\d,.]+ of [\d,.]+$", text))
snap("9-profile")
if found.startswith("0 "):
    sys.exit(f"Nothing came from Lichess: {found}")
print(f"Positions from Lichess: {found}")
print(adb("logcat", "-d", "-v", "time", "-s", "Lichess").decode())
tap("^Walnut$")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(1)
snap("10-walnut")

# Saved games and the theme survive a restart.
adb("shell", "am", "force-stop", APP)
adb("shell", "monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
wait(HOME, 60)
snap("11-restarted")
print("The walkthrough went well.")
