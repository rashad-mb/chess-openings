#ifndef ENGINE_BRIDGE_H
#define ENGINE_BRIDGE_H

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    char move[6];   // UCI, NUL-terminated
    int centipawns; // from the side to move; mates are +-(10000 - plies)
    char line[64];  // the expected moves in UCI, separated by spaces, starting with `move`
} EngineLine;

/// Searches `fen` and fills `lines` with up to `maxLines` best moves, best first.
/// `onlyMove` restricts the search to one UCI move; pass NULL to search all of them.
/// Returns how many lines were written. Blocks, and must not be called concurrently.
int engine_analyse(const char *fen, const char *onlyMove, int depth, int maxLines, EngineLine *lines);

/// Ends the running search early, also from another thread, and every following one until it is called with 0. What a
/// search returns then is worth nothing.
void engine_set_stop(int isStopped);

/// Makes the next searches run at low priority, which phones do on their slower, much cooler cores.
void engine_set_background(int isBackground);

/// Called by the engine on its own thread before each search, because only a thread itself can change its priority.
void engine_thread_will_search(void);

#ifdef __cplusplus
}
#endif
#endif
