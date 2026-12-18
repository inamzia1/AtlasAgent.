#include <jni.h>
#include <array>
#include <thread>
#include <cstdint>
#include "model_header.hpp"

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_atlas_sovereign_runtime_NativeBridge_inspectHeader(JNIEnv* env,jobject,jbyteArray input) {
    std::array<uint8_t,24> data{};
    const jsize n=input==nullptr?0:env->GetArrayLength(input);
    if(n>=24) env->GetByteArrayRegion(input,0,24,reinterpret_cast<jbyte*>(data.data()));
    if(env->ExceptionCheck()) return nullptr;
    const auto result=atlas::inspect_header(data.data(),n>=24?24:0);
    const jlong output[]={static_cast<jlong>(result.status),static_cast<jlong>(result.version),static_cast<jlong>(result.tensors),static_cast<jlong>(result.metadata)};
    jlongArray array=env->NewLongArray(4);
    if(array) env->SetLongArrayRegion(array,0,4,output);
    return array;
}
extern "C" JNIEXPORT jint JNICALL
Java_com_atlas_sovereign_runtime_NativeBridge_hardwareThreads(JNIEnv*,jobject) {
    const auto n=std::thread::hardware_concurrency();
    return n>0?static_cast<jint>(n):1;
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_atlas_sovereign_runtime_NativeBridge_architecture(JNIEnv* env,jobject) {
#if defined(__aarch64__)
    return env->NewStringUTF("arm64-v8a");
#elif defined(__x86_64__)
    return env->NewStringUTF("x86_64");
#else
    return env->NewStringUTF("unknown");
#endif
}
