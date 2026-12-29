# Static builds of libopenmpt (tracker modules) and TagLib (tags) for one Android ABI.
cmake_minimum_required(VERSION 3.22)
project(faceplate_native_deps C CXX)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# the last one keeps the folders of this computer out of the libraries
add_compile_options(-ffunction-sections -fdata-sections "-ffile-prefix-map=${SOURCES}/=")

set(OPENMPT ${SOURCES}/libopenmpt)
file(GLOB OPENMPT_FILES ${OPENMPT}/common/*.cpp ${OPENMPT}/sounddsp/*.cpp ${OPENMPT}/soundlib/*.cpp ${OPENMPT}/soundlib/plugins/*.cpp
     ${OPENMPT}/soundlib/plugins/dmo/*.cpp ${OPENMPT}/libopenmpt/*.cpp)
file(GLOB_RECURSE OPENMPT_BASE ${OPENMPT}/src/*.cpp)
add_library(openmpt STATIC ${OPENMPT_FILES} ${OPENMPT_BASE})
target_include_directories(openmpt PRIVATE ${OPENMPT} ${OPENMPT}/src ${OPENMPT}/common ${OPENMPT}/build/svn_version)
target_compile_definitions(openmpt PRIVATE LIBOPENMPT_BUILD MPT_WITH_ZLIB)
target_compile_options(openmpt PRIVATE -w)
install(TARGETS openmpt DESTINATION lib)
install(FILES ${OPENMPT}/libopenmpt/libopenmpt.h ${OPENMPT}/libopenmpt/libopenmpt_config.h ${OPENMPT}/libopenmpt/libopenmpt_version.h
        ${OPENMPT}/libopenmpt/libopenmpt_stream_callbacks_buffer.h DESTINATION include/libopenmpt)

set(BUILD_BINDINGS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(utf8cpp_INCLUDE_DIR ${SOURCES}/utfcpp/source CACHE PATH "" FORCE)
add_subdirectory(${SOURCES}/taglib taglib)
