// Puente JNI mínimo entre Kotlin y whisper.cpp (ADR-0021).
#include <jni.h>
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>

#include "whisper.h"

#define TAG "fotogramia-whisper"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace {

size_t assetRead(void *ctx, void *output, size_t size) {
    int read = AAsset_read(static_cast<AAsset *>(ctx), output, size);
    return read > 0 ? static_cast<size_t>(read) : 0;
}

bool assetEof(void *ctx) {
    return AAsset_getRemainingLength64(static_cast<AAsset *>(ctx)) <= 0;
}

void assetClose(void *ctx) {
    AAsset_close(static_cast<AAsset *>(ctx));
}

whisper_context_params contextParams() {
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    return params;
}

std::string toString(JNIEnv *env, jstring value) {
    if (value == nullptr) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

// Estado compartido con Kotlin durante una transcripción: cancelación y progreso (0 a 100).
struct RunState {
    std::atomic<bool> abort{false};
    std::atomic<int> progress{0};
};

bool abortRequested(void *data) {
    return static_cast<RunState *>(data)->abort.load();
}

void onProgress(whisper_context *, whisper_state *, int progress, void *data) {
    static_cast<RunState *>(data)->progress.store(progress);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_initFromAsset(JNIEnv *env, jclass, jobject assets, jstring path) {
    AAssetManager *manager = AAssetManager_fromJava(env, assets);
    std::string assetPath = toString(env, path);
    AAsset *asset = AAssetManager_open(manager, assetPath.c_str(), AASSET_MODE_STREAMING);
    if (asset == nullptr) {
        LOGW("No existe el asset %s", assetPath.c_str());
        return 0;
    }
    whisper_model_loader loader = {asset, &assetRead, &assetEof, &assetClose};
    return reinterpret_cast<jlong>(whisper_init_with_params(&loader, contextParams()));
}

JNIEXPORT jlong JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_initFromFile(JNIEnv *env, jclass, jstring path) {
    std::string file = toString(env, path);
    return reinterpret_cast<jlong>(whisper_init_from_file_with_params(file.c_str(), contextParams()));
}

JNIEXPORT void JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_free(JNIEnv *, jclass, jlong handle) {
    whisper_free(reinterpret_cast<whisper_context *>(handle));
}

JNIEXPORT jstring JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_systemInfo(JNIEnv *env, jclass) {
    return env->NewStringUTF(whisper_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_newAbortFlag(JNIEnv *, jclass) {
    return reinterpret_cast<jlong>(new RunState());
}

JNIEXPORT void JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_setAbort(JNIEnv *, jclass, jlong flag) {
    reinterpret_cast<RunState *>(flag)->abort.store(true);
}

JNIEXPORT void JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_freeAbortFlag(JNIEnv *, jclass, jlong flag) {
    delete reinterpret_cast<RunState *>(flag);
}

JNIEXPORT jint JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_progress(JNIEnv *, jclass, jlong flag) {
    return reinterpret_cast<RunState *>(flag)->progress.load();
}

/**
 * Transcribe PCM mono de 16 kHz. Devuelve el número de segmentos, o -1 si whisper falla o si se
 * canceló. Los segmentos se leen después con segmentTimes y segmentText.
 */
JNIEXPORT jint JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_transcribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language, jint threads,
        jstring vadModelPath, jlong abortFlag) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    std::string lang = toString(env, language);
    std::string vadPath = toString(env, vadModelPath);

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.no_context = true;
    // Tiempos por token para los subtítulos karaoke (bloque C).
    params.token_timestamps = true;
    params.language = lang.c_str();
    params.n_threads = threads;
    params.vad = !vadPath.empty();
    params.vad_model_path = vadPath.empty() ? nullptr : vadPath.c_str();
    params.abort_callback = &abortRequested;
    params.abort_callback_user_data = reinterpret_cast<void *>(abortFlag);
    params.progress_callback = &onProgress;
    params.progress_callback_user_data = reinterpret_cast<void *>(abortFlag);

    jsize count = env->GetArrayLength(samples);
    jfloat *pcm = env->GetFloatArrayElements(samples, nullptr);
    int status = whisper_full(ctx, params, pcm, count);
    env->ReleaseFloatArrayElements(samples, pcm, JNI_ABORT);
    if (status != 0 || abortRequested(reinterpret_cast<void *>(abortFlag))) return -1;
    return whisper_full_n_segments(ctx);
}

/** Inicio y fin de cada segmento de la última transcripción, en milisegundos. */
JNIEXPORT jlongArray JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_segmentTimes(JNIEnv *env, jclass, jlong handle) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    int segments = whisper_full_n_segments(ctx);
    std::vector<jlong> values(segments * 2);
    for (int i = 0; i < segments; ++i) {
        // whisper mide en centésimas de segundo.
        values[i * 2] = whisper_full_get_segment_t0(ctx, i) * 10;
        values[i * 2 + 1] = whisper_full_get_segment_t1(ctx, i) * 10;
    }
    jlongArray result = env->NewLongArray(segments * 2);
    env->SetLongArrayRegion(result, 0, segments * 2, values.data());
    return result;
}

/**
 * Texto del segmento como bytes UTF-8: whisper puede producir secuencias que el UTF-8 modificado
 * de JNI no acepta, así que Kotlin decodifica.
 */
JNIEXPORT jbyteArray JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_segmentText(JNIEnv *env, jclass, jlong handle, jint index) {
    const char *text = whisper_full_get_segment_text(reinterpret_cast<whisper_context *>(handle), index);
    jsize length = static_cast<jsize>(std::strlen(text));
    jbyteArray bytes = env->NewByteArray(length);
    env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte *>(text));
    return bytes;
}

/**
 * Tokens de texto del segmento (sin los especiales): inicio y fin de cada uno, en milisegundos.
 * Ojo: con VAD whisper no traslada estos tiempos al audio original, solo los del segmento; Kotlin
 * los reparte dentro del tramo del segmento.
 */
JNIEXPORT jlongArray JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_tokenTimes(JNIEnv *env, jclass, jlong handle, jint segment) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    const whisper_token eot = whisper_token_eot(ctx);
    std::vector<jlong> values;
    int tokens = whisper_full_n_tokens(ctx, segment);
    for (int i = 0; i < tokens; ++i) {
        whisper_token_data data = whisper_full_get_token_data(ctx, segment, i);
        if (data.id >= eot) continue;
        values.push_back(data.t0 * 10);
        values.push_back(data.t1 * 10);
    }
    jlongArray result = env->NewLongArray(static_cast<jsize>(values.size()));
    env->SetLongArrayRegion(result, 0, static_cast<jsize>(values.size()), values.data());
    return result;
}

/**
 * Bytes UTF-8 de los mismos tokens que tokenTimes, separados por un byte cero. Un carácter puede
 * quedar repartido entre dos tokens: Kotlin junta los bytes de cada palabra antes de decodificar.
 */
JNIEXPORT jbyteArray JNICALL
Java_dev_fotogramia_engine_speech_WhisperNative_tokenText(JNIEnv *env, jclass, jlong handle, jint segment) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    const whisper_token eot = whisper_token_eot(ctx);
    std::string joined;
    int tokens = whisper_full_n_tokens(ctx, segment);
    for (int i = 0; i < tokens; ++i) {
        if (whisper_full_get_token_id(ctx, segment, i) >= eot) continue;
        joined += whisper_full_get_token_text(ctx, segment, i);
        joined.push_back('\0');
    }
    jsize length = static_cast<jsize>(joined.size());
    jbyteArray bytes = env->NewByteArray(length);
    env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte *>(joined.data()));
    return bytes;
}

}  // extern "C"
