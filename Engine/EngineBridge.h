#ifndef ENGINE_BRIDGE_H
#define ENGINE_BRIDGE_H

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    char move[6];   // UCI, NUL-terminated
    int centipawns; // from the side to move; mates are +-(10000 - plies)
} EngineLine;

/// Searches `fen` and fills `lines` with up to `maxLines` best moves, best first.
/// `onlyMove` restricts the search to one UCI move; pass NULL to search all of them.
/// Returns how many lines were written. Blocks, and must not be called concurrently.
int engine_analyse(const char *fen, const char *onlyMove, int depth, int maxLines, EngineLine *lines);

#ifdef __cplusplus
}
#endif
#endif
