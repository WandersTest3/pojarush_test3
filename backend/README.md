# Pojarush backend

A small Cloudflare Worker (`backend/worker`) that the launcher talks to for five things:

| Feature | What the launcher sends | Where it ends up |
|---|---|---|
| **Report a problem** (Play page) | The player's description, their logs (zip), up to 5 photos and 1 video | A post in a **forum channel of your Discord server**, one post per report |
| **Supporter cards** (loading screen) | A donor's name, message (up to 32 characters) and skin | `donors.json` and `skins/` on the `donors` branch of this repository |
| **Messages** (Play page) | Its ID, to ask for what was written to it, and the player's answers with their logs | The answers go into the post of the report |
| **Players** (in the games) | The player's name, skin and cape, and that they are playing | The worker's own storage (`Players`, a Durable Object), where the games of the others ask for them |
| **Google sign-in** (asked when Minecraft in Rust begins to download) | Its ID, and which Google account the player signed in with, by Google's number for it | The worker's own storage (`Accounts`), so that the account has one launcher ID on any phone |

The launcher reads everything else straight from the `donors` branch on GitHub
(`https://raw.githubusercontent.com/WandersTest3/Pojarush_Test3/donors/...`):

| File | What it holds |
|---|---|
| `config.json` | `api`: the worker's address. The deploy workflow fills it in. |
| `donors.json` | The cards. Each has `start` and `end` (one calendar month later, Brasília time); a launcher only shows a card between them, so an expired card disappears everywhere by itself. |
| `grants.json` | The donations you confirmed. Each holds the SHA-256 of a launcher ID (never the ID itself), the amount in US$ and `claimed` once the donor published their card. |
| `skins/` | The cards' skins. |

Changes to the branch reach every launcher within about 5 minutes (GitHub's cache), without an update.

## Setting it up (once)

1. **Discord.** In your server, create a **Forum** channel (for example `pojarush-reports`) that only you can see.
   Channel settings → Integrations → Webhooks → New Webhook → Copy Webhook URL.
2. **GitHub token.** github.com → Settings → Developer settings → Personal access tokens → Fine-grained tokens →
   Generate new token: Repository access *Only select repositories* → `Pojarush_Test3`; Permissions → *Contents:
   Read and write*. Copy the token. It expires on the date you choose: make a new one before then.
3. **Cloudflare** (free plan). Create an account at dash.cloudflare.com, open **Workers & Pages** once so it gives you
   a `workers.dev` subdomain, then My Profile → API Tokens → Create Token → template **Edit Cloudflare Workers**.
   Copy the token and your **Account ID** (on the Workers & Pages page).
4. **Repository secrets.** This repository → Settings → Secrets and variables → Actions → New repository secret:

   | Secret | Value |
   |---|---|
   | `CLOUDFLARE_API_TOKEN` | the Cloudflare token |
   | `CLOUDFLARE_ACCOUNT_ID` | the Account ID |
   | `DISCORD_REPORTS_WEBHOOK` | the forum channel's webhook URL |
   | `DONORS_TOKEN` | the GitHub token |
   | `DISCORD_DONORS_WEBHOOK` | optional: a webhook that is told when a donor publishes a card |
   | `DISCORD_BOT_TOKEN` | optional: the bot's token, for writing to players |
   | `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | optional: what Google gave for the sign-in (below). Without them no launcher asks for it |

5. Actions → **Deploy backend** → Run workflow. It deploys the worker, gives it the secrets and writes its address
   to `config.json`. Opening that address in a browser shows `"reports": true, "donors": true` when it all works.

## Reading the reports

Each report is a post in the forum channel, titled with the player's name and the start of their description. The
first message has the description, the launcher ID, the Pojarush version and ABI, the account and the device; then
come `logs.zip` (device info, the game's latest and archived logs, crash reports, the preparation logs and logcat),
the photos and the video. Tag the post or close it when the problem is fixed.

Files above `FILE_LIMIT_MB` (20, in `wrangler.toml`) or above what Discord accepts for your server are refused; the
launcher then tells the player the video was not sent and the rest of the report still arrives.

Each launcher sends at most 3 reports in 24 hours for each area (Rust, Java, general) and 5 suggestions, which come
as posts that start with 💡 and have only the text. The launcher counts its own and says so on the page; the worker
counts again (`ReportLimit`, a Durable Object, which Cloudflare's free plan includes), by a hash of the launcher ID, and
allows four times as many for one internet connection, which several players may share. To change it: `PER_DAY` in the
worker and `Reports.Kind` in the launcher. The owner's launcher (`OWNER`, the SHA-256 of its ID) has no limits.

## Writing to a player

In the post of a report, write a message that starts with `!`:

    !Open the game, join a world and send me the logs again

The launcher that sent the report shows it the next time it opens (or within a few minutes, when it is open), and the
player can answer from there, with their logs; the answer comes as a new message in the same post. Messages without the
`!` stay between you and whoever else sees the channel.

To write to a launcher that sent no report, make a post in the forum with its ID (`PJ-XXXX-XXXX-XXXX-XXXX`) in the
title, and write the `!` messages in it.

Only the server's owner and the bot itself reach players this way; to let someone else, add their Discord user ID to `MESSAGE_AUTHORS`
in `wrangler.toml`. It needs a bot in your server that can see the forum channel, with *Message Content Intent* on, and
its token in the repository secret `DISCORD_BOT_TOKEN`. The worker keeps which post belongs to which launcher by the
SHA-256 of the ID (`Inbox`, a Durable Object). A launcher from before 3.0.3 shows no messages.

## Signing in with Google

It gives each Google account one launcher ID, kept by the server instead of a file that anyone with the phone can open. The
launcher asks for it when Minecraft in Rust begins to download, and offers it under Others → Launcher ID. To turn it on:

1. [console.cloud.google.com](https://console.cloud.google.com) → create a project → **APIs & Services** → **OAuth consent screen**:
   *External*, the name Pojarush and your e-mail. Publish it (*In production*): with only the scope `openid` Google asks for no review.
2. **Credentials** → Create credentials → **OAuth client ID** → *Web application*. Under **Authorized redirect URIs**:
   `https://pojarush-backend.wanderstest3.workers.dev/google/back`
3. Put the client ID and the secret in the repository secrets `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`, and run **Deploy backend**.

- The player signs in at Google, in their browser. The worker is told only Google's number for the account, which it keeps as a
  hash; the ID is closed with a key that only that number gives. No e-mail, name or password.
- An account's first sign-in takes the ID the launcher already has, with its donations and names. If that one is already another
  account's, the account gets a new one.
- The sign-in ends only in the launcher that began it, with the code its own browser was given.

## The players

Who has no account from Mojang has no skin that the others can see. So the launcher sends what its player looks like, and in
the game java-agent (Java) and `players.rs` (the Rust engines) ask for the names they see. Whoever turns **Show me to other
Pojarush players** off in Accounts is removed.

| Request | What it does |
|---|---|
| `POST /players` with `{"names": ["Steve", ["Alex", "<uuid>"]]}` | `{"players": {"Steve": {"playing": true, "skin": "<hash>", "cape": "", "slim": false}}}`: the names it knows, at most 100 at once. With `"text": true` it answers a line for each instead: name, playing, skin, cape and slim, between tabs. Anyone may ask, such as Cryogenic Launcher |
| `GET /textures/<hash>.png` | The picture. A hash is always of the same one, so it may be kept for ever |
| `POST /players/me` with the launcher's ID | Tells the player's name, account, skin and cape, or with `"off": true` removes them |
| `POST /players` with `"me"` and the launcher's ID | Says too that this player is in a game; 12 minutes without it and they aren't |

- A name belongs to the first launcher that used it, for as long as it does (30 days without it and it is free), and each has at
  most six. A Microsoft or Ely.by account takes its name from an offline one. It proves itself as it does to a server: the launcher
  joins one that doesn't exist, and Mojang or Ely.by tells the worker who did. No password or token comes here.
- On a server that signs its players in, only the account itself is found, by its UUID.
- The launcher's ID is the key to its names, so it is kept only as a hash, and never given out.

## Donations

The flow, once someone donates and sends you their launcher ID (Others → Launcher ID, or the donation window):

1. Grant the donation (from a clone of this repository):

   ```sh
   python3 tools/donors.py grant PJ-XXXX-XXXX-XXXX-XXXX --brl 25
   ```

   `--brl` converts reais to dollars at today's rate; `--usd` takes dollars. `--note` keeps a private note.
2. The next time that launcher starts, it thanks the donor and opens a form with their account's skin already in it
   (they can change it), their name and a message of up to 32 characters.
3. When they publish it, the worker checks the grant, saves the card and the skin to the `donors` branch, and every
   Pojarush shows it on the loading screen for one month: a card published on the 13th disappears on the 13th of the
   next month, at the same time.

The owner's launcher does the first step by itself: **Developer**, on the Play page, takes the donor's launcher ID and the
amount. There it also writes to one launcher, or to all of them. Its ID only shows the button. The first time, the worker sends a code to the report forum, which has to be typed
in the launcher within 10 minutes; the token given for it stays on that phone, and signing in on another one replaces it.

Other commands:

```sh
python3 tools/donors.py add --name RussoViller --message "Nascido para governar os 7 mares" --skin skin.png --brl 67.67
python3 tools/donors.py list
python3 tools/donors.py remove russoviller-20261214
python3 tools/donors.py config --api https://pojarush-backend.example.workers.dev
```

`add` puts a card up directly (no form), `remove` takes one down early, and `config` changes the worker's address by
hand.
