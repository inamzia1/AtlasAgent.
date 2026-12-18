#include <jni.h>
#include <algorithm>
#include <memory>
#include <string>
#include <vector>
#include "whisper.h"

// Runs on the recorder's single worker after a command ends. A new context per utterance
// keeps wake-word-only standby small and prevents transcript history crossing requests.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_atlas_speech_UrduSpeech_recognize(JNIEnv *env, jobject, jstring path, jshortArray input, jint threads, jboolean automatic) {
    const jsize size=env->GetArrayLength(input);
    if (size<4000 || size>16*16000) return nullptr;
    const char *data=env->GetStringUTFChars(path,nullptr);
    if (!data) return nullptr;
    std::string model(data);
    env->ReleaseStringUTFChars(path,data);
    try {
        std::vector<jshort> pcm(size);
        env->GetShortArrayRegion(input,0,size,pcm.data());
        if (env->ExceptionCheck()) return nullptr;
        std::vector<float> audio(size);
        for(int i=0;i<size;++i) audio[i]=pcm[i]/32768.f;
        auto params=whisper_context_default_params();
        params.use_gpu=false;
        using Context=std::unique_ptr<whisper_context,decltype(&whisper_free)>;
        Context ctx(whisper_init_from_file_with_params(model.c_str(),params),whisper_free);
        if(!ctx) return nullptr;
        auto p=whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        p.n_threads=std::clamp((int)threads,1,4);
        p.greedy.best_of=1;
        p.language=automatic ? "auto" : "ur";
        p.detect_language=false;
        p.no_context=true;
        p.initial_prompt=automatic ? nullptr : "السلام علیکم۔ مجھے وقت بتاؤ۔ کیمرہ کھولو۔ آج بیٹری کتنی ہے؟ فون پر واٹس ایپ چلاؤ۔";
        p.translate=false;
        p.no_timestamps=true;
        p.print_progress=p.print_special=p.print_realtime=p.print_timestamps=false;
        p.audio_ctx=size<=8*16000?480:800;
        p.temperature=0.f;
        p.temperature_inc=0.f;
        p.max_tokens=72;
        if(whisper_full(ctx.get(),p,audio.data(),size)!=0) return nullptr;
        std::string text;
        for(int i=0;i<whisper_full_n_segments(ctx.get());++i) {
            if (const char* segment=whisper_full_get_segment_text(ctx.get(),i)) text+=segment;
        }
        if(text.size()>2048) return nullptr;
        auto result=env->NewByteArray(static_cast<jsize>(text.size()));
        if(result) env->SetByteArrayRegion(result,0,static_cast<jsize>(text.size()),reinterpret_cast<const jbyte*>(text.data()));
        return result;
    } catch(...) {
        return nullptr;
    }
}
