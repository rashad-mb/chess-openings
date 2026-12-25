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
        if time.time() > end:
            snap("failed")
            crash = adb("logcat", "-d", "-b", "crash").decode()
            sys.exit(f"Never saw {pattern!r}, only {len(seen)} other texts.\n{crash}")
        time.sleep(1)


def tap(pattern, seconds=30):
    a, b, c, d = wait(pattern, seconds)
    adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
    time.sleep(1)


def tap_square(name):
    """On a board with White at the bottom."""
    a, b, c, d = wait("^Board, ")
    size = (c - a) / 8
    x, y = a + (ord(name[0]) - 96.5) * size, b + (8.5 - int(name[1])) * size
    adb("shell", "input", "tap", str(int(x)), str(int(y)))
    time.sleep(1)


def scroll_to(pattern):
    for _ in range(20):
        if any(re.search(pattern, text) for text, _ in nodes()):
            break
        adb("shell", "input", "swipe", "500", "1500", "500", "700", "300")
    wait(pattern, 5)


def snap(name):
    (folder / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


# The emulator's own home screen sometimes hangs while it starts, and the message about it covers the app.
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
for _ in range(5):
    wait("Costliest first|No repeated mistakes|more move|^Try again$", 600)
    if not any(text == "Try again" for text, _ in nodes()):
        break
    print(adb("logcat", "-d", "-s", "ChessCom").decode())
    time.sleep(15)
    tap("^Try again$")
wait("Costliest first|No repeated mistakes|more move", 600)
tap("^Filter$")
tap("^All games$")
wait("^(Once|\\d+ times).*, scoring", 900)
# Checking the other moves must run at low priority, or it heats up the phone.
for _ in range(30):
    threads = adb("shell", f"ps -T -p $(pidof {APP}) -o TID,NI,CMD").decode()
    if len(re.findall(r"\s10 engine", threads)) > 1:
        break
    time.sleep(1)
else:
    sys.exit(f"The engine doesn't run at low priority:\n{threads}")
snap("2-mistakes")
tap("^(Once|\\d+ times).*, scoring")
wait("^Play .*, not ")
snap("3-mistake")
tap("^After ")
wait("Compared with the|worse off|is playable|checkmated|can't castle", 120)
time.sleep(5)
snap("4-play-it-out")
tap("^Practise ")
wait("^Find the best move for ")
tap("^Hint$")
snap("5-puzzle")
tap("^Close$")
tap("^Back$")

# What the thinking times and the latest games say.
scroll_to("^Where you hesitate$")
snap("5a-findings")
tap("^Where you hesitate$")
tap("for move \\d+$")
wait("^You usually think ")
snap("5b-hesitation")
tap("^Back$")
tap("^Back$")
tap("^Games$")
tap("^(Won|Lost|Drew) against ", 600)
wait("^Game on chess.com$")
snap("5c-game")
tap("^Back$")

# Lichess has to know some of the positions, or its evaluations don't arrive.
tap("^Account$")
wait("^Found on Lichess$")
found = next(text for text, _ in nodes() if re.search(r"^\d+ of [\d,.]+ positions?$", text))
snap("5d-account")
if found.startswith("0 "):
    sys.exit(f"Nothing came from Lichess: {found}")
print(f"Found on Lichess: {found}")
print(adb("logcat", "-d", "-v", "time", "-s", "Lichess").decode())
adb("shell", "input", "keyevent", "KEYCODE_BACK")

tap("^Tree$")
tap_square("e2")
tap_square("e4")
wait("^1. e4$")
time.sleep(5)
snap("6-tree")

tap("^Repertoire$")
wait("^Build from my games$")
# The button only works once the engine has checked every move.
for _ in range(180):
    if not any("Ready when" in text for text, _ in nodes()):
        break
    time.sleep(10)
tap("^Build from my games$")
wait("^Browse and add$")
snap("7-repertoire")
tap("^Train$")
wait("^All White openings$", 300)
# Building the repertoire carries its lines on to move 12, so nothing is left to extend.
for _ in range(60):
    if not any("Extending" in text for text, _ in nodes()):
        break
    time.sleep(5)
if any(re.search("^Extend .* to move 12", text) for text, _ in nodes()):
    snap("failed")
    sys.exit("Some lines still stop early.")
snap("8-train")
tap("^All White openings$")
wait("^Your move$")
snap("9-training")

tap("^Close$")
tap("^Play on$")
wait("^(Your line ends here. What now\\?|Your move)$", 60)
tap("^Hint$")
time.sleep(5)
snap("10-play-on")
tap("^Close$")

# Saved games and the repertoire survive a restart.
adb("shell", "am", "force-stop", APP)
adb("shell", "monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
wait("Costliest first|No repeated mistakes|more move", 60)
tap("^Repertoire$")
wait("^Browse and add$")
print("The walkthrough went well.")
