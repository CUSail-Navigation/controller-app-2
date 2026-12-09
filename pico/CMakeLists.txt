set(PICO_BOARD pico_w CACHE STRING "Board type" FORCE)

# == DO NOT EDIT THE FOLLOWING LINES for the Raspberry Pi Pico VS Code Extension to work ==
if(WIN32)
    set(USERHOME $ENV{USERPROFILE})
else()
    set(USERHOME $ENV{HOME})
endif()
set(sdkVersion 2.3.0)
set(toolchainVersion 14_2_Rel1)
set(picotoolVersion 2.3.0)
set(picoVscode ${USERHOME}/.pico-sdk/cmake/pico-vscode.cmake)
if (EXISTS ${picoVscode})
    include(${picoVscode})
endif()
# ====================================================================================

cmake_minimum_required(VERSION 3.13)

# Pull in Pico SDK (should be set in env or passed via -DPICO_SDK_PATH=...)
include(pico_sdk_import.cmake)

# IMPORTANT: Pico firmware version.
# IMPORTANT: BUMP THIS EVERY TIME YOU CHANGE THE FIRMWARE.
#   major (2.0.0): app <-> Pico protocol changes (phones AND Pico need reflashing);
#                  must match the app's major version, or the app refuses to connect
#   minor (1.1.0): new firmware feature
#   patch (1.0.1): fixes only
project(boat_controller VERSION 3.0.0 LANGUAGES C CXX ASM)
set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)

pico_sdk_init()

# Generate the GATT header from the .gatt profile file
set(GATT_FILE ${CMAKE_CURRENT_SOURCE_DIR}/boat_ctrl.gatt)
set(GATT_HEADER ${CMAKE_CURRENT_BINARY_DIR}/boat_ctrl.h)

# Find a real Python interpreter
find_package(Python3 REQUIRED COMPONENTS Interpreter)

add_custom_command(
    OUTPUT  ${GATT_HEADER}
    COMMAND ${Python3_EXECUTABLE} ${PICO_SDK_PATH}/lib/btstack/tool/compile_gatt.py
                    ${GATT_FILE} ${GATT_HEADER}
    DEPENDS ${GATT_FILE}
    COMMENT "Compiling GATT profile"
)
add_custom_target(gatt_header DEPENDS ${GATT_HEADER})

add_executable(boat_controller
    server.c
)

add_dependencies(boat_controller gatt_header)

# Version: embedded in the .uf2 (shown by `picotool info`) and passed to the code,
# which serves it to the app as the Device Information "Firmware Revision".
pico_set_program_version(boat_controller "${PROJECT_VERSION}")
target_compile_definitions(boat_controller PRIVATE FIRMWARE_VERSION="${PROJECT_VERSION}")

target_include_directories(boat_controller PRIVATE
    ${CMAKE_CURRENT_BINARY_DIR}   # for generated boat_controller.h
    ${CMAKE_CURRENT_SOURCE_DIR}
)

target_link_libraries(boat_controller
    pico_stdlib
    hardware_adc
    hardware_uart
    hardware_gpio
    pico_btstack_ble
    pico_btstack_cyw43
    pico_cyw43_arch_none
)

# Enable USB serial output (use pico_enable_stdio_uart if you prefer UART)
pico_enable_stdio_usb(boat_controller 1)
pico_enable_stdio_uart(boat_controller 0)

pico_add_extra_outputs(boat_controller)
