cmake_minimum_required(VERSION 3.20)
project(lsprivilege_kernel_snitch LANGUAGES C)

option(GLKS_BUILD_TESTS "Build host-portable contract tests" OFF)

if(ANDROID)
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
    target_link_libraries(lsprivilege_kernel_snitch PRIVATE log)

    add_executable(
        glks_a301so_device_test
        kernel_snitch.c
        ../../test/cpp/glks_a301so_device_test.c
    )
    target_include_directories(glks_a301so_device_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_compile_features(glks_a301so_device_test PRIVATE c_std_11)
    target_compile_definitions(glks_a301so_device_test PRIVATE _GNU_SOURCE)
    target_compile_options(glks_a301so_device_test PRIVATE
        -Wall -Wextra -Werror -Wpedantic
    )
    target_link_options(glks_a301so_device_test PRIVATE -Wl,--no-undefined)
    target_link_libraries(glks_a301so_device_test PRIVATE log)
endif()

if(GLKS_BUILD_TESTS)
    enable_testing()
    add_executable(glks_contract_test ../../test/cpp/glks_contract_test.c)
    target_include_directories(glks_contract_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_compile_features(glks_contract_test PRIVATE c_std_11)
    target_compile_options(glks_contract_test PRIVATE -Wall -Wextra -Werror -Wpedantic -UNDEBUG)
    add_test(NAME glks_contract_test COMMAND glks_contract_test)
endif()
