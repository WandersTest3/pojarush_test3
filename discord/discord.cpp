// Pojarush's side of the Discord Social SDK: one client in each process that has Discord open, driven by
// Discord.kt. The SDK itself isn't in this repository (discord/README.md).
#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <memory>
#include <string>
#include <vector>

#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

namespace {
JavaVM *vm;
jclass bridge;
jmethodID told;

std::unique_ptr<discordpp::Client> client;
uint64_t application;
uint64_t lobby;
std::unique_ptr<discordpp::Call> call;

/// Everything runs on the thread that calls `pump`, which is Java's.
JNIEnv *env() {
    JNIEnv *e = nullptr;
    vm->GetEnv(reinterpret_cast<void **>(&e), JNI_VERSION_1_6);
    return e;
}

/// Names can hold what JNI's own UTF-8 can't, so texts go as bytes.
jbyteArray bytes(JNIEnv *e, const std::string &text) {
    jbyteArray out = e->NewByteArray(static_cast<jsize>(text.size()));
    e->SetByteArrayRegion(out, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    return out;
}

std::string text(JNIEnv *e, jstring from) {
    if (!from) return {};
    const char *c = e->GetStringUTFChars(from, nullptr);
    std::string out(c);
    e->ReleaseStringUTFChars(from, c);
    return out;
}

void tell(const char *what, const std::string &more = {}) {
    JNIEnv *e = env();
    if (!e) return;
    jstring kind = e->NewStringUTF(what);
    jbyteArray rest = bytes(e, more);
    e->CallStaticVoidMethod(bridge, told, kind, rest);
    if (e->ExceptionCheck()) {
        e->ExceptionDescribe();
        e->ExceptionClear();
    }
    e->DeleteLocalRef(kind);
    e->DeleteLocalRef(rest);
}

std::string why(const discordpp::ClientResult &result) {
    std::string error = result.Error();
    return error.empty() ? result.ToString() : error;
}

void tokens(const discordpp::ClientResult &result, const std::string &access, const std::string &refresh, int32_t seconds) {
    if (!result.Successful()) return tell("refused", why(result));
    tell("tokens", access + "\n" + refresh + "\n" + std::to_string(seconds));
}

/// Who is in the call: a line for each, with the id, whether they speak, are muted, and the name.
void people() {
    if (!client || !call) return tell("people");
    std::string out;
    for (uint64_t id : call->GetParticipants()) {
        auto user = client->GetUser(id);
        auto voice = call->GetVoiceStateHandle(id);
        bool muted = voice && (voice->SelfMute() || voice->SelfDeaf());
        out += std::to_string(id) + "\t" + (muted ? "1" : "0") + "\t" + (user ? user->DisplayName() : "?") + "\n";
    }
    tell("people", out);
}

void end_call() {
    if (call && client) client->EndCall(call->GetChannelId(), [] {});
    call.reset();
}

void leave() {
    end_call();
    if (lobby && client) client->LeaveLobby(lobby, [](discordpp::ClientResult) {});
    lobby = 0;
    tell("left");
}

void start_call() {
    call = std::make_unique<discordpp::Call>(client->StartCall(lobby));
    if (!*call) {
        call.reset();
        return tell("failed", "Discord did not start the call");
    }
    call->SetStatusChangedCallback([](discordpp::Call::Status status, discordpp::Call::Error error, int32_t detail) {
        if (error != discordpp::Call::Error::None) tell("failed", discordpp::Call::ErrorToString(error) + " (" + std::to_string(detail) + ")");
        tell(status == discordpp::Call::Status::Connected ? "talking" : status == discordpp::Call::Status::Disconnected ? "silent" : "calling");
        people();
    });
    call->SetParticipantChangedCallback([](uint64_t, bool) { people(); });
    call->SetOnVoiceStateChangedCallback([](uint64_t) { people(); });
    call->SetSpeakingStatusChangedCallback([](uint64_t id, bool speaks) { tell(speaks ? "speaks" : "quiet", std::to_string(id)); });
}
} // namespace

#define JNI(name) extern "C" JNIEXPORT void JNICALL Java_com_wanderstest3_pojarush_discord_DiscordNative_##name

jint JNI_OnLoad(JavaVM *machine, void *) {
    vm = machine;
    JNIEnv *e = env();
    jclass local = e->FindClass("com/wanderstest3/pojarush/discord/DiscordNative");
    if (!local) return JNI_ERR;
    bridge = static_cast<jclass>(e->NewGlobalRef(local));
    told = e->GetStaticMethodID(bridge, "told", "(Ljava/lang/String;[B)V");
    return told ? JNI_VERSION_1_6 : JNI_ERR;
}

JNI(start)(JNIEnv *, jclass, jlong id) {
    if (client) return;
    application = static_cast<uint64_t>(id);
    client = std::make_unique<discordpp::Client>();
    client->SetApplicationId(application);
    client->AddLogCallback([](std::string message, discordpp::LoggingSeverity) { __android_log_write(ANDROID_LOG_WARN, "PojarushDiscord", message.c_str()); }, discordpp::LoggingSeverity::Warning);
    client->SetStatusChangedCallback([](discordpp::Client::Status status, discordpp::Client::Error error, int32_t detail) {
        if (error != discordpp::Client::Error::None) tell("failed", discordpp::Client::ErrorToString(error) + " (" + std::to_string(detail) + ")");
        if (status == discordpp::Client::Status::Ready) {
            auto me = client->GetCurrentUserV2();
            tell("ready", me ? std::to_string(me->Id()) + "\n" + me->DisplayName() : "");
        } else tell(status == discordpp::Client::Status::Disconnected ? "offline" : "connecting");
    });
    client->SetTokenExpirationCallback([] { tell("expired"); });
}

JNI(pump)(JNIEnv *, jclass) { discordpp::RunCallbacks(); }

/// Opens Discord, or its page, for the player to say yes there. Nothing of theirs is typed in the launcher.
JNI(link)(JNIEnv *, jclass) {
    if (!client) return;
    auto verifier = std::make_shared<discordpp::AuthorizationCodeVerifier>(client->CreateAuthorizationCodeVerifier());
    discordpp::AuthorizationArgs args;
    args.SetClientId(application);
    args.SetScopes(discordpp::Client::GetDefaultCommunicationScopes());
    args.SetCodeChallenge(verifier->Challenge());
    client->Authorize(args, [verifier](discordpp::ClientResult result, std::string code, std::string redirect) {
        if (!result.Successful()) return tell("refused", why(result));
        client->GetToken(application, code, verifier->Verifier(), redirect,
                         [](discordpp::ClientResult r, std::string access, std::string refresh, discordpp::AuthorizationTokenType, int32_t seconds, std::string) { tokens(r, access, refresh, seconds); });
    });
}

JNI(refresh)(JNIEnv *e, jclass, jstring token) {
    if (!client) return;
    client->RefreshToken(application, text(e, token),
                         [](discordpp::ClientResult r, std::string access, std::string refresh, discordpp::AuthorizationTokenType, int32_t seconds, std::string) { tokens(r, access, refresh, seconds); });
}

JNI(connect)(JNIEnv *e, jclass, jstring token) {
    if (!client) return;
    client->UpdateToken(discordpp::AuthorizationTokenType::Bearer, text(e, token), [](discordpp::ClientResult result) {
        if (result.Successful()) client->Connect();
        else tell("refused", why(result));
    });
}

JNI(unlink)(JNIEnv *e, jclass, jstring token) {
    if (!client) return;
    leave();
    client->RevokeToken(application, text(e, token), [](discordpp::ClientResult) { client->Disconnect(); });
}

JNI(disconnect)(JNIEnv *, jclass) {
    if (!client) return;
    leave();
    client->Disconnect();
}

/// What the player's friends see in Discord; without [details], nothing.
JNI(presence)(JNIEnv *e, jclass, jstring details, jstring state, jlong since) {
    if (!client) return;
    if (!details) return client->ClearRichPresence();
    discordpp::Activity activity;
    activity.SetType(discordpp::ActivityTypes::Playing);
    activity.SetDetails(text(e, details));
    std::string more = text(e, state);
    if (!more.empty()) activity.SetState(more);
    discordpp::ActivityTimestamps times;
    times.SetStart(static_cast<uint64_t>(since));
    activity.SetTimestamps(times);
    client->UpdateRichPresence(activity, [](discordpp::ClientResult result) {
        if (!result.Successful()) __android_log_write(ANDROID_LOG_WARN, "PojarushDiscord", ("presence: " + why(result)).c_str());
    });
}

/// Enters the call of everyone with the same [secret].
JNI(join)(JNIEnv *e, jclass, jstring secret) {
    if (!client) return;
    leave();
    tell("calling");
    client->CreateOrJoinLobby(text(e, secret), [](discordpp::ClientResult result, uint64_t id) {
        if (!result.Successful()) {
            tell("failed", why(result));
            return tell("silent");
        }
        lobby = id;
        start_call();
    });
}

JNI(hangUp)(JNIEnv *, jclass) { leave(); }

JNI(mute)(JNIEnv *, jclass, jboolean on) {
    if (client) client->SetSelfMuteAll(on);
}

JNI(deafen)(JNIEnv *, jclass, jboolean on) {
    if (client) client->SetSelfDeafAll(on);
}

/// How loud another one is, from 0 to 200.
JNI(volume)(JNIEnv *e, jclass, jstring user, jfloat volume) {
    if (call) call->SetParticipantVolume(std::stoull(text(e, user)), volume);
}
