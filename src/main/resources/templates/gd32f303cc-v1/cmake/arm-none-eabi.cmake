set(CMAKE_SYSTEM_NAME Generic)
set(CMAKE_SYSTEM_PROCESSOR arm)
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)

# Optional: cmake --preset debug -DARM_GCC_ROOT=/path/to/toolchain
set(ARM_GCC_ROOT "" CACHE PATH "Arm GNU Toolchain installation directory")
if(ARM_GCC_ROOT)
    set(_arm_hints "${ARM_GCC_ROOT}/bin")
endif()
find_program(CMAKE_C_COMPILER arm-none-eabi-gcc HINTS ${_arm_hints} REQUIRED)
set(CMAKE_ASM_COMPILER "${CMAKE_C_COMPILER}")
get_filename_component(_arm_bin "${CMAKE_C_COMPILER}" DIRECTORY)
# GDB is optional: firmware builds without a debugger. The plugin checks it separately
# for the debug guide.
foreach(_tool IN ITEMS ar ranlib objcopy objdump size nm readelf)
    string(TOUPPER "${_tool}" _name)
    find_program(CMAKE_${_name} arm-none-eabi-${_tool} HINTS "${_arm_bin}" REQUIRED)
endforeach()
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE ONLY)

find_program(CMAKE_GDB arm-none-eabi-gdb HINTS "${_arm_bin}")
if(NOT CMAKE_GDB)
    message(STATUS "arm-none-eabi-gdb not found; firmware builds, debugging needs it")
endif()
