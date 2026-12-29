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
    vulkan_renderer.cpp
    audio_engine.cpp
    microphone.cpp
    camera.cpp
    netpacket_bridge.cpp
    achievements.cpp
)

target_include_directories(emberdeck PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

# Vulkan takes its shaders compiled. As lists of numbers they can go right into the source.
set(SHADERS picture.vert picture.frag glow_sample.frag glow.frag)
foreach(shader ${SHADERS})
    set(made ${CMAKE_CURRENT_BINARY_DIR}/shaders/${shader}.inc)
    add_custom_command(
        OUTPUT ${made}
        COMMAND ${ANDROID_NDK}/shader-tools/${ANDROID_HOST_TAG}/glslc -O -Werror -mfmt=num -o ${made} ${CMAKE_CURRENT_SOURCE_DIR}/shaders/${shader}
        DEPENDS shaders/${shader}
        VERBATIM
    )
    target_sources(emberdeck PRIVATE ${made})
endforeach()
file(MAKE_DIRECTORY ${CMAKE_CURRENT_BINARY_DIR}/shaders)
target_include_directories(emberdeck PRIVATE ${CMAKE_CURRENT_BINARY_DIR}/shaders)

find_library(log-lib log)
find_library(android-lib android)
find_library(glesv3-lib GLESv3)
find_library(egl-lib EGL)
find_library(vulkan-lib vulkan)
find_library(aaudio-lib aaudio)
find_library(mediandk-lib mediandk)

target_link_options(emberdeck PRIVATE -Wl,-z,max-page-size=16384)

target_link_libraries(
    emberdeck
    ${glesv3-lib}
    ${egl-lib}
    ${vulkan-lib}
    ${aaudio-lib}
    ${mediandk-lib}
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
