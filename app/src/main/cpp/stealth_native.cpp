#include <jni.h>
#include <string>
#include <android/log.h>
#include <unistd.h>
#include <sys/prctl.h>

#define LOG_TAG "SafeMatrix-Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static std::string g_targetPackage;
static std::string g_virtualDataDir;
static std::string g_spoofedAndroidId;
static std::string g_spoofedSerial;
static int g_instanceIndex = 1;

extern "C"
JNIEXPORT jint JNICALL
Java_com_safematrix_cloner_engine_nativebridge_NativeStealthBridge_nativeInitSandboxEnv(
        JNIEnv *env,
        jclass /* clazz */,
        jstring target_package,
        jint instance_index,
        jstring virtual_data_dir,
        jstring spoofed_android_id,
        jstring spoofed_serial) {

    const char *pkgChars = env->GetStringUTFChars(target_package, nullptr);
    const char *dirChars = env->GetStringUTFChars(virtual_data_dir, nullptr);
    const char *aidChars = env->GetStringUTFChars(spoofed_android_id, nullptr);
    const char *serChars = env->GetStringUTFChars(spoofed_serial, nullptr);

    g_targetPackage = pkgChars ? pkgChars : "";
    g_virtualDataDir = dirChars ? dirChars : "";
    g_spoofedAndroidId = aidChars ? aidChars : "";
    g_spoofedSerial = serChars ? serChars : "";
    g_instanceIndex = instance_index;

    // 1. 伪装当前子进程名称 (PR_SET_NAME) 为目标原版应用包名，防止通过 prctl(PR_GET_NAME) 扫出 :p0 宿主进程名
    if (!g_targetPackage.empty()) {
        prctl(PR_SET_NAME, g_targetPackage.c_str(), 0, 0, 0);
    }

    // 2. 设置进程级非可转储保护 (PR_SET_DUMPABLE = 0)，防止外部风控探针 ptrace 附加扫描内存特征
    prctl(PR_SET_DUMPABLE, 0, 0, 0, 0);

    LOGI("Native 隐匿保护已激活: pkg=%s, instance=#%d, dataDir=%s",
         g_targetPackage.c_str(), g_instanceIndex, g_virtualDataDir.c_str());

    if (pkgChars) env->ReleaseStringUTFChars(target_package, pkgChars);
    if (dirChars) env->ReleaseStringUTFChars(virtual_data_dir, dirChars);
    if (aidChars) env->ReleaseStringUTFChars(spoofed_android_id, aidChars);
    if (serChars) env->ReleaseStringUTFChars(spoofed_serial, serChars);

    return 0;
}
