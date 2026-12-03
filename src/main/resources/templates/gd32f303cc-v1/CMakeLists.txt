cmake_minimum_required(VERSION 3.24)

# Configure with the Arm GNU toolchain even when an IDE opens this project without the provided
# presets (the presets stay the recommended, explicit path for reproducible builds).
if(NOT CMAKE_TOOLCHAIN_FILE AND NOT CMAKE_CROSSCOMPILING)
    include("${CMAKE_CURRENT_SOURCE_DIR}/cmake/arm-none-eabi.cmake")
endif()

project(gd32f303cc_demo VERSION 1.0 LANGUAGES C ASM)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)

if(NOT CMAKE_CROSSCOMPILING OR NOT CMAKE_C_COMPILER MATCHES "arm-none-eabi-gcc")
    message(FATAL_ERROR "Use cmake --preset debug (Arm GNU toolchain required)")
endif()

set(GD32_CLOCK "IRC8M" CACHE STRING "Clock: IRC8M, IRC8M_PLL120M, HXTAL_8M_PLL120M")
set_property(CACHE GD32_CLOCK PROPERTY STRINGS IRC8M IRC8M_PLL120M HXTAL_8M_PLL120M)
set(_vendor "${CMAKE_CURRENT_SOURCE_DIR}/third_party/gigadevice")
set(_device "${_vendor}/CMSIS/GD/GD32F30x")
set(_spl "${_vendor}/GD32F30x_standard_peripheral")
set(_linker "${CMAKE_CURRENT_SOURCE_DIR}/ld/gd32f303cct6.ld")

# Keep the imported vendor source intact; select the clock in a generated copy.
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${_device}/Source/system_gd32f30x.c")
file(READ "${_device}/Source/system_gd32f30x.c" _system)
set(_original "#define __SYSTEM_CLOCK_120M_PLL_HXTAL           (uint32_t)(120000000)")
if(GD32_CLOCK STREQUAL "IRC8M")
    set(_clock_define "#define __SYSTEM_CLOCK_IRC8M (uint32_t)(IRC8M_VALUE)")
elseif(GD32_CLOCK STREQUAL "IRC8M_PLL120M")
    set(_clock_define "#define __SYSTEM_CLOCK_120M_PLL_IRC8M (uint32_t)(120000000)")
elseif(GD32_CLOCK STREQUAL "HXTAL_8M_PLL120M")
    set(_clock_define "${_original}")
else()
    message(FATAL_ERROR "Unsupported GD32_CLOCK: ${GD32_CLOCK}")
endif()
string(FIND "${_system}" "${_original}" _clock_pos)
if(_clock_pos EQUAL -1)
    message(FATAL_ERROR "Vendor clock source changed; review clock selection")
endif()
string(REPLACE "${_original}" "${_clock_define}" _system "${_system}")
file(MAKE_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/generated/system_gd32f30x.c" "${_system}")

add_executable(firmware
    src/main.c
    startup/startup_gd32f30x_hd.S
    "${CMAKE_CURRENT_BINARY_DIR}/generated/system_gd32f30x.c"
    "${_spl}/Source/gd32f30x_gpio.c"
    "${_spl}/Source/gd32f30x_rcu.c"
)
set_target_properties(firmware PROPERTIES OUTPUT_NAME gd32f303cc SUFFIX .elf)
target_include_directories(firmware PRIVATE include)
target_include_directories(firmware SYSTEM PRIVATE
    "${_vendor}/CMSIS" "${_device}/Include" "${_spl}/Include")
target_compile_definitions(firmware PRIVATE GD32F30X_HD HXTAL_VALUE=8000000U)
set(_cpu -mcpu=cortex-m4 -mthumb -mfpu=fpv4-sp-d16 -mfloat-abi=hard)
target_compile_options(firmware PRIVATE ${_cpu}
    -ffunction-sections -fdata-sections -fno-common
    "$<$<COMPILE_LANGUAGE:C>:-Wall;-Wextra;-Werror=implicit-function-declaration>"
    "$<$<CONFIG:Debug>:-Og;-g3>"
    "$<$<CONFIG:Release>:-Os;-g>"
)
target_link_options(firmware PRIVATE ${_cpu}
    -nostartfiles --specs=nano.specs --specs=nosys.specs
    "-T${_linker}"
    -Wl,--gc-sections -Wl,--print-memory-usage -Wl,-z,noexecstack
    "-Wl,-Map=${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.map"
)
set_property(TARGET firmware APPEND PROPERTY LINK_DEPENDS "${_linker}")
add_custom_command(TARGET firmware POST_BUILD
    COMMAND "${CMAKE_OBJCOPY}" -O ihex $<TARGET_FILE:firmware> "${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.hex"
    COMMAND "${CMAKE_OBJCOPY}" -O binary $<TARGET_FILE:firmware> "${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.bin"
    COMMAND "${CMAKE_SIZE}" $<TARGET_FILE:firmware>
    BYPRODUCTS "${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.hex" "${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.bin"
    VERBATIM
)

find_package(Python3 REQUIRED COMPONENTS Interpreter)
enable_testing()
add_test(NAME firmware_layout
    COMMAND "${Python3_EXECUTABLE}" "${CMAKE_CURRENT_SOURCE_DIR}/scripts/verify_firmware.py"
        --elf $<TARGET_FILE:firmware> --nm "${CMAKE_NM}"
        --bin "${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.bin"
        --hex "${CMAKE_CURRENT_BINARY_DIR}/gd32f303cc.hex")
add_test(NAME vendor_integrity
    COMMAND "${Python3_EXECUTABLE}" "${CMAKE_CURRENT_SOURCE_DIR}/scripts/verify_vendor.py")

# Prefer the system upstream OpenOCD over an ESP32-specific binary on PATH.
find_program(OPENOCD_EXECUTABLE NAMES openocd PATHS /usr/bin NO_DEFAULT_PATH)
find_program(OPENOCD_EXECUTABLE NAMES openocd)
set(OPENOCD_SCRIPTS "" CACHE PATH "Optional OpenOCD scripts directory")
if(OPENOCD_EXECUTABLE STREQUAL "/usr/bin/openocd" AND NOT OPENOCD_SCRIPTS)
    set(OPENOCD_SCRIPTS "/usr/share/openocd/scripts" CACHE PATH "OpenOCD scripts directory" FORCE)
endif()
set(GD32_PROBE "stlink" CACHE STRING "Debug probe: stlink or cmsis-dap")
set_property(CACHE GD32_PROBE PROPERTY STRINGS stlink cmsis-dap)
if(NOT GD32_PROBE MATCHES "^(stlink|cmsis-dap)$")
    message(FATAL_ERROR "GD32_PROBE must be stlink or cmsis-dap")
endif()
if(OPENOCD_EXECUTABLE)
    set(_ocd_args)
    if(OPENOCD_SCRIPTS)
        list(APPEND _ocd_args -s "${OPENOCD_SCRIPTS}")
    endif()
    list(APPEND _ocd_args -s "${CMAKE_CURRENT_SOURCE_DIR}/openocd")
    set(_ocd_cfg "${CMAKE_CURRENT_SOURCE_DIR}/openocd/${GD32_PROBE}.cfg")
    add_custom_target(openocd-check
        COMMAND "${OPENOCD_EXECUTABLE}" ${_ocd_args} -c noinit -f "${_ocd_cfg}"
            -c "echo CONFIG_PARSED_WITHOUT_HARDWARE; echo [target names]; echo [gd32f303cc.cpu cget -work-area-size]; shutdown"
        COMMENT "Parse OpenOCD configuration without initializing a debug probe" VERBATIM)
    add_custom_target(flash
        COMMAND "${OPENOCD_EXECUTABLE}" ${_ocd_args} -f "${_ocd_cfg}"
            -c "program {$<TARGET_FILE:firmware>} verify reset exit"
        DEPENDS firmware USES_TERMINAL VERBATIM)
    add_custom_target(debug-server
        COMMAND "${OPENOCD_EXECUTABLE}" ${_ocd_args} -f "${_ocd_cfg}"
        USES_TERMINAL VERBATIM)
    message(STATUS "OpenOCD: ${OPENOCD_EXECUTABLE}; probe: ${GD32_PROBE}")
else()
    message(STATUS "OpenOCD not found; firmware build is available without flash/debug targets")
endif()
message(STATUS "GD32F303CCT6: Cortex-M4F, Flash 256 KiB, SRAM 48 KiB; clock: ${GD32_CLOCK}")
