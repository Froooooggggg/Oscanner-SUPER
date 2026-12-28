# The DSP compiler logs __FILE__ in diagnostics. Remove host paths at compile time.
get_filename_component(llama_root "${CMAKE_SOURCE_DIR}/../../../.." ABSOLUTE)
add_compile_options("-ffile-prefix-map=${llama_root}=llama.cpp"
                    "-ffile-prefix-map=${CMAKE_BINARY_DIR}=build"
                    "-ffile-prefix-map=${HEXAGON_SDK_ROOT}=sdk")
# Clean non-runtime compiler/linker metadata BEFORE upstream adds the SWIV section.
find_program(htp_copy hexagon-llvm-objcopy PATHS "${HEXAGON_TOOLS_ROOT}/Tools/bin"
             NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH REQUIRED)
list(APPEND CMAKE_C_CREATE_SHARED_LIBRARY
     "\"${htp_copy}\" --remove-section=.comment --remove-section=.note.llvm.cgmdinfo <TARGET>")
