# The part of the model that looks at pages keeps its weights as half precision fractions. On phones the engine turns them into usual ones again for
# every single multiplication, which takes longer than multiplying. Its fast way of doing it is there, but left out on the newest processors, and on
# others with half precision arithmetic it does not expect the other side to be usual fractions. So both are put right. The results stay the same
function(change file old new)
    file(READ ${file} text)
    string(FIND "${text}" "${new}" done)
    if(NOT done EQUAL -1)
        return()
    endif()
    string(FIND "${text}" "${old}" at)
    if(at EQUAL -1)
        message(FATAL_ERROR "${file} has changed, see patch.cmake")
    endif()
    string(REPLACE "${old}" "${new}" text "${text}")
    file(WRITE ${file} "${text}")
endfunction()

set(cpu vendor/llama.cpp/ggml/src/ggml-cpu)
change(${cpu}/ggml-cpu.c "#undef GGML_USE_LLAMAFILE" "// llamafile is used for fractions")
change(${cpu}/llamafile/sgemm.cpp "    switch (Atype) {

    case GGML_TYPE_F32: {" "#if defined(__ARM_FEATURE_SVE) || defined(__ARM_FEATURE_MATMUL_INT8)
    if (Atype != GGML_TYPE_F16)
        return false;
#endif

    switch (Atype) {

    case GGML_TYPE_F32: {")
set(block "        if (Btype == GGML_TYPE_F32) {
            tinyBLAS<4, float32x4_t, float32x4_t, ggml_fp16_t, float, float> tb{ params,
                k, (const ggml_fp16_t *)A, lda,
                (const float *)B, ldb,
                (float *)C, ldc};
            return tb.matmul(m, n);
        }
")
change(${cpu}/llamafile/sgemm.cpp "#elif defined(__ARM_NEON) && !defined(_MSC_VER)
${block}" "        // usual fractions on the other side
${block}#elif defined(__ARM_NEON) && !defined(_MSC_VER)
${block}")
