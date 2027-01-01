package com.wanderstest3.pojarush.discord

/** discord/discord.cpp. All of it is called on the main thread, and so is what it tells. */
internal object DiscordNative {
    @JvmStatic external fun start(application: Long)
    @JvmStatic external fun pump()
    @JvmStatic external fun link()
    @JvmStatic external fun refresh(token: String)
    @JvmStatic external fun connect(token: String)
    @JvmStatic external fun unlink(token: String)
    @JvmStatic external fun disconnect()
    @JvmStatic external fun presence(details: String?, state: String?, since: Long)
    @JvmStatic external fun join(secret: String)
    @JvmStatic external fun hangUp()
    @JvmStatic external fun mute(on: Boolean)
    @JvmStatic external fun deafen(on: Boolean)
    @JvmStatic external fun volume(user: String, volume: Float)

    @JvmStatic fun told(what: String, more: ByteArray) = Discord.told(what, more.toString(Charsets.UTF_8))
}
