// 蜜桃农场 JNI 桥：Kotlin 宿主（PeachFarmNative）<-> 共享 C++ 核心 C API。
// 签名与 PeachFarmNative.kt 的 external fun 逐一对应（改一处同步另一处）。
// AI 决策/线路切换/TTS 不在此处：宿主走 App 内部管线后经命令队列下发。
#include <jni.h>

#include <cstdint>
#include <string>

#include "peachfarm/farm_core.h"

namespace {
PfGame* fromHandle(jlong handle) {
    return reinterpret_cast<PfGame*>(static_cast<intptr_t>(handle));
}
std::string toStdString(JNIEnv* env, jstring value) {
    if (!value) return "";
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return out;
}
jstring fromStdString(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}
std::string saveJson(PfGame* game) {
    int need = pf_save_json(game, nullptr, 0);
    std::string out(static_cast<size_t>(need) + 1, '\0');
    pf_save_json(game, out.data(), need + 1);
    out.resize(static_cast<size_t>(need));
    return out;
}
std::string taStateJson(PfGame* game) {
    int need = pf_ta_state_json(game, nullptr, 0);
    std::string out(static_cast<size_t>(need) + 1, '\0');
    pf_ta_state_json(game, out.data(), need + 1);
    out.resize(static_cast<size_t>(need));
    return out;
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
    return fromStdString(env, saveJson(fromHandle(handle)));
}
JNIEXPORT jstring JNICALL
Java_app_amorechat_android_PeachFarmNative_nativeTaStateJson(JNIEnv* env, jobject,
                                                             jlong handle) {
    return fromStdString(env, taStateJson(fromHandle(handle)));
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
    PfGame* game = fromHandle(handle);
    int need = pf_hud_text(game, which, nullptr, 0);
    std::string out(static_cast<size_t>(need) + 1, '\0');
    pf_hud_text(game, which, out.data(), need + 1);
    out.resize(static_cast<size_t>(need));
    return fromStdString(env, out);
}

}  // extern "C"
