#define DISCORDPP_IMPLEMENTATION
#include <discord_partner_sdk/discordpp.h>
#include <android/log.h>
#include <jni.h>
#include <memory>

static std::shared_ptr<discordpp::Client> client;

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeStart(JNIEnv*, jclass, jlong appId, jlong startMillis) {
    client = std::make_shared<discordpp::Client>();
    client->SetApplicationId(static_cast<uint64_t>(appId));

    discordpp::Activity activity;
    activity.SetType(discordpp::ActivityTypes::Playing);
    discordpp::ActivityTimestamps time;
    time.SetStart(static_cast<uint64_t>(startMillis / 1000));
    activity.SetTimestamps(time);

    client->UpdateRichPresence(activity, [](const discordpp::ClientResult& result) {
        __android_log_print(ANDROID_LOG_INFO, "DiscordPresence", "update: %s",
                            result.Successful() ? "ok" : "failed");
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeRunCallbacks(JNIEnv*, jclass) {
    discordpp::RunCallbacks();
}

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeStop(JNIEnv*, jclass) {
    if (client) client->ClearRichPresence();
    discordpp::RunCallbacks();
    client.reset();
}
