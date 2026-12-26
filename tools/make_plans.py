#!/usr/bin/env python3
"""Makes Resources/plans.tsv: what strong players do next, by pawn structure.

    pip install chess
    tools/make_plans.py games/ [--test]
    tools/make_plans.py    # after a change to `plan`: only rewrites what the apps are tested against

games/ holds months of games as api.chess.com/pub/player/<name>/games/<year>/<month> returns them, one JSON file each.
Only games of 3 minutes or longer between players rated 2300 or more count. --test keeps a sixth of the games aside and
prints how often their players did what the plans say, instead of writing the files.

Every line of the table is one pawn structure, followed by ideas. A structure is the ranks of the pawns on the files c to
f, first the player's and then the opponent's, both seen from White's side after turning the board for Black, with 0 for
no pawn. If a structure is too rare, the one without the f-pawns counts (it starts with B), then the one with only the d-
and e-pawns (C).

An idea is `<kings><piece><route> <percent> <score> <time>`: "Nd2f1 48 640 25". `kings` is only there for the pawns on the
a-, b-, g- and h-files: where both kings are, K for kingside, Q for queenside and C for the center. `percent` is how many
players did it within eleven moves, `score` ranks ideas, and `time` is when they did it, in tenths of a move.
"""
import collections, glob, json, math, multiprocessing, os, re, sys, zlib
import chess

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
RATING, FIRST, LAST, MOVES = 2300, 9, 24, 11
MINIMUM = 30  # games
LETTERS = " PNBRQK"


def turned(square, white): return square if white else square ^ 56


def structure(board, white):
    ranks = ""
    for side in (white, not white):
        for file in range(2, 6):
            found = [chess.square_rank(turned(s, white)) + 1 for s in board.pieces(chess.PAWN, side) if chess.square_file(s) == file]
            # The pawn that is furthest from promoting.
            ranks += str((min(found) if side == white else max(found)) if found else 0)
    return ranks


def keys(s): return ["A" + s, "B" + s[:3] + s[4:7], "C" + s[1:3] + s[5:7]]


def wing(board, side):
    file = chess.square_file(board.king(side))
    return "K" if file >= 6 else "Q" if file <= 2 else "C"


def context(kind, square, kings):
    return (kings if kind == chess.PAWN and chess.square_file(square) in (0, 1, 6, 7) else "") + LETTERS[kind] + chess.square_name(square)


def moves(game): return [t for t in re.sub(r"\{[^}]*\}|\d+\.(\.\.)?", "", game["pgn"].partition("\n\n")[2]).split() if t not in ("*", "1-0", "0-1", "1/2-1/2")]


def usable(path):
    try:
        games = json.load(open(path)).get("games", [])
    except ValueError:
        return
    for g in games:
        if g.get("rules") == "chess" and g.get("time_class") != "bullet" and "pgn" in g and "SetUp" not in g["pgn"] \
                and min(g["white"]["rating"], g["black"]["rating"]) >= RATING: yield g


def is_aside(game): return zlib.crc32(game["url"].encode()) % 6 == 0


def follow(played, start, white):
    """Where the pieces of one side go in the next moves: {square: [(square, move number)]}, until they take something."""
    now, routes, done = {}, {}, set()
    for i in range(start, min(start + 2 * MOVES, len(played))):
        move, takes, castles = played[i]
        a, b = move.from_square, move.to_square
        if (i - start) % 2:
            now[b] = None  # taken
            continue
        origin = now.pop(a, a)
        if castles:
            rook = (b + 1, b - 1) if chess.square_file(b) == 6 else (b - 2, b + 1)
            now[rook[1]] = now.pop(rook[0], rook[0])
            done.add(now[rook[1]])
        now[b] = origin
        if origin is None: continue
        if takes: done.add(origin)
        route = routes.setdefault(origin, [])
        if origin not in done and len(route) < 3: route.append((turned(b, white), (i - start) // 2))
    return routes


def count(job):
    path, skips = job
    present, hits, times, routes = (collections.Counter() for _ in range(4))
    games = 0
    for g in usable(path):
        if skips and is_aside(g): continue
        text = moves(g)
        if len(text) < 34: continue
        board, boards, played = chess.Board(), [], []
        try:
            for t in text[:LAST + 2 * MOVES]:
                if len(boards) <= LAST: boards.append(board.copy(stack=False))
                move = board.parse_san(t)
                played.append((move, board.is_capture(move), board.is_castling(move)))
                board.push(move)
        except ValueError:
            continue
        games += 1
        for white in (True, False):
            seen = set()
            for ply in range(FIRST, len(boards)):
                b = boards[ply]
                if b.turn != white: continue
                s = structure(b, white)
                if s in seen: continue
                seen.add(s)
                kings = wing(b, white) + wing(b, not white)
                levels = keys(s) + [""]
                paths = follow(played, ply, white)
                for square, piece in b.piece_map().items():
                    if piece.color != white: continue
                    c = context(piece.piece_type, turned(square, white), kings)
                    for level in levels: present[level, c] += 1
                    route = ()
                    for target, time in paths.get(square, []):
                        if target == turned(square, white) or target in route: break
                        route += (target,)
                        routes[c, route] += 1
                        for level in levels:
                            hits[level, c, target] += 1
                            times[level, c, target] += time
    return games, present, hits, times, routes


def table(files, skips):
    games, totals = 0, [collections.Counter() for _ in range(4)]
    with multiprocessing.Pool() as pool:
        for n, *parts in pool.imap_unordered(count, [(f, skips) for f in files]):
            games += n
            for total, part in zip(totals, parts): total.update(part)
    present, hits, times, routes = totals
    usual = {}
    for (c, route), n in routes.most_common():
        usual.setdefault((c, route[-1]), route)
    best = {}
    for (level, c, target), n in hits.items():
        seen = present[level, c]
        if not level or seen < MINIMUM: continue
        general = hits["", c, target] / present["", c]
        # Rare structures lean towards the general habit.
        share = (n + 10 * general) / (seen + 10)
        lift = share / general
        route, kind = usual[c, target], c[-3]
        castles = kind == "K" and c.endswith("e1") and target in (chess.C1, chess.G1)
        if share < .2 or (lift < 1.25 and share < .45) or (kind == "K" and not castles): continue
        score = share * (math.log(max(lift, 1)) + .12 * (len(route) > 1) + .1 * (kind == "P") + .15 * castles)
        idea = (round(1000 * score), c + "".join(chess.square_name(s) for s in route), round(100 * share), round(10 * times[level, c, target] / n))
        if idea > best.get((level, c), (0,)): best[level, c] = idea
    ideas = collections.defaultdict(dict)
    for (level, c), n in present.items():
        # Nothing stands out here, so more general structures don't count either.
        if level and n >= MINIMUM: ideas[level][c] = best.get((level, c))
    return games, ideas


def plan(board, white, ideas):
    """The reference for Core/Strategy.swift and Strategy.kt: up to three ideas that can be played one after the other."""
    levels, kings, found = keys(structure(board, white)), wing(board, white) + wing(board, not white), []
    for square, piece in board.piece_map().items():
        if piece.color != white: continue
        c = context(piece.piece_type, turned(square, white), kings)
        level = next((l for l in levels if c in ideas.get(l, {})), None)
        idea = level and ideas[level][c]
        if not idea: continue
        route = [turned(chess.parse_square(s), white) for s in re.findall("[a-h][1-8]", idea[1])]
        # A knight that hasn't moved yet should get there first.
        if piece.piece_type == chess.KNIGHT and any(
                s != square and chess.square_rank(turned(s, white)) == 0 and any(t in board.attacks(s) for t in route[1:])
                for s in board.pieces(chess.KNIGHT, white)): continue
        found.append((idea, route))
    found.sort(key=lambda x: (-x[0][0], x[0][1]))

    def fits(chosen):
        b = board.copy(stack=False)
        for _, route in chosen:
            for a, z in zip(route, route[1:]):
                b.turn, b.ep_square = white, None
                move = chess.Move(a, z)
                if not b.is_legal(move) or b.is_capture(move): return False
                b.push(move)
        return True

    chosen = []
    for x in found:
        new = sorted(chosen + [x], key=lambda i: (i[0][3], i[0][1]))
        if fits(new): chosen = new
        if len(chosen) == 3: break
    return chosen


def read():
    """The ideas in Resources/plans.tsv."""
    ideas = {}
    for line in open(os.path.join(ROOT, "Resources/plans.tsv")):
        level, *items = line.rstrip("\n").split("\t")
        ideas[level] = {}
        for parts in (item.split(" ") for item in items):
            c = re.match("[A-Z]+[a-h][1-8]", parts[0]).group()
            ideas[level][c] = (int(parts[2]), parts[0], int(parts[1]), int(parts[3])) if len(parts) > 1 else None
    return ideas


def write_tests():
    """Both apps are tested against these."""
    ideas = read()
    openings = [line.split("\t")[0] + " 0 1" for line in open(os.path.join(ROOT, "Resources/openings.tsv"))]
    with open(os.path.join(ROOT, "Tests/Fixtures/plans.tsv"), "w") as out:
        for fen in openings[::23]:
            board = chess.Board(fen)
            if board.is_check(): continue
            out.write("\t".join([fen] + [" ".join("".join(map(chess.square_name, r)) for _, r in plan(board, side, ideas)) for side in (board.turn, not board.turn)]) + "\n")


def main():
    if len(sys.argv) == 1: return write_tests()
    files, tests = sorted(glob.glob(os.path.join(sys.argv[1], "*.json"))), "--test" in sys.argv
    games, ideas = table(files, tests)
    print(games, "games,", len(ideas), "structures")
    if tests:
        shown = done = some = total = expected = 0
        for path in files[::2]:
            for g in usable(path):
                text = moves(g)
                if not is_aside(g) or len(text) < 42: continue
                board, played = chess.Board(), []
                for i, t in enumerate(text[:42]):
                    if i == 18: start = board.copy(stack=False)
                    move = board.parse_san(t)
                    played.append((move, board.is_capture(move), board.is_castling(move)))
                    board.push(move)
                chosen, paths = plan(start, True, ideas), follow(played, 18, True)
                total += 1
                if len(chosen) < 2: continue
                n = sum(route[-1] in [s for s, _ in paths.get(route[0], [])] for _, route in chosen)
                shown, done, some, expected = shown + 1, done + n, some + (n > 0), expected + sum(i[2] for i, _ in chosen) / 100
        print(f"{total} games: {shown / total:.0%} get a plan. In {some / shown:.0%} of those the player did one of its ideas;"
              f" {done / shown:.2f} on average, {expected / shown:.2f} expected.")
        return
    with open(os.path.join(ROOT, "Resources/plans.tsv"), "w") as out:
        for level in sorted(ideas):
            row = [f"{i[1]} {i[2]} {i[0]} {i[3]}" if i else c for c, i in sorted(ideas[level].items())]
            out.write("\t".join([level] + row) + "\n")
    write_tests()


if __name__ == "__main__": main()
