"""Regenerates Resources/openings.tsv, the piece images and the app icon.

Usage: make_assets.py <dir with lichess chess-openings a-e.tsv> <dir with cburnett svgs>
Needs: pip install chess cairosvg pillow
"""
import csv, io, json, pathlib, sys
import cairosvg, chess, chess.pgn
from PIL import Image, ImageDraw

openings, pieces = map(pathlib.Path, sys.argv[1:3])
root = pathlib.Path(__file__).resolve().parent.parent

rows = {}
for letter in "abcde":
    with open(openings / f"{letter}.tsv") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            game = chess.pgn.read_game(io.StringIO(row["pgn"]))
            board = game.end().board()
            rows[board.epd()] = (row["eco"], row["name"])
(root / "Resources").mkdir(exist_ok=True)
with open(root / "Resources/openings.tsv", "w") as f:
    for epd, (eco, name) in sorted(rows.items(), key=lambda r: r[1]):
        f.write(f"{epd}\t{eco}\t{name}\n")

assets = root / "App/Assets.xcassets"
info = {"info": {"author": "xcode", "version": 1}}
def write(folder, contents):
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "Contents.json").write_text(json.dumps({**contents, **info}, indent=2) + "\n")

write(assets, {})
for svg in sorted(pieces.glob("??.svg")):
    folder = assets / f"{svg.stem}.imageset"
    write(folder, {"images": [{"filename": f"{svg.stem}.png", "idiom": "universal"}]})
    cairosvg.svg2png(url=str(svg), write_to=str(folder / f"{svg.stem}.png"), output_width=240, output_height=240)

folder = assets / "AppIcon.appiconset"
write(folder, {"images": [{"filename": "icon.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}]})
icon = cairosvg.svg2png(url=str(root / "tools/icon.svg"), output_width=1024, output_height=1024)
Image.open(io.BytesIO(icon)).convert("RGB").save(folder / "icon.png")  # iOS wants no alpha channel

# The same picture for the sign-in screen, because apps can't show their own icon.
folder = assets / "logo.imageset"
write(folder, {"images": [{"filename": "logo.png", "idiom": "universal"}]})
Image.open(assets / "AppIcon.appiconset/icon.png").resize((384, 384), Image.LANCZOS).save(folder / "logo.png")

# With round corners, for the moment before the app has started.
folder = assets / "splash.imageset"
write(folder, {"images": [{"filename": "splash.png", "idiom": "universal", "scale": "3x"}]})
splash = Image.open(assets / "AppIcon.appiconset/icon.png").convert("RGBA")
corners = Image.new("L", splash.size)
ImageDraw.Draw(corners).rounded_rectangle((0, 0, 1023, 1023), 224, fill=255)
splash.putalpha(corners)
splash.resize((384, 384), Image.LANCZOS).save(folder / "splash.png")

# Android cuts its icons out of a larger picture, and moves them.
drawables = root / "android/app/src/main/res/drawable-nodpi"
(drawables / "ic_app.png").write_bytes((assets / "AppIcon.appiconset/icon.png").read_bytes())
wide = (root / "tools/icon.svg").read_text().replace('viewBox="0 0 1024 1024"', 'viewBox="-256 -256 1536 1536"')
cairosvg.svg2png(bytestring=wide.encode(), write_to=str(drawables / "ic_wide.png"), output_width=864, output_height=864)
