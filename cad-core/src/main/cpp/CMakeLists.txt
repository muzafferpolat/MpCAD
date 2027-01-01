cmake_minimum_required(VERSION 3.22.1)
project(mpcad_dwg LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Opt-in switch for linking an externally supplied LibreDWG build (GPL-3.0).
# Kept OFF by default so core MpCAD builds remain GPL-free and NDK-optional.
option(ENABLE_LIBREDWG "Link external LibreDWG C library into libmpcad_dwg.so" OFF)
set(LIBREDWG_INCLUDE_DIR "" CACHE PATH "Path to LibreDWG headers (dwg.h)")
set(LIBREDWG_LIBRARY "" CACHE FILEPATH "Path to compiled libredwg.a or libredwg.so")

add_library(mpcad_dwg SHARED
  dwg_jni.cpp
)

find_library(log-lib log)
target_link_libraries(mpcad_dwg PRIVATE ${log-lib})

if(ENABLE_LIBREDWG)
  if(NOT LIBREDWG_INCLUDE_DIR OR NOT LIBREDWG_LIBRARY)
    message(FATAL_ERROR "ENABLE_LIBREDWG=ON requires LIBREDWG_INCLUDE_DIR and LIBREDWG_LIBRARY.")
  endif()
  if(NOT EXISTS "${LIBREDWG_INCLUDE_DIR}/dwg.h")
    message(FATAL_ERROR "dwg.h not found in LIBREDWG_INCLUDE_DIR=${LIBREDWG_INCLUDE_DIR}")
  endif()
  if(NOT EXISTS "${LIBREDWG_LIBRARY}")
    message(FATAL_ERROR "LibreDWG binary not found at LIBREDWG_LIBRARY=${LIBREDWG_LIBRARY}")
  endif()
  target_compile_definitions(mpcad_dwg PRIVATE HAVE_LIBREDWG=1)
  target_include_directories(mpcad_dwg PRIVATE "${LIBREDWG_INCLUDE_DIR}")
  target_link_libraries(mpcad_dwg PRIVATE "${LIBREDWG_LIBRARY}" m)
  message(STATUS "mpcad_dwg: LibreDWG backend ENABLED (${LIBREDWG_LIBRARY})")
else()
  target_compile_definitions(mpcad_dwg PRIVATE HAVE_LIBREDWG=0)
  message(STATUS "mpcad_dwg: LibreDWG backend DISABLED (header-validation stub only)")
endif()
