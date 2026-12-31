#define DISCORDPP_IMPLEMENTATION
#include <discordpp.h>
#include <android/log.h>
#include <jni.h>
#include <cstdint>
#include <memory>
#include <string>

static std::shared_ptr<discordpp::Client> client;
static std::string status;

static uint64_t startSeconds;
static int ticks;              // nativeRunCallbacks ถูกเรียกทุก 500 ms
static std::string lastResult; // จดเฉพาะตอนผลเปลี่ยน ประวัติจะได้ไม่ยาว

static void sendPresence() {
    discordpp::Activity activity;
    activity.SetType(discordpp::ActivityTypes::Playing);
    activity.SetName("Blue Mouse Pro");
    discordpp::ActivityTimestamps time;
    time.SetStart(startSeconds);
    activity.SetTimestamps(time);

    client->UpdateRichPresence(activity, [](const discordpp::ClientResult& result) {
        std::string r = result.Successful() ? std::string("ok") : result.ToString();
        if (r == lastResult) return;
        lastResult = r;
        __android_log_print(ANDROID_LOG_INFO, "DiscordPresence", "update: %s", r.c_str());
        status += "update: " + r + "\n";
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeStart(JNIEnv*, jclass, jlong appId, jlong startMillis) {
    client = std::make_shared<discordpp::Client>();
    client->SetApplicationId(static_cast<uint64_t>(appId));
    client->AddLogCallback([](std::string message, discordpp::LoggingSeverity) {
        status += message + "\n";
    }, discordpp::LoggingSeverity::Info);

    startSeconds = static_cast<uint64_t>(startMillis / 1000);
    ticks = 0;
    lastResult.clear();
    sendPresence();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeRunCallbacks(JNIEnv* env, jclass) {
    // ส่งสถานะซ้ำทุก 15 วินาที เผื่อครั้งแรกไม่สำเร็จ หรือแอป Discord ถูกเปิดใหม่
    if (client && ++ticks >= 30) {
        ticks = 0;
        sendPresence();
    }
    discordpp::RunCallbacks();
    if (status.empty()) return nullptr;
    jstring s = env->NewStringUTF(status.c_str());
    status.clear();
    return s;
}

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeStop(JNIEnv*, jclass) {
    if (client) client->ClearRichPresence();
    discordpp::RunCallbacks();
    client.reset();
}