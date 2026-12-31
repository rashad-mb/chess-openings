"""Writes Resources/pieces.txt: the shapes of the pieces, drawn for this app on a field of 45 by 45.

Both apps fill them in the colors of the theme. A line has the letter of the piece and one path for each shape, made of
absolute M, L, C and Z. The line "shade" is the darker right half of every piece.

Needs: pip install svgelements
"""
import pathlib
from svgelements import Arc, Circle, Close, CubicBezier, Line, Move, Path, QuadraticBezier, Rect

BASE = Path(Rect(9.5, 34, 26, 6.5, 3.2, 3.2))
def circle(x, y, r): return Path(Circle(x, y, r))

PIECES = {
    "P": ["M22.5 17c-6 1.5-3.5 10-9.5 18h19c-6-8-3.5-16.5-9.5-18z", circle(22.5, 14.5, 7)],
    "N": ["M12.5 35c-.5-7.5 4-11 7-15-3 .5-5 1.5-6.5 4-1 1.3-3.2 1-4.2-.6-1-1.7-.8-3.2.2-4.7l5-8 .3-5.2 4.7 3.2c10-.2 16.5 7.3 14.5 26.3z"],
    "B": [circle(22.5, 6, 2.8), "M22.5 8c7.5 5.5 10 10.5 10 15 0 4-3 6-4.5 7l3 5h-17l3-5c-1.5-1-4.5-3-4.5-7 0-4.5 2.5-9.5 10-15z"],
    "R": ["M11 7.5h6v4h3v-4h5v4h3v-4h6v10l-3.5 3.5 1.5 14h-19l1.5-14-3.5-3.5z"],
    "Q": ["M9.5 13.5l6 8 2.5-12 4.5 10.5 4.5-10.5 2.5 12 6-8-3.5 21.5h-19z",
          *(circle(x, y, 2.5) for x, y in ((9.3, 12), (18, 8), (27, 8), (35.7, 12)))],
    "K": ["M20.7 3h3.6v3.2h3.2v3.4h-3.2v5h-3.6v-5h-3.2V6.2h3.2z",
          "M22.5 18c2-5 6-6.5 9-5.5 5.5 1.8 5 9 .5 13.5l-2.5 9h-14l-2.5-9c-4.5-4.5-5-11.7.5-13.5 3-1 7 .5 9 5.5z"],
}
SHADE = "M27 0q4 22-3 45h21V0z"

def number(x): return f"{x:.2f}".rstrip("0").rstrip(".")
def absolute(path):
    out = []
    def add(letter, *points): out.append(letter + " ".join(f"{number(p.x)} {number(p.y)}" for p in points))
    for part in Path(path):
        if isinstance(part, Move): add("M", part.end)
        elif isinstance(part, Close): out.append("Z")
        elif isinstance(part, Line): add("L", part.end)
        elif isinstance(part, CubicBezier): add("C", part.control1, part.control2, part.end)
        elif isinstance(part, QuadraticBezier):
            a, c, b = part.start, part.control, part.end
            add("C", a + (c - a) * (2 / 3), b + (c - b) * (2 / 3), b)
        elif isinstance(part, Arc):
            for curve in part.as_cubic_curves(): add("C", curve.control1, curve.control2, curve.end)
    return "".join(out)

root = pathlib.Path(__file__).resolve().parent.parent
lines = ["\t".join([letter, *map(absolute, [*shapes, BASE])]) for letter, shapes in PIECES.items()]
(root / "Resources/pieces.txt").write_text("\n".join([*lines, f"shade\t{absolute(SHADE)}"]) + "\n")
