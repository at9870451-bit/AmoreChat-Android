// 蜜桃农场 JNI 桥：Kotlin 宿主（PeachFarmNative）<-> 共享 C++ 核心 C API。
// 签名与 PeachFarmNative.kt 的 external fun 逐一对应（改一处同步另一处）。
// AI 决策/线路切换/TTS 不在此处：宿主走 App 内部管线后经命令队列下发。
#include <jni.h>

#include <climits>
#include <cstdint>
#include <string>
#include <vector>

#include "peachfarm/farm_core.h"
#include "peachfarm/farm_render_gl.h"  // PfGame 的定义；只读当前 vista，不改变 PfHud 布局

namespace {
PfGame* fromHandle(jlong handle) {
    return reinterpret_cast<PfGame*>(static_cast<intptr_t>(handle));
}
// JNI 的 modified UTF-8 会把一个 emoji 写成两段代理项，不能交给共享核心。
// 入参按 UTF-16 解码；孤立代理项及 C 字符串无法容纳的内嵌 NUL 用 U+FFFD。
std::string toStdString(JNIEnv* env, jstring value) {
    if (!value) return {};
    const jsize n = env->GetStringLength(value);
    std::string out;
    out.reserve(static_cast<size_t>(n) * 3);
    const jchar* s = env->GetStringChars(value, nullptr);
    if (!s) return {};
    for (jsize i = 0; i < n; ++i) {
        uint32_t c = s[i];
        if (c >= 0xd800 && c <= 0xdbff && i+1 < n && s[i+1] >= 0xdc00 && s[i+1] <= 0xdfff)
            c = 0x10000 + ((c - 0xd800) << 10) + (s[++i] - 0xdc00);
        else if (!c || (c >= 0xd800 && c <= 0xdfff)) c = 0xfffd;
        if (c < 0x80) { out += static_cast<char>(c); continue; }
        if (c < 0x800) out += static_cast<char>(0xc0 | (c >> 6));
        else {
            if (c < 0x10000) out += static_cast<char>(0xe0 | (c >> 12));
            else {
                out += static_cast<char>(0xf0 | (c >> 18));
                out += static_cast<char>(0x80 | ((c >> 12) & 63));
            }
            out += static_cast<char>(0x80 | ((c >> 6) & 63));
        }
        out += static_cast<char>(0x80 | (c & 63));
    }
    env->ReleaseStringChars(value, s);
    return out;
}

jstring fromUtf8(JNIEnv* env, const char* data, int length) {
    const auto* p = reinterpret_cast<const unsigned char*>(data);
    jchar small[192];
    std::vector<jchar> large;
    if (length > 192) large.resize(static_cast<size_t>(length));
    jchar* dst = large.empty() ? small : large.data();
    jsize n = 0;
    for (int i = 0; i < length;) {
        uint32_t c = p[i++];
        if (c >= 0x80) {
            const int extra = c < 0xc2 || c > 0xf4 ? 0 : c < 0xe0 ? 1 : c < 0xf0 ? 2 : 3;
            c &= 0x3f >> extra;
            int j = 0;
            for (; j < extra && i < length && (p[i] & 0xc0) == 0x80; ++j)
                c = (c << 6) | (p[i++] & 63);
            if (!extra || j != extra || (extra == 2 && c < 0x800) ||
                (extra == 3 && c < 0x10000) || c > 0x10ffff ||
                (c >= 0xd800 && c <= 0xdfff)) c = 0xfffd;
        }
        if (c >= 0x10000) {
            c -= 0x10000;
            dst[n++] = static_cast<jchar>(0xd800 + (c >> 10));
            c = 0xdc00 + (c & 1023);
        }
        dst[n++] = static_cast<jchar>(c);
    }
    return env->NewString(dst, n);
}

// pf_* 返回所需字节数（不含 NUL）。HUD 短串一次完成，长串按需扩容。
template<class Write> jstring readText(JNIEnv* env, Write write) {
    if (env->ExceptionCheck()) return nullptr;
    char small[192];
    int need = write(small, static_cast<int>(sizeof small));
    if (need < 0 || need == INT_MAX) return env->NewString(nullptr, 0);
    if (need < static_cast<int>(sizeof small)) return fromUtf8(env, small, need);
    std::vector<char> buf(static_cast<size_t>(need) + 1);
    int got = write(buf.data(), need + 1);
    return fromUtf8(env, buf.data(), got > 0 && got <= need ? got : 0);
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeCreate(JNIEnv*, jobject, jlong seed) {
    return static_cast<jlong>(
        reinterpret_cast<intptr_t>(pf_create(static_cast<uint64_t>(seed))));
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeDestroy(JNIEnv*, jobject, jlong handle) {
    pf_destroy(fromHandle(handle));
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeLoadSave(JNIEnv* env, jobject,
                                                          jlong handle, jstring json) {
    std::string raw = toStdString(env, json);
    pf_load_save(fromHandle(handle), raw.empty() ? nullptr : raw.c_str());
}
JNIEXPORT jstring JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeSaveJson(JNIEnv* env, jobject,
                                                          jlong handle) {
    return readText(env, [handle](char* out, int cap) {
        return pf_save_json(fromHandle(handle), out, cap);
    });
}
JNIEXPORT jstring JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeTaStateJson(JNIEnv* env, jobject,
                                                             jlong handle) {
    return readText(env, [handle](char* out, int cap) {
        return pf_ta_state_json(fromHandle(handle), out, cap);
    });
}
JNIEXPORT jstring JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeShortSpeech(JNIEnv* env, jobject, jstring input) {
    const std::string raw = toStdString(env, input);
    return readText(env, [&raw](char* out, int cap) {
        return pf_short_speech(raw.c_str(), out, cap);
    });
}
JNIEXPORT jstring JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeGlLastError(JNIEnv* env, jobject, jlong handle) {
    return readText(env, [handle](char* out, int cap) {
        return pf_gl_last_error(fromHandle(handle), out, cap);
    });
}
JNIEXPORT jint JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeGlFramesDrawn(JNIEnv*, jobject, jlong handle) {
    return pf_gl_frames_drawn(fromHandle(handle));
}
JNIEXPORT jboolean JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeSaveDirty(JNIEnv*, jobject, jlong handle) {
    return pf_save_dirty(fromHandle(handle)) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeClearSaveDirty(JNIEnv*, jobject,
                                                                jlong handle) {
    pf_clear_save_dirty(fromHandle(handle));
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeInteract(JNIEnv*, jobject, jlong handle) {
    pf_interact(fromHandle(handle));
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeCycleSeed(JNIEnv*, jobject, jlong handle) {
    pf_cycle_seed(fromHandle(handle));
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeTaSay(JNIEnv* env, jobject, jlong handle,
                                                       jstring text) {
    std::string raw = toStdString(env, text);
    pf_ta_say(fromHandle(handle), raw.c_str());
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeTaMoveTo(JNIEnv*, jobject, jlong handle,
                                                          jdouble x, jdouble z) {
    pf_ta_move_to(fromHandle(handle), x, z);
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeTaAction(JNIEnv* env, jobject,
                                                          jlong handle, jstring action) {
    std::string raw = toStdString(env, action);
    pf_ta_action(fromHandle(handle), raw.c_str());
}
JNIEXPORT jboolean JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeIsVista(JNIEnv*, jobject, jlong handle) {
    const PfGame* game = fromHandle(handle);
    return game && game->game.vista ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeSetTaSpeaking(JNIEnv*, jobject,
                                                               jlong handle,
                                                               jboolean speaking) {
    pf_set_ta_speaking(fromHandle(handle), speaking == JNI_TRUE ? 1 : 0);
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeSurfaceCreated(JNIEnv*, jobject,
                                                                jlong handle,
                                                                jint taColorArgb) {
    pf_gl_surface_created(fromHandle(handle), static_cast<uint32_t>(taColorArgb));
}
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeSurfaceChanged(JNIEnv*, jobject,
                                                                jlong handle, jint width,
                                                                jint height) {
    pf_gl_surface_changed(fromHandle(handle), width, height);
}
JNIEXPORT jboolean JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeDrawFrame(
    JNIEnv*, jobject, jlong handle, jfloat dt, jfloat joyX, jfloat joyY,
    jfloat camYaw, jfloat camPitch, jboolean firstPerson) {
    return pf_gl_draw_frame(fromHandle(handle), dt, joyX, joyY, camYaw, camPitch,
                            firstPerson == JNI_TRUE ? 1 : 0)
               ? JNI_TRUE : JNI_FALSE;
}
// out[10]: coins, day, hour, toastSeq, bubbleX, bubbleY, bubbleVisible,
//          nearTa, qualityScale, qualityChanged
JNIEXPORT void JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeHudFloats(JNIEnv* env, jobject,
                                                           jlong handle,
                                                           jfloatArray out) {
    PfHud hud{};
    pf_hud(fromHandle(handle), &hud);
    jfloat values[10] = {static_cast<jfloat>(hud.coins),
                         static_cast<jfloat>(hud.day),
                         hud.hour,
                         static_cast<jfloat>(hud.toastSeq),
                         hud.bubbleX,
                         hud.bubbleY,
                         static_cast<jfloat>(hud.bubbleVisible),
                         static_cast<jfloat>(hud.nearTa),
                         hud.qualityScale,
                         static_cast<jfloat>(hud.qualityChanged)};
    env->SetFloatArrayRegion(out, 0, 10, values);
}
// which: 0 动作标签 1 种子 2 toast 3 气泡
JNIEXPORT jstring JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeHudText(JNIEnv* env, jobject,
                                                         jlong handle, jint which) {
    return readText(env, [handle, which](char* out, int cap) {
        return pf_hud_text(fromHandle(handle), which, out, cap);
    });
}

}  // extern "C"
