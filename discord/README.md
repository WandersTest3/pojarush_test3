# Discord

The launcher's Discord pages (linking the account, what the friends see, the calls inside the games) use
[Discord's Social SDK](https://discord.com/developers/docs/discord-social-sdk/overview). Its terms allow giving the library out
only as a part of an app, so it isn't in this repository, and neither is what is built with it. Without it the launcher is built
all the same, without those pages.

To build with it:

1. In the [developer portal](https://discord.com/developers/applications), open the application, **Discord Social SDK**, and
   download the Android archive. The `discord_partner_sdk.aar` is inside.
2. `ANDROID_NDK_HOME=/path/to/ndk ./discord/build.sh /path/to/discord_partner_sdk.aar`. It leaves the library in this folder and
   builds `discord.cpp` for each kind of phone in `jniLibs/`; Git ignores both.
3. Build the launcher as always ([docs/building.md](../docs/building.md)).

The application's ID is in `Discord.kt` and, as the address Discord's page comes back to, in the manifest. It is public. The
application is a **Public Client**: there is no secret in the launcher, and none is needed. An account's tokens stay in the app's
private data on the phone.

A call is a lobby that everyone with the same six-letter code enters. Until Discord approves the application, all of its players
together may enter 100 lobbies every two hours.
