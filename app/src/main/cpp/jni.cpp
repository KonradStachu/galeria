#include <android/log.h>
#include <jni.h>
#include <mutex>

#include "ggml-backend.h"
#include "llama.h"
#include "mtmd-helper.h"
#include "reader.h"

namespace {
std::string text(JNIEnv * env, jbyteArray bytes) {
    std::string all(env->GetArrayLength(bytes), '\0');
    env->GetByteArrayRegion(bytes, 0, (jsize) all.size(), reinterpret_cast<jbyte *>(all.data()));
    return all;
}

// as bytes: Java's own way of passing text breaks on some characters
jbyteArray bytes(JNIEnv * env, const std::string & all) {
    jbyteArray result = env->NewByteArray((jsize) all.size());
    if (result) env->SetByteArrayRegion(result, 0, (jsize) all.size(), reinterpret_cast<const jbyte *>(all.data()));
    return result;
}

void log(ggml_log_level level, const char * line, void *) {
    if (level >= GGML_LOG_LEVEL_WARN && level != GGML_LOG_LEVEL_CONT) __android_log_write(ANDROID_LOG_WARN, "reader", line);
}

void prepare() {
    static std::once_flag once;
    std::call_once(once, [] {
        llama_log_set(log, nullptr);
        mtmd_helper_log_set(log, nullptr);
        // from the newest processors on, the first one that fits is the fastest
        for (const char * kind : {"armv9.2_2", "armv9.2_1", "armv9.0_1", "armv8.6_1", "armv8.2_2", "armv8.2_1", "armv8.0_1"}) {
            if (ggml_backend_load((std::string("libggml-cpu-android_") + kind + ".so").c_str())) break;
        }
        llama_backend_init();
    });
}

Reader * of(jlong handle) { return reinterpret_cast<Reader *>(handle); }
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_fossify_gallery_extras_NativeReader_open(JNIEnv * env, jclass, jbyteArray model, jbyteArray eyes, jint threads, jobjectArray error) {
    prepare();
    std::string why;
    auto reader = Reader::open(text(env, model), text(env, eyes), threads, why);
    if (!reader) env->SetObjectArrayElement(error, 0, env->NewStringUTF(why.c_str()));
    return reinterpret_cast<jlong>(reader.release());
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_fossify_gallery_extras_NativeReader_read(JNIEnv * env, jclass, jlong handle, jobjectArray pages, jintArray sizes, jbyteArray question, jint most, jobject listener) {
    std::vector<Page> all(env->GetArrayLength(pages));
    jint * size = env->GetIntArrayElements(sizes, nullptr);
    for (size_t i = 0; i < all.size(); i++) {
        auto one = static_cast<jbyteArray>(env->GetObjectArrayElement(pages, (jsize) i));
        all[i] = {size[2 * i], size[2 * i + 1], std::vector<unsigned char>(env->GetArrayLength(one))};
        env->GetByteArrayRegion(one, 0, (jsize) all[i].pixels.size(), reinterpret_cast<jbyte *>(all[i].pixels.data()));
        env->DeleteLocalRef(one);
    }
    env->ReleaseIntArrayElements(sizes, size, JNI_ABORT);
    const auto heard = env->GetMethodID(env->GetObjectClass(listener), "pagesRead", "(F)V");
    return bytes(env, of(handle)->read(all, text(env, question), most, [&](float part) { env->CallVoidMethod(listener, heard, part); }));
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_fossify_gallery_extras_NativeReader_judge(JNIEnv * env, jclass, jlong handle, jbyteArray story, jobjectArray questions) {
    std::vector<std::string> all;
    for (jsize i = 0; i < env->GetArrayLength(questions); i++) {
        auto one = static_cast<jbyteArray>(env->GetObjectArrayElement(questions, i));
        all.push_back(text(env, one));
        env->DeleteLocalRef(one);
    }
    const auto answers = of(handle)->judge(text(env, story), all);
    jfloatArray result = env->NewFloatArray((jsize) answers.size());
    if (result) env->SetFloatArrayRegion(result, 0, (jsize) answers.size(), answers.data());
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_org_fossify_gallery_extras_NativeReader_stop(JNIEnv *, jclass, jlong handle) { of(handle)->stop(); }

extern "C" JNIEXPORT void JNICALL
Java_org_fossify_gallery_extras_NativeReader_close(JNIEnv *, jclass, jlong handle) { delete of(handle); }
