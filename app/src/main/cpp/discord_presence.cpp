#define DISCORDPP_IMPLEMENTATION
#include <discordpp.h>
#include <android/log.h>
#include <jni.h>
#include <memory>
#include <string>

static std::shared_ptr<discordpp::Client> client;
static std::string status;

// ลิงก์รูปโลโก้ (repo ต้องเป็น public และมีไฟล์ logo.png อยู่หน้าแรกของ branch main)
static const char* LOGO_URL = "https://raw.githubusercontent.com/mynovo98-gif/mynovo/discord/app/src/main/res/drawable/logo.png";

extern "C" JNIEXPORT void JNICALL
Java_com_mynovo_mynovo1_DiscordPresence_nativeStart(JNIEnv* env, jclass, jlong appId, jlong startMillis, jbyteArray game) {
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
    // ชื่อเกมส่งมาเป็น UTF-8 (รองรับภาษาไทยและอีโมจิ)
    jsize len = game ? env->GetArrayLength(game) : 0;
    if (len > 0) {
        std::string name(static_cast<size_t>(len), '\0');
        env->GetByteArrayRegion(game, 0, len, reinterpret_cast<jbyte*>(&name[0]));
        activity.SetDetails("กำลังเล่น " + name);
    }
    discordpp::ActivityTimestamps time;
    time.SetStart(static_cast<uint64_t>(startMillis / 1000));
    activity.SetTimestamps(time);

    // รูปโลโก้: ใช้ลิงก์รูปโดยตรง
    discordpp::ActivityAssets assets;
    assets.SetLargeImage(LOGO_URL);
    assets.SetLargeText("Blue Mouse Pro");
    activity.SetAssets(assets);

    discordpp::ActivityButton button;
    button.SetLabel("Download Blue mouse pro");
    button.SetUrl("https://discord.gg/9KhMVjD36");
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
