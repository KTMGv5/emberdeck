cmake_minimum_required(VERSION 3.22.1)
project(emberdeck LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# RetroAchievements' library, without what only disc and 3DS games need
file(GLOB RCHEEVOS_SOURCES CONFIGURE_DEPENDS rcheevos/src/api/*.c rcheevos/src/client/*.c rcheevos/src/hash/*.c
    rcheevos/src/libretro/*.c rcheevos/src/runtime/*.c rcheevos/src/util/*.c)
list(FILTER RCHEEVOS_SOURCES EXCLUDE REGEX "raintegration|rc_hash_encrypted|/aes\\.c")
add_library(rcheevos STATIC ${RCHEEVOS_SOURCES})
target_include_directories(rcheevos PUBLIC rcheevos/include rcheevos/src PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_definitions(rcheevos PUBLIC RC_CLIENT_SUPPORTS_HASH RC_HASH_NO_ENCRYPTED RC_DISABLE_LUA)
target_compile_options(rcheevos PRIVATE -O2 -w)

add_library(
    emberdeck
    SHARED
    jni_bridge.cpp
    libretro_host.cpp
    gl_renderer.cpp
    audio_engine.cpp
    netpacket_bridge.cpp
    achievements.cpp
)

target_include_directories(emberdeck PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

find_library(log-lib log)
find_library(android-lib android)
find_library(glesv3-lib GLESv3)
find_library(egl-lib EGL)
find_library(aaudio-lib aaudio)

target_link_options(emberdeck PRIVATE -Wl,-z,max-page-size=16384)

target_link_libraries(
    emberdeck
    ${glesv3-lib}
    ${egl-lib}
    ${aaudio-lib}
    ${log-lib}
    ${android-lib}
    rcheevos
    dl
)

# Has to be loaded before everything else, see linked_files.cpp
add_library(emberfiles SHARED linked_files.cpp)
target_compile_options(emberfiles PRIVATE -fno-exceptions -fno-rtti)
target_link_options(emberfiles PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,global -nostdlib++)
target_link_libraries(emberfiles dl)
