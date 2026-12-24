#include "EngineBridge.h"

#include <cstring>
#include <iostream>
#include <string>

#include "Stockfish/bitboard.h"
#include "Stockfish/endgame.h"
#include "Stockfish/position.h"
#include "Stockfish/search.h"
#include "Stockfish/thread.h"
#include "Stockfish/tt.h"
#include "Stockfish/uci.h"

namespace PSQT { void init(); }

static void start_engine() {
    static bool started = false;
    if (started) return;
    started = true;
    std::cout.setstate(std::ios_base::failbit); // drop the engine's UCI chatter
    UCI::init(Options);
    PSQT::init();
    Bitboards::init();
    Position::init();
    Bitbases::init();
    Endgames::init();
    Threads.set(1); // must exist before the hash table can be resized
    Options["Hash"] = std::string("32");
    Search::clear();
}

int engine_analyse(const char *fen, const char *onlyMove, int depth, int maxLines, EngineLine *lines) {
    start_engine();
    Options["MultiPV"] = std::to_string(maxLines);

    StateListPtr states(new std::deque<StateInfo>(1));
    Position pos;
    pos.set(fen, false, &states->back(), Threads.main());
    if (MoveList<LEGAL>(pos).size() == 0) return 0;

    Search::LimitsType limits;
    limits.startTime = now();
    limits.depth = depth;
    if (onlyMove) {
        std::string text(onlyMove);
        Move m = UCI::to_move(pos, text);
        if (m == MOVE_NONE) return 0;
        limits.searchmoves.push_back(m);
    }

    Threads.start_thinking(pos, states, limits, false);
    Threads.main()->wait_for_search_finished();

    const Search::RootMoves &found = Threads.main()->rootMoves;
    int count = 0;
    for (const Search::RootMove &root : found) {
        if (count == maxLines) break;
        Value v = root.score;
        if (v == -VALUE_INFINITE) v = root.previousScore;
        if (v == -VALUE_INFINITE) break;
        EngineLine &line = lines[count++];
        std::strncpy(line.move, UCI::move(root.pv[0], false).c_str(), sizeof line.move - 1);
        line.move[sizeof line.move - 1] = 0;
        if (v >= VALUE_MATE_IN_MAX_PLY)
            line.centipawns = 10000 - (VALUE_MATE - v);
        else if (v <= VALUE_MATED_IN_MAX_PLY)
            line.centipawns = -10000 + (VALUE_MATE + v);
        else
            line.centipawns = v * 100 / PawnValueEg;
    }
    return count;
}
