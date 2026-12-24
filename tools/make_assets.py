"""Regenerates Resources/openings.tsv, the piece images and the app icon.

Usage: make_assets.py <dir with lichess chess-openings a-e.tsv> <dir with cburnett svgs>
Needs: pip install chess cairosvg
"""
import csv, io, json, pathlib, sys
import cairosvg, chess, chess.pgn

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

knight = (pieces / "wN.svg").read_text()
inner = knight[knight.index(">") + 1 : knight.rindex("</svg>")]
squares = "".join(
    f'<rect x="{x*512}" y="{y*512}" width="512" height="512" fill="{"#2f6f5e" if (x+y)%2 else "#3b8671"}"/>'
    for x in range(2) for y in range(2))
icon = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024">{squares}'
        f'<g transform="translate(152 140) scale(16)">{inner}</g></svg>')
folder = assets / "AppIcon.appiconset"
write(folder, {"images": [{"filename": "icon.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}]})
cairosvg.svg2png(bytestring=icon.encode(), write_to=str(folder / "icon.png"), output_width=1024, output_height=1024)
