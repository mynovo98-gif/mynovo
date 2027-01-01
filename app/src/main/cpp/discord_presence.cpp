#define DISCORDPP_IMPLEMENTATION
#include <discordpp.h>
#include <android/log.h>
#include <jni.h>
#include <memory>
#include <string>

static std::shared_ptr<discordpp::Client> client;
static std::string status;

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeStart(JNIEnv*, jclass, jlong appId, jlong startMillis) {
    // สร้าง client ครั้งเดียว รอบต่อไปแค่อัปเดตสถานะ
    if (!client) {
        client = std::make_shared<discordpp::Client>();
        client->SetApplicationId(static_cast<uint64_t>(appId));
        client->AddLogCallback([](std::string message, discordpp::LoggingSeverity) {
            status += message + "\n";
        }, discordpp::LoggingSeverity::Info);
    }

    discordpp::Activity activity;
    activity.SetType(discordpp::ActivityTypes::Playing);
    activity.SetName("Blue Mouse Pro");
    discordpp::ActivityTimestamps time;
    time.SetStart(static_cast<uint64_t>(startMillis / 1000));
    activity.SetTimestamps(time);

    discordpp::ActivityButton button;
    button.SetLabel("เข้า Discord");
    button.SetUrl("https://discord.gg/wY7QHB5Ba");
    activity.AddButton(button);

    client->UpdateRichPresence(activity, [](const discordpp::ClientResult& result) {
        __android_log_print(ANDROID_LOG_INFO, "DiscordPresence", "update: %s",
                            result.Successful() ? "ok" : "failed");
        status += "update: " + (result.Successful() ? std::string("ok") : result.ToString()) + "\n";
    });
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeRunCallbacks(JNIEnv* env, jclass) {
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
