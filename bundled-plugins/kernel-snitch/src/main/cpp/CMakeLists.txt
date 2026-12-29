cmake_minimum_required(VERSION 3.20)
project(lsprivilege_kernel_snitch LANGUAGES C)

option(KS_BUILD_TESTS "Build host-portable contract tests" OFF)

if(ANDROID OR CMAKE_SYSTEM_NAME STREQUAL "Linux")
    add_library(lsprivilege_kernel_snitch SHARED kernel_snitch.c)
    target_compile_features(lsprivilege_kernel_snitch PRIVATE c_std_11)
    target_compile_definitions(lsprivilege_kernel_snitch PRIVATE _GNU_SOURCE)
    target_compile_options(lsprivilege_kernel_snitch PRIVATE
        -Wall -Wextra -Werror -Wpedantic -fvisibility=hidden
    )
    target_link_options(lsprivilege_kernel_snitch PRIVATE
        "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
        -Wl,--no-undefined
    )
    find_package(Threads REQUIRED)
    target_link_libraries(lsprivilege_kernel_snitch PRIVATE Threads::Threads)
    if(ANDROID)
    target_link_libraries(lsprivilege_kernel_snitch PRIVATE log)

    add_executable(
        kernel_snitch_a301so_device_test
        kernel_snitch.c
        ../../test/cpp/kernel_snitch_a301so_device_test.c
    )
    target_include_directories(kernel_snitch_a301so_device_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_compile_features(kernel_snitch_a301so_device_test PRIVATE c_std_11)
    target_compile_definitions(kernel_snitch_a301so_device_test PRIVATE _GNU_SOURCE)
    target_compile_options(kernel_snitch_a301so_device_test PRIVATE
        -Wall -Wextra -Werror -Wpedantic
    )
    target_link_options(kernel_snitch_a301so_device_test PRIVATE -Wl,--no-undefined)
    target_link_libraries(kernel_snitch_a301so_device_test PRIVATE log)
    endif()
endif()

if(KS_BUILD_TESTS)
    enable_testing()
    add_executable(kernel_snitch_contract_test ../../test/cpp/kernel_snitch_contract_test.c)
    target_include_directories(kernel_snitch_contract_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_compile_features(kernel_snitch_contract_test PRIVATE c_std_11)
    target_compile_options(kernel_snitch_contract_test PRIVATE -Wall -Wextra -Werror -Wpedantic -UNDEBUG)
    add_test(NAME kernel_snitch_contract_test COMMAND kernel_snitch_contract_test)
endif()
