#include <jni.h>
#include <atomic>
#include <fstream>
#include <memory>
#include <string>
#include <vector>
#include "whisper.h"

namespace {
struct UtfPath {
    JNIEnv *env;
    jstring input;
    const char *value;
    UtfPath(JNIEnv *e, jstring s): env(e), input(s), value(e->GetStringUTFChars(s, nullptr)) {}
    ~UtfPath() { if (value) env->ReleaseStringUTFChars(input, value); }
};
bool cancelled(void *state) { return static_cast<std::atomic_bool *>(state)->load(); }
}

extern "C" JNIEXPORT jlong JNICALL
Java_ac_mdiq_podcini_lyrics_NativeAlignment_newFlag(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new std::atomic_bool(false));
}
extern "C" JNIEXPORT void JNICALL
Java_ac_mdiq_podcini_lyrics_NativeAlignment_cancel(JNIEnv *, jobject, jlong flag) {
    reinterpret_cast<std::atomic_bool *>(flag)->store(true);
}
extern "C" JNIEXPORT void JNICALL
Java_ac_mdiq_podcini_lyrics_NativeAlignment_freeFlag(JNIEnv *, jobject, jlong flag) {
    delete reinterpret_cast<std::atomic_bool *>(flag);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ac_mdiq_podcini_lyrics_NativeAlignment_recognize(JNIEnv *env, jobject, jstring model, jstring pcm, jstring language, jlong flag) {
    try {
        UtfPath modelPath(env, model), audioPath(env, pcm), lang(env, language);
        std::ifstream input(audioPath.value, std::ios::binary);
        if (!input) throw std::runtime_error("Cannot read decoded audio");
        auto options = whisper_context_default_params();
        options.use_gpu = false;
        std::unique_ptr<whisper_context, decltype(&whisper_free)> context(
            whisper_init_from_file_with_params(modelPath.value, options), whisper_free);
        if (!context) throw std::runtime_error("Cannot load timing model");
        auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.n_threads = 3;
        params.language = lang.value;
        params.no_context = true;
        params.token_timestamps = true;
        params.print_progress = params.print_realtime = params.print_timestamps = false;
        params.abort_callback = cancelled;
        params.abort_callback_user_data = reinterpret_cast<void *>(flag);
        std::vector<float> samples(WHISPER_SAMPLE_RATE * 120);
        int64_t offset = 0;
        std::string output;
        while (input && !cancelled(params.abort_callback_user_data)) {
            input.read(reinterpret_cast<char *>(samples.data()), samples.size() * sizeof(float));
            const int n = input.gcount() / sizeof(float);
            if (!n) break;
            if (whisper_full(context.get(), params, samples.data(), n) != 0) {
                if (cancelled(params.abort_callback_user_data)) break;
                throw std::runtime_error("Recognition failed");
            }
            for (int i = 0; i < whisper_full_n_segments(context.get()); ++i) {
                for (int j = 0; j < whisper_full_n_tokens(context.get(), i); ++j) {
                    auto token = whisper_full_get_token_data(context.get(), i, j);
                    if (token.id >= whisper_token_eot(context.get()) || token.t0 < 0) continue;
                    std::string text = whisper_full_get_token_text(context.get(), i, j);
                    for (auto &ch : text) if (ch == '\n' || ch == '\t') ch = ' ';
                    output += std::to_string(offset + token.t0 * 10) + "\t" + text + "\n";
                }
            }
            offset += int64_t(n) * 1000 / WHISPER_SAMPLE_RATE;
        }
        jbyteArray result = env->NewByteArray(output.size());
        if (result) env->SetByteArrayRegion(result, 0, output.size(), reinterpret_cast<const jbyte *>(output.data()));
        return result;
    } catch (const std::exception &e) {
        env->ThrowNew(env->FindClass("java/io/IOException"), e.what());
        return nullptr;
    }
}

