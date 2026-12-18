#include <jni.h>
#include "llama.h"
#include <atomic>
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace {
struct Session {
    std::mutex operation;
    std::atomic<bool> cancelled{false};
    llama_model* model=nullptr;
    ~Session(){ if(model) llama_model_free(model); }
};
std::mutex registry_lock;
std::unordered_map<jlong,std::shared_ptr<Session>> registry;
std::atomic<jlong> next_handle{1};
std::once_flag init_flag;
void ensure_backend(){std::call_once(init_flag,[]{llama_backend_init();});}
std::shared_ptr<Session> find_session(jlong handle){
    std::lock_guard<std::mutex> guard(registry_lock);
    auto pos=registry.find(handle);
    if(pos==registry.end())throw std::runtime_error("Local engine session is closed");
    return pos->second;
}
void fail(JNIEnv* env,const char* what){
    if(!env->ExceptionCheck()){
        jclass cls=env->FindClass("java/lang/IllegalStateException");
        if(cls) env->ThrowNew(cls,what);
    }
}
std::string ascii_string(JNIEnv* env,jstring value){
    if(!value)throw std::runtime_error("Missing string argument");
    const char* chars=env->GetStringUTFChars(value,nullptr);
    if(!chars)throw std::runtime_error("Cannot read string");
    std::string out(chars);env->ReleaseStringUTFChars(value,chars);return out;
}
std::string utf8_bytes(JNIEnv* env,jbyteArray bytes){
    if(!bytes)throw std::runtime_error("Missing message body");
    const jsize n=env->GetArrayLength(bytes);
    if(n>24000)throw std::runtime_error("Message byte limit exceeded");
    std::string out(static_cast<size_t>(n),'\0');
    if(n>0)env->GetByteArrayRegion(bytes,0,n,reinterpret_cast<jbyte*>(out.data()));
    if(env->ExceptionCheck())throw std::runtime_error("Cannot read message");
    if(out.find('\0')!=std::string::npos)throw std::runtime_error("Message contains invalid NUL");
    return out;
}
struct Message{std::string role;std::string content;};
std::string render(const llama_model* model,const std::vector<Message>& messages){
    const char* tmpl=llama_model_chat_template(model,nullptr);
    if(!tmpl||!*tmpl)throw std::runtime_error("Selected model has no supported chat template; use an instruct model");
    std::vector<llama_chat_message> chat;
    for(const auto& m:messages)chat.push_back({m.role.c_str(),m.content.c_str()});
    const int needed=llama_chat_apply_template(tmpl,chat.data(),chat.size(),true,nullptr,0);
    if(needed<=0||needed>400000)throw std::runtime_error("Chat template is unsupported or message context is too large");
    std::vector<char> buf(static_cast<size_t>(needed)+1);
    const int n=llama_chat_apply_template(tmpl,chat.data(),chat.size(),true,buf.data(),static_cast<int>(buf.size()));
    if(n<=0||n>needed)throw std::runtime_error("Chat template formatting failed");
    return std::string(buf.data(),static_cast<size_t>(n));
}
std::vector<llama_token> tokens_for(const llama_vocab* vocab,const std::string& prompt){
    int n=llama_tokenize(vocab,prompt.data(),static_cast<int32_t>(prompt.size()),nullptr,0,true,true);
    if(n==std::numeric_limits<int>::min())throw std::runtime_error("Tokenization failed");
    if(n<0)n=-n;
    if(n<=0||n>100000)throw std::runtime_error("Invalid prompt token count");
    std::vector<llama_token> tokens(static_cast<size_t>(n));
    int result=llama_tokenize(vocab,prompt.data(),static_cast<int32_t>(prompt.size()),tokens.data(),n,true,true);
    if(result<=0||result>n)throw std::runtime_error("Tokenization failed");
    tokens.resize(static_cast<size_t>(result));return tokens;
}
std::string piece_for(const llama_vocab* vocab,llama_token token){
    char small[256];
    int n=llama_token_to_piece(vocab,token,small,sizeof(small),0,false);
    if(n>=0)return std::string(small,static_cast<size_t>(n));
    if(n==std::numeric_limits<int>::min()||-n>16384)throw std::runtime_error("Invalid token piece");
    std::vector<char> buf(static_cast<size_t>(-n));
    n=llama_token_to_piece(vocab,token,buf.data(),static_cast<int>(buf.size()),0,false);
    if(n<0||static_cast<size_t>(n)>buf.size())throw std::runtime_error("Token piece decoding failed");
    return std::string(buf.data(),static_cast<size_t>(n));
}
jlongArray stats(JNIEnv* env,int prompt,int generated,long elapsed,int dropped,bool stopped){
    const jlong values[]={prompt,generated,static_cast<jlong>(elapsed),dropped,stopped?1:0};
    auto result=env->NewLongArray(5);
    if(result)env->SetLongArrayRegion(result,0,5,values);
    return result;
}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_atlas_sovereign_runtime_LlamaBridge_createSession(JNIEnv* env,jobject){
    try{
        ensure_backend();auto session=std::make_shared<Session>();
        const jlong id=next_handle.fetch_add(1);
        std::lock_guard<std::mutex> guard(registry_lock);registry.emplace(id,std::move(session));return id;
    }catch(const std::exception& e){fail(env,e.what());return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_com_atlas_sovereign_runtime_LlamaBridge_resetCancellation(JNIEnv* env,jobject,jlong id){
    try{find_session(id)->cancelled.store(false);}catch(const std::exception& e){fail(env,e.what());}
}
extern "C" JNIEXPORT void JNICALL Java_com_atlas_sovereign_runtime_LlamaBridge_cancelSession(JNIEnv*,jobject,jlong id){
    try{find_session(id)->cancelled.store(true);}catch(...){}
}
extern "C" JNIEXPORT void JNICALL Java_com_atlas_sovereign_runtime_LlamaBridge_closeSession(JNIEnv*,jobject,jlong id){
    std::shared_ptr<Session> session;
    {std::lock_guard<std::mutex> guard(registry_lock);auto i=registry.find(id);if(i==registry.end())return;session=i->second;registry.erase(i);}
    session->cancelled.store(true);
}
extern "C" JNIEXPORT void JNICALL Java_com_atlas_sovereign_runtime_LlamaBridge_loadModel(JNIEnv* env,jobject,jlong id,jstring path){
    try{
        auto session=find_session(id);std::lock_guard<std::mutex> guard(session->operation);
        if(session->cancelled.load())throw std::runtime_error("Model loading cancelled");
        std::string model_path=ascii_string(env,path);
        if(session->model)throw std::runtime_error("Session already contains a model");
        llama_model_params params=llama_model_default_params();
        params.n_gpu_layers=0;params.use_mmap=true;params.use_mlock=false;params.check_tensors=true;
        params.progress_callback=[](float,void* state){return !static_cast<Session*>(state)->cancelled.load();};
        params.progress_callback_user_data=session.get();
        llama_model* loaded=llama_model_load_from_file(model_path.c_str(),params);
        if(!loaded)throw std::runtime_error(session->cancelled.load()?"Model loading cancelled":"llama.cpp could not open this model");
        if(session->cancelled.load()){llama_model_free(loaded);throw std::runtime_error("Model loading cancelled");}
        if(!llama_model_has_decoder(loaded)||llama_model_has_encoder(loaded)||!llama_model_chat_template(loaded,nullptr)){
            llama_model_free(loaded);throw std::runtime_error("Use a decoder-only instruct model with a supported chat template");
        }
        session->model=loaded;
    }catch(const std::exception& e){fail(env,e.what());}
}
extern "C" JNIEXPORT jlongArray JNICALL Java_com_atlas_sovereign_runtime_LlamaBridge_generate(
    JNIEnv* env,jobject,jlong id,jobjectArray roles,jobjectArray bodies,jint ctx_request,jint threads,jint output,jfloat temperature,jobject sink){
    try{
        auto session=find_session(id);std::lock_guard<std::mutex> guard(session->operation);
        if(!session->model)throw std::runtime_error("No model loaded");
        if(session->cancelled.load())return stats(env,0,0,0,0,true);
        if(!roles||!bodies||!sink)throw std::runtime_error("Missing generation data");
        jsize len=env->GetArrayLength(roles);
        if(len<2||len>17||len!=env->GetArrayLength(bodies))throw std::runtime_error("Invalid conversation");
        std::vector<Message> messages;
        for(jsize i=0;i<len;i++){
            auto role=static_cast<jstring>(env->GetObjectArrayElement(roles,i));
            auto body=static_cast<jbyteArray>(env->GetObjectArrayElement(bodies,i));
            std::string r=ascii_string(env,role),b=utf8_bytes(env,body);
            env->DeleteLocalRef(role);env->DeleteLocalRef(body);
            if((i==0&&r!="system")||(i>0&&r!="user"&&r!="assistant"))throw std::runtime_error("Invalid message role");
            messages.push_back({std::move(r),std::move(b)});
        }
        if(messages.back().role!="user")throw std::runtime_error("Conversation must end in a user message");
        const int bounded_threads=std::clamp(static_cast<int>(threads),1,8);
        const int bounded_output=std::clamp(static_cast<int>(output),1,256);
        auto* model=session->model;auto* vocab=llama_model_get_vocab(model);
        int trained=llama_model_n_ctx_train(model);
        if(trained<128)throw std::runtime_error("Unsupported model context");
        uint32_t nctx=static_cast<uint32_t>(std::min(std::clamp(static_cast<int>(ctx_request),256,4096),trained));
        const int generation_limit=std::min(bounded_output,static_cast<int>(nctx)/2);
        int dropped=0;
        auto tokens=tokens_for(vocab,render(model,messages));
        while(tokens.size()+static_cast<size_t>(generation_limit)>nctx&&messages.size()>2){
            messages.erase(messages.begin()+1);
            dropped++;
            if(messages.size()>2&&messages[1].role=="assistant"){messages.erase(messages.begin()+1);dropped++;}
            tokens=tokens_for(vocab,render(model,messages));
        }
        if(tokens.size()+static_cast<size_t>(generation_limit)>nctx)throw std::runtime_error("Message exceeds the local model context. Shorten it or increase context in Settings.");
        auto cp=llama_context_default_params();cp.n_ctx=nctx;cp.n_batch=std::min<uint32_t>(nctx,256);cp.n_ubatch=cp.n_batch;
        cp.n_threads=bounded_threads;cp.n_threads_batch=bounded_threads;cp.offload_kqv=false;cp.flash_attn=false;cp.no_perf=true;
        cp.abort_callback=[](void* state){return static_cast<Session*>(state)->cancelled.load();};cp.abort_callback_data=session.get();
        std::unique_ptr<llama_context,decltype(&llama_free)> context(llama_init_from_model(model,cp),llama_free);
        if(!context)throw std::runtime_error("Not enough memory or incompatible model context");
        auto sp=llama_sampler_chain_default_params();sp.no_perf=true;
        std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sampler(llama_sampler_chain_init(sp),llama_sampler_free);
        if(!sampler)throw std::runtime_error("Could not initialize sampler");
        if(temperature<=0.001f)llama_sampler_chain_add(sampler.get(),llama_sampler_init_greedy());
        else{
            llama_sampler_chain_add(sampler.get(),llama_sampler_init_top_k(40));
            llama_sampler_chain_add(sampler.get(),llama_sampler_init_top_p(0.9f,1));
            llama_sampler_chain_add(sampler.get(),llama_sampler_init_temp(std::clamp(temperature,0.1f,1.0f)));
            llama_sampler_chain_add(sampler.get(),llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }
        jclass cls=env->GetObjectClass(sink);
        jmethodID method=cls?env->GetMethodID(cls,"onToken","([B)V"):nullptr;
        if(!method)throw std::runtime_error("Token callback unavailable");
        const auto started=std::chrono::steady_clock::now();
        int generated=0;size_t out_bytes=0;
        for(size_t offset=0;offset<tokens.size()&&!session->cancelled.load();){
            int size=static_cast<int>(std::min<size_t>(cp.n_batch,tokens.size()-offset));
            int status=llama_decode(context.get(),llama_batch_get_one(tokens.data()+offset,size));
            if(status!=0){if(session->cancelled.load())break;throw std::runtime_error("Prompt evaluation failed");}
            offset+=static_cast<size_t>(size);
        }
        while(generated<generation_limit&&!session->cancelled.load()){
            llama_token token=llama_sampler_sample(sampler.get(),context.get(),-1);
            if(llama_vocab_is_eog(vocab,token))break;
            std::string piece=piece_for(vocab,token);
            out_bytes+=piece.size();if(out_bytes>65536)break;
            if(!piece.empty()){
                jbyteArray bytes=env->NewByteArray(static_cast<jsize>(piece.size()));
                if(!bytes)throw std::runtime_error("Token buffer allocation failed");
                env->SetByteArrayRegion(bytes,0,static_cast<jsize>(piece.size()),reinterpret_cast<const jbyte*>(piece.data()));
                if(!env->ExceptionCheck())env->CallVoidMethod(sink,method,bytes);
                env->DeleteLocalRef(bytes);
                if(env->ExceptionCheck())return nullptr;
            }
            generated++;
            if(generated>=generation_limit||session->cancelled.load())break;
            int status=llama_decode(context.get(),llama_batch_get_one(&token,1));
            if(status!=0){if(session->cancelled.load())break;throw std::runtime_error("Local generation failed");}
        }
        auto elapsed=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-started).count();
        if(cls)env->DeleteLocalRef(cls);
        return stats(env,static_cast<int>(tokens.size()),generated,static_cast<long>(elapsed),dropped,session->cancelled.load());
    }catch(const std::exception& e){fail(env,e.what());return nullptr;}
}
