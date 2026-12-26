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
HOME = "^(Work on this next|Keep it fresh)$"
for _ in range(5):
    wait(f"{HOME}|^Try again$", 600)
    if not any(text == "Try again" for text, _ in nodes()):
        break
    print(adb("logcat", "-d", "-s", "ChessCom").decode())
    time.sleep(15)
    tap("^Try again$")
wait(HOME, 600)
tap("^Filter$")
tap("^All games$")
wait("^(One|Two|Three) mistakes? costs? you the most", 900)
# Checking the other moves must run at low priority, or it heats up the phone.
for _ in range(30):
    threads = adb("shell", f"ps -T -p $(pidof {APP}) -o TID,NI,CMD").decode()
    if len(re.findall(r"\s10 engine", threads)) > 1:
        break
    time.sleep(1)
else:
    sys.exit(f"The engine doesn't run at low priority:\n{threads}")
snap("2-openings")

# The latest games.
tap("^Games$")
tap("^(Won|Lost|Drew) against ", 600)
wait("^chess.com$")
time.sleep(5)
snap("3-game")
tap("^Back$")
snap("3a-games")
tap("^Clean$")
time.sleep(1)
snap("3b-clean")

# The other steps need every move to be checked.
tap("^Openings$")
for _ in range(180):
    if not any("Checking" in text for text, _ in nodes()):
        break
    time.sleep(10)
tap("^Start$")
wait("^Fix your mistakes$")
snap("4-opening")
tap("^Fix your mistakes$")
wait("^Your move$")
snap("5-fix")
tap("^Hint$")
tap("^Show me$")
wait("^Find the next good move, 2 of 3$", 60)
time.sleep(5)
snap("5a-answer")
tap("^Close$")
tap("^Play your lines?$")
wait("^Your move$", 60)
snap("6-line")
tap("^Close$")

# Building the lines carries them on to move 12, so nothing is left to extend.
tap("^More$")
tap("^Edit lines$")
wait("^Your lines$")
for _ in range(60):
    if not any("Extending" in text for text, _ in nodes()):
        break
    time.sleep(5)
if any(re.search("^Extend .* to move 12", text) for text, _ in nodes()):
    snap("failed")
    sys.exit("Some lines still stop early.")
snap("7-lines")
tap("^Back$")
tap("^Play on$")
wait("^(Play it|Your line ends here. What now\\?|Your move)$", 60)
if any(text == "Play it" for text, _ in nodes()):
    time.sleep(5)
    snap("8-plan")
    tap("^Play it$")
tap("^Hint$")
time.sleep(5)
snap("8-play-on")
tap("^Close$")
tap("^Back$")

tap("^Puzzles$")
wait("^Answer the move$")
snap("9-puzzles")
tap("^Start$")
wait("^(White|Black) played |^Your first move$")
snap("9a-answer")
tap("^Close$")

# Lichess has to know some of the positions, or its evaluations don't arrive.
tap("^Openings$")
tap("^Account$")
wait("^Found on Lichess$")
found = next(text for text, _ in nodes() if re.search(r"^\d+ of [\d,.]+ positions?$", text))
snap("9b-account")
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
snap("10-tree")

# Saved games and lines survive a restart.
adb("shell", "am", "force-stop", APP)
adb("shell", "monkey", "-p", APP, "-c", "android.intent.category.LAUNCHER", "1")
wait(HOME, 60)
tap("^Start$")
tap("^More$")
tap("^Edit lines$")
wait("^Your lines$")
print("The walkthrough went well.")
