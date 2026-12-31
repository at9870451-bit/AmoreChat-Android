// amore_core JNI 桥（fix38）：与农场核心同一 .so（libpeachfarm），
// 批量接口一次传打包字节+长度数组，避免逐条跨桥。任一失败返回
// null/-1，Kotlin 宿主自动回退原实现。
#include <jni.h>

#include <cstdint>
#include <cstring>
#include <vector>

#include "amore/amore_core.h"

namespace {
struct ByteArray {
    JNIEnv* env;
    jbyteArray arr;
    jbyte* data;
    jsize len;
    ByteArray(JNIEnv* e, jbyteArray a) : env(e), arr(a), data(nullptr), len(0) {
        if (arr) {
            len = env->GetArrayLength(arr);
            data = env->GetByteArrayElements(arr, nullptr);
        }
    }
    ~ByteArray() { if (data) env->ReleaseByteArrayElements(arr, data, JNI_ABORT); }
    const uint8_t* u8() const { return reinterpret_cast<const uint8_t*>(data); }
};
jbyteArray toJava(JNIEnv* env, const uint8_t* data, size_t len) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(len));
    if (out && len) env->SetByteArrayRegion(out, 0, static_cast<jsize>(len),
                                            reinterpret_cast<const jbyte*>(data));
    return out;
}
}  // namespace

extern "C" {

// 打包文本批量 token 估算，失败返回 null。
JNIEXPORT jlongArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeTokensBatch(
    JNIEnv* env, jobject, jbyteArray packed, jintArray lens) {
    ByteArray bytes(env, packed);
    jsize count = lens ? env->GetArrayLength(lens) : 0;
    std::vector<int32_t> lensVec(count);
    if (count) env->GetIntArrayRegion(lens, 0, count, lensVec.data());
    std::vector<int64_t> out(count);
    if (ac_tokens_batch(bytes.u8(), lensVec.data(), count, out.data()) != 0) return nullptr;
    jlongArray result = env->NewLongArray(count);
    if (result && count) env->SetLongArrayRegion(result, 0, count, out.data());
    return result;
}

// 容量截断保留掩码，失败返回 null。
JNIEXPORT jbooleanArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeFitCapacity(
    JNIEnv* env, jobject, jlongArray costs, jbooleanArray isAssistant,
    jboolean hasHead, jlong capacity, jlong reserve) {
    jsize count = costs ? env->GetArrayLength(costs) : 0;
    std::vector<int64_t> costsVec(count);
    std::vector<uint8_t> assistantVec(count), keep(count);
    if (count) {
        env->GetLongArrayRegion(costs, 0, count, costsVec.data());
        std::vector<jboolean> tmp(count);
        env->GetBooleanArrayRegion(isAssistant, 0, count, tmp.data());
        for (jsize i = 0; i < count; i++) assistantVec[i] = tmp[i] ? 1 : 0;
    }
    ac_fit_capacity(costsVec.data(), assistantVec.data(), count, hasHead ? 1 : 0,
                    capacity, reserve, keep.data());
    jbooleanArray result = env->NewBooleanArray(count);
    if (result && count) {
        std::vector<jboolean> tmp(count);
        for (jsize i = 0; i < count; i++) tmp[i] = keep[i] ? JNI_TRUE : JNI_FALSE;
        env->SetBooleanArrayRegion(result, 0, count, tmp.data());
    }
    return result;
}

// 单文本 transform（op/mode 见 amore_core.h），失败返回 null。
JNIEXPORT jbyteArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeTransform(
    JNIEnv* env, jobject, jint op, jint mode, jbyteArray input) {
    ByteArray bytes(env, input);
    size_t outLen = 0;
    if (ac_transform(op, mode, bytes.u8(), static_cast<size_t>(bytes.len),
                     nullptr, 0, &outLen) != 0) return nullptr;
    std::vector<uint8_t> out(outLen);
    if (ac_transform(op, mode, bytes.u8(), static_cast<size_t>(bytes.len),
                     out.data(), outLen, &outLen) != 0) return nullptr;
    return toJava(env, out.data(), outLen);
}

// 批量 transform：打包输入，输出打包字节，outLens 填各段长度；失败 null。
JNIEXPORT jbyteArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeTransformBatch(
    JNIEnv* env, jobject, jint op, jint mode, jbyteArray packed, jintArray lens,
    jintArray outLens) {
    ByteArray bytes(env, packed);
    jsize count = lens ? env->GetArrayLength(lens) : 0;
    std::vector<int32_t> lensVec(count), outLensVec(count);
    if (count) env->GetIntArrayRegion(lens, 0, count, lensVec.data());
    std::vector<uint8_t> out;
    size_t at = 0;
    for (jsize i = 0; i < count; i++) {
        if (lensVec[i] < 0) return nullptr;
        size_t outLen = 0;
        const uint8_t* seg = bytes.u8() + at;
        if (ac_transform(op, mode, seg, static_cast<size_t>(lensVec[i]),
                         nullptr, 0, &outLen) != 0) return nullptr;
        size_t start = out.size();
        out.resize(start + outLen);
        if (ac_transform(op, mode, seg, static_cast<size_t>(lensVec[i]),
                         out.data() + start, outLen, &outLen) != 0) return nullptr;
        outLensVec[i] = static_cast<int32_t>(outLen);
        at += static_cast<size_t>(lensVec[i]);
    }
    if (count) env->SetIntArrayRegion(outLens, 0, count, outLensVec.data());
    return toJava(env, out.data(), out.size());
}

// 锁决定解析：返回 int[2]{kind, minutes}，失败 null。
JNIEXPORT jintArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeLockParse(
    JNIEnv* env, jobject, jint mode, jbyteArray input) {
    ByteArray bytes(env, input);
    int32_t kind = 0, minutes = 10;
    if (ac_lock_parse(mode, bytes.u8(), static_cast<size_t>(bytes.len),
                      &kind, &minutes) != 0) return nullptr;
    jintArray result = env->NewIntArray(2);
    if (result) {
        jint values[2] = {kind, minutes};
        env->SetIntArrayRegion(result, 0, 2, values);
    }
    return result;
}

// 安卓摘要 finish 全量，失败 null。
JNIEXPORT jbyteArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeSummaryFinish(
    JNIEnv* env, jobject, jbyteArray text, jboolean review, jbyteArray title,
    jbyteArray rolesPacked, jintArray roleLens, jbyteArray contentsPacked,
    jintArray contentLens, jbooleanArray isUser) {
    ByteArray textBytes(env, text), titleBytes(env, title);
    ByteArray rolesBytes(env, rolesPacked), contentsBytes(env, contentsPacked);
    jsize count = roleLens ? env->GetArrayLength(roleLens) : 0;
    std::vector<int32_t> roleLensVec(count), contentLensVec(count);
    std::vector<uint8_t> isUserVec(count);
    if (count) {
        env->GetIntArrayRegion(roleLens, 0, count, roleLensVec.data());
        env->GetIntArrayRegion(contentLens, 0, count, contentLensVec.data());
        std::vector<jboolean> tmp(count);
        env->GetBooleanArrayRegion(isUser, 0, count, tmp.data());
        for (jsize i = 0; i < count; i++) isUserVec[i] = tmp[i] ? 1 : 0;
    }
    size_t outLen = 0;
    auto call = [&](uint8_t* out, size_t cap) {
        return ac_summary_finish_android(
            textBytes.u8(), static_cast<size_t>(textBytes.len), review ? 1 : 0,
            titleBytes.u8(), static_cast<size_t>(titleBytes.len),
            rolesBytes.u8(), roleLensVec.data(), contentsBytes.u8(),
            contentLensVec.data(), isUserVec.data(), count, out, cap, &outLen);
    };
    if (call(nullptr, 0) != 0) return nullptr;
    std::vector<uint8_t> out(outLen);
    if (call(out.data(), outLen) != 0) return nullptr;
    return toJava(env, out.data(), outLen);
}

// ZIP JSON 转义一块字节（安卓线格式），失败 null。
JNIEXPORT jbyteArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeJsonEscape(
    JNIEnv* env, jobject, jbyteArray input, jint offset, jint length) {
    ByteArray bytes(env, input);
    if (offset < 0 || length < 0 || offset + length > bytes.len) return nullptr;
    size_t need = ac_json_escape(AC_MODE_ANDROID, bytes.u8() + offset,
                                 static_cast<size_t>(length), nullptr);
    std::vector<uint8_t> out(need);
    ac_json_escape(AC_MODE_ANDROID, bytes.u8() + offset,
                   static_cast<size_t>(length), out.data());
    return toJava(env, out.data(), need);
}

// CRC32 一块字节，state 为未取反 running 值（初值 -1）。
JNIEXPORT jint JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeCrc32(
    JNIEnv* env, jobject, jbyteArray input, jint offset, jint length, jint state) {
    ByteArray bytes(env, input);
    if (offset < 0 || length < 0 || offset + length > bytes.len) return state;
    return static_cast<jint>(ac_crc32(bytes.u8() + offset,
                                       static_cast<size_t>(length),
                                       static_cast<uint32_t>(state)));
}

// fix39 JSON 进出分发：op 与 Kotlin AmoreCoreJson 常量对应，
// 协议见共享核心 README；失败返回 null，宿主回退原实现。
JNIEXPORT jbyteArray JNICALL
Java_app_amorechat_android_AmoreCoreNative_nativeJson(
    JNIEnv* env, jobject, jint op, jbyteArray input) {
    using JsonFn = int (*)(const uint8_t*, size_t, uint8_t*, size_t, size_t*);
    static const JsonFn kFns[] = {
        amore_markdown_split, amore_markdown_latex_prepare,
        amore_markdown_import_split, amore_history_search,
        amore_history_recall, amore_memory_extract, amore_memory_recall,
        amore_memory_build, amore_memory_worldbook,
    };
    if (op < 0 || op >= static_cast<jint>(sizeof(kFns) / sizeof(kFns[0])))
        return nullptr;
    ByteArray bytes(env, input);
    size_t outLen = 0;
    if (kFns[op](bytes.u8(), static_cast<size_t>(bytes.len),
                 nullptr, 0, &outLen) != 0) return nullptr;
    std::vector<uint8_t> out(outLen);
    if (kFns[op](bytes.u8(), static_cast<size_t>(bytes.len),
                 out.data(), outLen, &outLen) != 0) return nullptr;
    return toJava(env, out.data(), outLen);
}

}  // extern "C"
