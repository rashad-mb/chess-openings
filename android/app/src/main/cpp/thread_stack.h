// Included before every engine file. Stockfish sets the stack size of its threads only on Apple systems, so this
// reads that part of the engine as if on one. The include guard keeps the result for the rest of the file.
#pragma once
#include <pthread.h>
#include <cstddef>
#include <thread>
#include <utility>

#ifndef __APPLE__
#define __APPLE__
#include "Stockfish/thread_win32_osx.h"
#undef __APPLE__
#endif
