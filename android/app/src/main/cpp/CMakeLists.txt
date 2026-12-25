cmake_minimum_required(VERSION 3.18)
project(engine CXX)

# The same engine as the iPhone app.
set(ENGINE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../Engine)
file(GLOB_RECURSE STOCKFISH ${ENGINE}/Stockfish/*.cpp)

add_library(engine SHARED EngineJni.cpp ${ENGINE}/EngineBridge.cpp ${STOCKFISH})
set_target_properties(engine PROPERTIES CXX_STANDARD 11 CXX_STANDARD_REQUIRED ON)
target_include_directories(engine PRIVATE ${ENGINE})
# Threads get a stack of 1 MB on Android, which is too little for a deep search. This header sets it to 8 MB, as on
# the iPhone.
target_compile_options(engine PRIVATE -O3 -w -DNDEBUG -include ${CMAKE_CURRENT_SOURCE_DIR}/thread_stack.h)
if(CMAKE_SIZEOF_VOID_P EQUAL 8)
  target_compile_definitions(engine PRIVATE IS_64BIT)
endif()

if(ANDROID)
  target_link_options(engine PRIVATE -Wl,-z,max-page-size=16384)
else()
  find_package(Threads REQUIRED)
  target_link_libraries(engine PRIVATE Threads::Threads)
  target_include_directories(engine PRIVATE ${JNI_INCLUDE} ${JNI_INCLUDE}/linux ${JNI_INCLUDE}/darwin)
endif()
