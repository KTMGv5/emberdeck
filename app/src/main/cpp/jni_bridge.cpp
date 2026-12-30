#include <android/native_window_jni.h>
#include <jni.h>
#include <string>
#include <android/log.h>
#include "libretro_host.h"
#include "microphone.h"
#include "camera.h"
#include "netpacket_bridge.h"
#include "achievements.h"

#define LOG_TAG "Emberdeck-JNI"

static JavaVM *gJvm = nullptr;
static jclass gNativeEmulatorClass = nullptr;
static jmethodID gOnNativePacketSendMethod = nullptr;
static jmethodID gOnNativeRumbleMethod = nullptr;
static jmethodID gOnAchievementRequestMethod = nullptr;
static jmethodID gOnAchievementEventMethod = nullptr;

static std::string jstringToString(JNIEnv *env, jstring jstr) {
    if (!jstr) return "";
    const char *chars = env->GetStringUTFChars(jstr, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

static void dispatchPacketToKotlin(int flags, uint16_t clientId, const void *data, size_t len) {
    if (!gJvm || !gNativeEmulatorClass || !gOnNativePacketSendMethod) return;

    JNIEnv *env = nullptr;
    bool attached = false;
    jint envRes = gJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (envRes == JNI_EDETACHED) {
        if (gJvm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    } else if (envRes != JNI_OK) {
        return;
    }

    jbyteArray arr = env->NewByteArray(static_cast<jsize>(len));
    if (arr) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte *>(data));
        env->CallStaticVoidMethod(gNativeEmulatorClass, gOnNativePacketSendMethod, flags,
                                  static_cast<jint>(clientId), arr);
        env->DeleteLocalRef(arr);
    }

    if (attached) {
        gJvm->DetachCurrentThread();
    }
}

// Dolphin rumbles from a thread of its own
static void dispatchRumbleToKotlin(int strength) {
    if (!gJvm || !gNativeEmulatorClass || !gOnNativeRumbleMethod) return;
    JNIEnv *env = nullptr;
    const jint state = gJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (state == JNI_EDETACHED && gJvm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
    if (!env) return;
    env->CallStaticVoidMethod(gNativeEmulatorClass, gOnNativeRumbleMethod, strength);
    if (state == JNI_EDETACHED) gJvm->DetachCurrentThread();
}

// As bytes, because Java's own idea of UTF-8 has no emoji
static jbyteArray toBytes(JNIEnv *env, const std::string &text) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(text.size()));
    if (out) env->SetByteArrayRegion(out, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    return out;
}

// Both on the GL thread, which belongs to Java
static void sendAchievementRequest(int64_t request, const std::string &url, const std::string &post) {
    JNIEnv *env = nullptr;
    if (gJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return;
    jbyteArray a = toBytes(env, url), b = toBytes(env, post);
    env->CallStaticVoidMethod(gNativeEmulatorClass, gOnAchievementRequestMethod, static_cast<jlong>(request), a, b);
    env->DeleteLocalRef(a);
    env->DeleteLocalRef(b);
}
static void notifyAchievementEvent(int event, const std::string &title, const std::string &text, const std::string &picture) {
    JNIEnv *env = nullptr;
    if (gJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return;
    jbyteArray a = toBytes(env, title), b = toBytes(env, text), c = toBytes(env, picture);
    env->CallStaticVoidMethod(gNativeEmulatorClass, gOnAchievementEventMethod, event, a, b, c);
    env->DeleteLocalRef(a);
    env->DeleteLocalRef(b);
    env->DeleteLocalRef(c);
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void * /*reserved*/) {
    gJvm = vm;
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass cls = env->FindClass("com/emberdeck/emu/core/NativeEmulator");
    if (cls) {
        gNativeEmulatorClass = reinterpret_cast<jclass>(env->NewGlobalRef(cls));
        gOnNativePacketSendMethod = env->GetStaticMethodID(
            gNativeEmulatorClass, "onNativePacketSend", "(II[B)V");
        gOnNativeRumbleMethod = env->GetStaticMethodID(gNativeEmulatorClass, "onNativeRumble", "(I)V");
        gOnAchievementRequestMethod = env->GetStaticMethodID(gNativeEmulatorClass, "onAchievementRequest", "(J[B[B)V");
        gOnAchievementEventMethod = env->GetStaticMethodID(gNativeEmulatorClass, "onAchievementEvent", "(I[B[B[B)V");
        env->DeleteLocalRef(cls);
    }
    gNetpacketBridge.setSendCallback(&dispatchPacketToKotlin);
    gHost.setRumbleCallback(&dispatchRumbleToKotlin);
    gAchievements.setCallbacks(&sendAchievementRequest, &notifyAchievementEvent);
    return JNI_VERSION_1_6;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLoadGame(
    JNIEnv *env, jobject /*thiz*/,
    jstring corePath, jstring romPath, jstring systemDir, jstring saveDir, jboolean preferHwGl) {
    return gHost.loadCoreAndGame(
        jstringToString(env, corePath),
        jstringToString(env, romPath),
        jstringToString(env, systemDir),
        jstringToString(env, saveDir),
        preferHwGl == JNI_TRUE
    ) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeUnload(JNIEnv * /*env*/, jobject /*thiz*/) {
    gHost.unload();
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeInitGL(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.initGL() ? JNI_TRUE : JNI_FALSE;
}

/** For trying it out: ./dev vulkan on. Always false in released versions. */
JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeWantsVulkan(JNIEnv * /*env*/, jobject /*thiz*/) {
    return Bench::property("debug.emberdeck.vulkan") == "1" ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetVulkanSurface(JNIEnv *env, jobject /*thiz*/, jobject surface) {
    return gHost.setVulkanWindow(surface ? ANativeWindow_fromSurface(env, surface) : nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetVulkanTv(JNIEnv *env, jobject /*thiz*/, jobject surface, jint w, jint h) {
    gHost.setVulkanTv(surface ? ANativeWindow_fromSurface(env, surface) : nullptr, w, h);
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeGraphicsLost(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.graphicsLost() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeResizeGL(JNIEnv * /*env*/, jobject /*thiz*/, jint w, jint h) {
    gHost.resizeGL(w, h);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeRunFrame(JNIEnv * /*env*/, jobject /*thiz*/) {
    gHost.runFrame();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeRender(JNIEnv * /*env*/, jobject /*thiz*/) {
    gHost.renderFrame();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeDestroyGL(JNIEnv * /*env*/, jobject /*thiz*/) {
    gHost.destroyGL();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeReset(JNIEnv * /*env*/, jobject /*thiz*/) {
    gHost.reset();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeStartAchievements(
    JNIEnv *env, jobject /*thiz*/, jstring user, jstring token, jstring romPath, jint console, jstring server) {
    gHost.startAchievements(jstringToString(env, user), jstringToString(env, token), jstringToString(env, romPath),
                            static_cast<unsigned>(console), jstringToString(env, server));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeAnswerAchievementRequest(
    JNIEnv *env, jobject /*thiz*/, jlong request, jint status, jbyteArray body) {
    std::string text(static_cast<size_t>(env->GetArrayLength(body)), '\0');
    env->GetByteArrayRegion(body, 0, static_cast<jsize>(text.size()), reinterpret_cast<jbyte *>(&text[0]));
    gAchievements.answer(request, status, text);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeIdleAchievements(JNIEnv * /*env*/, jobject /*thiz*/) {
    gAchievements.idle();
}

// One line each: earned (0 or 1), points, title, description, progress, picture, with tabs in between
JNIEXPORT jbyteArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeListAchievements(JNIEnv *env, jobject /*thiz*/) {
    std::string out;
    for (auto &row : gAchievements.list()) {
        out += std::string(row.earned ? "1" : "0") + "\t" + std::to_string(row.points);
        for (std::string *field : {&row.title, &row.text, &row.progress, &row.picture}) {
            for (char &c : *field) if (c == '\t' || c == '\n' || c == '\r') c = ' ';
            out += "\t" + *field;
        }
        out += "\n";
    }
    return toBytes(env, out);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetCheats(JNIEnv *env, jobject /*thiz*/, jobjectArray codes) {
    std::vector<std::string> list;
    for (jsize i = 0; i < env->GetArrayLength(codes); ++i) {
        auto code = static_cast<jstring>(env->GetObjectArrayElement(codes, i));
        list.push_back(jstringToString(env, code));
        env->DeleteLocalRef(code);
    }
    gHost.setCheats(list);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetCoreOption(
        JNIEnv *env, jobject /*thiz*/, jstring key, jstring value, jboolean live) {
    const char *k = env->GetStringUTFChars(key, nullptr);
    const char *v = env->GetStringUTFChars(value, nullptr);
    if (k && v) gHost.setCoreOption(k, v, live);
    if (v) env->ReleaseStringUTFChars(value, v);
    if (k) env->ReleaseStringUTFChars(key, k);
}

static std::string toString(JNIEnv *env, jstring from) {
    const char *chars = from ? env->GetStringUTFChars(from, nullptr) : nullptr;
    std::string text = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(from, chars);
    return text;
}

/** [pairs]: each key with its value after it. */
JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetChosenOptions(JNIEnv *env, jobject /*thiz*/, jobjectArray pairs) {
    std::unordered_map<std::string, std::string> chosen;
    const jsize count = env->GetArrayLength(pairs);
    for (jsize i = 0; i + 1 < count; i += 2) {
        auto key = static_cast<jstring>(env->GetObjectArrayElement(pairs, i));
        auto value = static_cast<jstring>(env->GetObjectArrayElement(pairs, i + 1));
        chosen[toString(env, key)] = toString(env, value);
        env->DeleteLocalRef(key);
        env->DeleteLocalRef(value);
    }
    gHost.setChosenOptions(std::move(chosen));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeChooseOption(JNIEnv *env, jobject /*thiz*/, jstring key, jstring value) {
    gHost.chooseOption(toString(env, key), toString(env, value));
}

JNIEXPORT jintArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLights(JNIEnv *env, jobject /*thiz*/) {
    const auto lights = gHost.lights();
    jintArray result = env->NewIntArray(3);
    if (result) env->SetIntArrayRegion(result, 0, 3, lights.data());
    return result;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeChangeDisc(JNIEnv *env, jobject /*thiz*/, jstring path) {
    return gHost.changeDisc(toString(env, path));
}

JNIEXPORT jbyteArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeDescribeOptions(JNIEnv *env, jobject /*thiz*/) {
    const std::string all = gHost.describeOptions();
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(all.size()));
    if (bytes) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(all.size()), reinterpret_cast<const jbyte *>(all.data()));
    return bytes;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetSpeeds(JNIEnv * /*env*/, jobject /*thiz*/, jfloat game, jfloat fast) {
    gHost.setSpeeds(game, fast);
}

JNIEXPORT jfloat JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeFpsToShow(JNIEnv * /*env*/, jobject /*thiz*/) {
    return static_cast<jfloat>(gHost.fpsToShow());
}

JNIEXPORT jlongArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeTakePace(JNIEnv *env, jobject /*thiz*/) {
    const auto pace = gHost.takePace();
    jlong values[4] = {pace[0], pace[1], pace[2], pace[3]};
    jlongArray result = env->NewLongArray(4);
    if (result) env->SetLongArrayRegion(result, 0, 4, values);
    return result;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetControllerDevice(JNIEnv * /*env*/, jobject /*thiz*/, jint device) {
    gHost.setControllerDevice(static_cast<unsigned>(device));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeAllowMotion(JNIEnv *, jobject, jboolean accelerometer, jboolean gyroscope) {
    gHost.allowMotion(accelerometer, gyroscope);
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeWantsMotion(JNIEnv *, jobject) {
    return gHost.wantsMotion();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetMotion(JNIEnv *, jobject, jint sensor, jfloat x, jfloat y, jfloat z) {
    gHost.setMotion(sensor, x, y, z);
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetMicrophone(JNIEnv *, jobject, jboolean on) {
    if (on) return gMicrophone.open();
    gMicrophone.close();
    return true;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeOfferShop(JNIEnv *, jobject, jboolean yes) {
    gHost.hasShop_ = yes == JNI_TRUE;
    gHost.shopWanted_ = false;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeTakeShopWanted(JNIEnv *, jobject) {
    return gHost.shopWanted_.exchange(false);
}

JNIEXPORT jint JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeWantsCamera(JNIEnv *, jobject) {
    return gCamera.wanted();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeShowCamera(
    JNIEnv *env, jobject, jint camera, jobject y, jobject u, jobject v, jint width, jint height,
    jint yRow, jint colorRow, jint colorStep, jint turn) {
    const CameraPicture picture{
        static_cast<const uint8_t *>(env->GetDirectBufferAddress(y)),
        static_cast<const uint8_t *>(env->GetDirectBufferAddress(u)),
        static_cast<const uint8_t *>(env->GetDirectBufferAddress(v)),
        width, height, yRow, colorRow, colorStep};
    if (picture.y && picture.u && picture.v) gCamera.show(camera, picture, turn);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetButtonState(
    JNIEnv * /*env*/, jobject /*thiz*/, jint port, jint id, jboolean pressed) {
    gHost.setButtonState(port, id, pressed == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeRenderAlone(JNIEnv * /*env*/, jobject /*thiz*/, jint w, jint h) {
    gHost.renderFrameAlone(w, h);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetAnalogState(
    JNIEnv * /*env*/, jobject /*thiz*/, jint port, jint index, jint axisId, jshort value) {
    gHost.setAnalogState(port, index, axisId, static_cast<int16_t>(value));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetPointerState(
    JNIEnv * /*env*/, jobject /*thiz*/, jshort x, jshort y, jboolean pressed) {
    gHost.setPointerState(static_cast<int16_t>(x), static_cast<int16_t>(y), pressed == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetShaderMode(JNIEnv * /*env*/, jobject /*thiz*/, jint mode) {
    gHost.setShaderMode(mode);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetPictureScale(JNIEnv * /*env*/, jobject /*thiz*/, jint scale) {
    gHost.setPictureScale(scale);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetFastForward(JNIEnv * /*env*/, jobject /*thiz*/, jboolean enabled) {
    gHost.setFastForward(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetMuted(JNIEnv * /*env*/, jobject /*thiz*/, jboolean muted) {
    gHost.setMuted(muted == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetAmbient(JNIEnv * /*env*/, jobject /*thiz*/, jboolean enabled) {
    gHost.setAmbient(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetPictureInsets(
    JNIEnv * /*env*/, jobject /*thiz*/, jint top, jint bottom) {
    gHost.setPictureInsets(top, bottom);
}

JNIEXPORT jintArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeGetViewport(JNIEnv *env, jobject /*thiz*/) {
    int vp[4];
    gHost.getViewport(vp);
    jintArray out = env->NewIntArray(4);
    if (out) env->SetIntArrayRegion(out, 0, 4, vp);
    return out;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetRewinding(JNIEnv * /*env*/, jobject /*thiz*/, jboolean enabled) {
    gHost.setRewinding(enabled == JNI_TRUE);
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeCanRewind(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.canRewind() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeIsLinkActive(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.isLinked() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeJoinRoom(JNIEnv *env, jobject /*thiz*/, jstring name, jstring host, jint port, jstring password) {
    gHost.joinRoom(toString(env, name), toString(env, host), static_cast<unsigned>(port), toString(env, password));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLeaveRoom(JNIEnv * /*env*/, jobject /*thiz*/) {
    gHost.leaveRoom();
}

JNIEXPORT jint JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeRoomStatus(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.roomStatus();
}

// Bytes, as the game's text may hold what JNI's own strings can't
JNIEXPORT jbyteArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeMiiRequest(JNIEnv *env, jobject /*thiz*/) {
    const char *request = gHost.miiRequest();
    if (!request) return nullptr;
    const auto size = static_cast<jsize>(strlen(request));
    jbyteArray result = env->NewByteArray(size);
    if (result) env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte *>(request));
    return result;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeAnswerMii(JNIEnv *env, jobject /*thiz*/, jbyteArray mii) {
    if (!mii) return gHost.answerMii(nullptr, 0);
    std::vector<jbyte> data(static_cast<size_t>(env->GetArrayLength(mii)));
    env->GetByteArrayRegion(mii, 0, static_cast<jsize>(data.size()), data.data());
    gHost.answerMii(data.data(), data.size());
}

// Returns [width, height, ARGB pixels...] or null when no frame has been drawn yet
JNIEXPORT jintArray JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeCaptureFrame(JNIEnv *env, jobject /*thiz*/) {
    std::vector<uint32_t> argb;
    unsigned w = 0, h = 0;
    if (!gHost.captureFrame(argb, w, h)) return nullptr;
    jintArray out = env->NewIntArray(static_cast<jsize>(argb.size() + 2));
    if (!out) return nullptr;
    const jint dims[2] = {static_cast<jint>(w), static_cast<jint>(h)};
    env->SetIntArrayRegion(out, 0, 2, dims);
    env->SetIntArrayRegion(out, 2, static_cast<jsize>(argb.size()), reinterpret_cast<const jint *>(argb.data()));
    return out;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSaveState(JNIEnv *env, jobject /*thiz*/, jstring path) {
    return gHost.saveState(jstringToString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLoadState(JNIEnv *env, jobject /*thiz*/, jstring path) {
    return gHost.loadState(jstringToString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSaveSRAM(JNIEnv *env, jobject /*thiz*/, jstring path) {
    return gHost.saveSRAM(jstringToString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLoadSRAM(JNIEnv *env, jobject /*thiz*/, jstring path) {
    return gHost.loadSRAM(jstringToString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeGetLastError(JNIEnv *env, jobject /*thiz*/) {
    return env->NewStringUTF(gHost.getLastError().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeGetCoreName(JNIEnv *env, jobject /*thiz*/) {
    return env->NewStringUTF(gHost.getCoreName().c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeHasEnded(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.hasEnded() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativePictureScale(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.pictureScale();
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeHasNetpacket(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.hasNetpacketInterface() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeStartNetpacket(
    JNIEnv * /*env*/, jobject /*thiz*/, jint localClientId) {
    gNetpacketBridge.startSession(static_cast<uint16_t>(localClientId), gHost.linkStatus() >= 0);
}

JNIEXPORT jint JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLinkStatus(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.linkStatus();
}

JNIEXPORT jint JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeLinkDelay(JNIEnv * /*env*/, jobject /*thiz*/) {
    return gHost.linkDelay();
}

JNIEXPORT jboolean JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeSetLinkPartnerGame(JNIEnv *env, jobject /*thiz*/, jstring path) {
    return gHost.setLinkPartnerGame(jstringToString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeStopNetpacket(JNIEnv * /*env*/, jobject /*thiz*/) {
    gNetpacketBridge.stopSession();
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeOnPeerConnected(
    JNIEnv * /*env*/, jobject /*thiz*/, jint clientId) {
    gNetpacketBridge.onPeerConnected(static_cast<uint16_t>(clientId));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeOnPeerDisconnected(
    JNIEnv * /*env*/, jobject /*thiz*/, jint clientId) {
    gNetpacketBridge.onPeerDisconnected(static_cast<uint16_t>(clientId));
}

JNIEXPORT void JNICALL
Java_com_emberdeck_emu_core_NativeEmulator_nativeOnNetpacketReceived(
    JNIEnv *env, jobject /*thiz*/, jint clientId, jbyteArray data) {
    if (!data) return;
    jsize len = env->GetArrayLength(data);
    if (len <= 0) return;
    jbyte *bytes = env->GetByteArrayElements(data, nullptr);
    if (bytes) {
        gNetpacketBridge.enqueueIncomingPacket(
            static_cast<uint16_t>(clientId),
            reinterpret_cast<const uint8_t *>(bytes),
            static_cast<size_t>(len)
        );
        env->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
    }
}

} // extern "C"
