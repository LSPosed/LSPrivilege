cmake_minimum_required(VERSION 3.22.1)
project(diagnose_native LANGUAGES C)
add_library(diagnose_counter SHARED diagnose_counter.c)
set_target_properties(diagnose_counter PROPERTIES C_STANDARD 11 C_STANDARD_REQUIRED YES)
