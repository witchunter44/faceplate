cmake_minimum_required(VERSION 3.22)
project(faceplate CXX)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# FACEPLATE_NATIVE is where tools/build-ffmpeg.sh and tools/build-deps.sh leave their results
set(OUT ${FACEPLATE_NATIVE}/out/${ANDROID_ABI})
if(NOT EXISTS ${OUT}/lib/libavcodec.a)
  message(FATAL_ERROR "Native libraries for ${ANDROID_ABI} are missing in ${OUT}. See docs/BUILDING.md.")
endif()

add_library(core STATIC decoder.cpp ffmpeg_decoder.cpp module_decoder.cpp dsp.cpp linear.cpp loudness.cpp dsd.cpp usb_audio.cpp engine.cpp metadata.cpp)
target_include_directories(core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR} ${OUT}/include)
target_compile_options(core PRIVATE -Wall -Wextra -O2 -ffunction-sections -fdata-sections)
target_link_libraries(core PUBLIC ${OUT}/lib/libavformat.a ${OUT}/lib/libavcodec.a ${OUT}/lib/libswresample.a ${OUT}/lib/libavutil.a
                      ${OUT}/lib/libopenmpt.a ${OUT}/lib/libtag.a z m)

add_library(faceplate SHARED jni.cpp)
target_link_libraries(faceplate PRIVATE core)
target_link_options(faceplate PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-Bsymbolic -Wl,-z,max-page-size=16384)

option(FACEPLATE_TESTS "Build the command line test program" OFF)
if(FACEPLATE_TESTS)
  add_executable(engine_test ${CMAKE_CURRENT_SOURCE_DIR}/../../test-native/engine_test.cpp)
  target_link_libraries(engine_test PRIVATE core)
  add_executable(fake_dac ${CMAKE_CURRENT_SOURCE_DIR}/../../test-native/fake_dac.cpp)
endif()
