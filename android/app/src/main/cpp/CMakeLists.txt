cmake_minimum_required(VERSION 3.18)
project(apfront C)
set(CORE ${CMAKE_SOURCE_DIR}/../../../../..)
set(SEVEN ${CORE}/deps/7zip)
add_library(apfront SHARED front.c seven.c
    ${SEVEN}/7zArcIn.c ${SEVEN}/7zBuf.c ${SEVEN}/7zCrc.c ${SEVEN}/7zCrcOpt.c ${SEVEN}/7zDec.c ${SEVEN}/7zStream.c ${SEVEN}/Bcj2.c ${SEVEN}/Bra.c
    ${SEVEN}/Bra86.c ${SEVEN}/BraIA64.c ${SEVEN}/CpuArch.c ${SEVEN}/Delta.c ${SEVEN}/Lzma2Dec.c ${SEVEN}/LzmaDec.c)
target_include_directories(apfront PRIVATE ${CORE}/libretro-common/include ${SEVEN})
target_compile_definitions(apfront PRIVATE _7ZIP_ST)
target_compile_options(apfront PRIVATE -O2 -Wall)
target_link_options(apfront PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(apfront GLESv2 log dl z)
