# Tunova

A clean, modern music player for Android. Free, open source, packed with features, and it doesn't
collect your data.

Developed by **Shiba Prasad**: [GitHub](https://github.com/theshibaprasad/) ·
[LinkedIn](https://www.linkedin.com/in/theshibaprasad/)

---

## Install

1. Open the latest release on this repo's **Releases** page.
2. Download the `.apk` that matches your phone. Not sure? Pick **arm64**, which fits almost every
   phone from the last 8 years. **Universal** works everywhere but is bigger.
3. Open the downloaded file. Android asks you to allow installs from your browser or file manager;
   say yes (you can turn it off again afterwards).
4. Open Tunova. It walks you through a username, an optional import and a blur check. No account is
   needed to start listening.

To update, install the new apk over the old one. Your library stays.

| Build | Use it when |
|---|---|
| **arm64** | Almost every phone. Pick this one. |
| **Universal** | You're not sure, or you use an emulator. Bigger. |
| **F-Droid flavor** | You want no self-update permission and no Play Services. |

> [!TIP]
> Only download Tunova from this repo's Releases page. An apk from a random file-sharing link could
> be modified, and your logins would not be safe.

> [!NOTE]
> Tunova supports Android 8.0 and newer.

---

## FAQ

**Is it safe to log in?**

You never have to log in. Search, play, lyrics and downloads all work without an account. Signing
in is only for syncing your YouTube Music library, importing playlists from Spotify / Apple Music /
Tidal, and Discord status.

- Tunova opens the service's real login page (for example accounts.google.com) inside the app. You
  type your password into **their** page, not into a Tunova form.
- After you log in, the app keeps the session token the service gives out, not your password.
- That session stays on your phone, in the app's private storage. Tunova has no account system and
  no server that collects logins.
- The app is open source under GPL-3.0, so anyone can read exactly what it does.

**The app feels laggy.** Turn blur off, or set it to low.

**Animations are too slow.** You can speed them up on the Customise page.

---

## Build it yourself

You only need this if you want to change the code.

### What you need

- A Mac, Linux or Windows computer
- [Android Studio](https://developer.android.com/studio) (latest stable). It brings JDK 21 and the
  Android SDK with it
- Android SDK 36 and NDK `27.0.12077973`. Android Studio offers to download both the first time you
  open the project
- About 10 GB of free disk space
- A phone with USB debugging on, or an emulator

### Steps

1. Open the project folder in Android Studio and let it finish syncing. This also creates
   `local.properties` with your SDK path.
2. Build and install on your connected phone:
   ```bash
   ./build.sh --debug -i
   ```
3. Or build the apk only. It lands in `apk-generated/`:
   ```bash
   ./build.sh --debug
   adb install -r apk-generated/*-debug.apk
   ```

| Command | What it does |
|---|---|
| `./build.sh --debug -i` | Debug build, installs and opens it on your phone |
| `./build.sh --release -cc` | Release build for arm64 and universal |
| `./build.sh -fd --release` | F-Droid flavor, without the self-update permission |
| `./build.sh -k` | Stops stuck Gradle builds |

> [!IMPORTANT]
> **Debug builds are slow on purpose, and animations will stutter in them.** To check how smooth the
> app really is, pick the **arm64FossFast** variant in Android Studio's *Build Variants* panel. It
> builds almost as quickly as debug but runs at release speed.

### Optional keys

Tunova builds fine without these; only the matching feature is switched off. Put them in
`local.properties`, which is never committed:

```properties
LASTFM_API_KEY=...
LASTFM_SECRET=...
DISCORD_CLIENT_ID=...
```

### Check your change

```bash
./gradlew :app:compileArm64FossDebugKotlin   # does it compile?
./gradlew testDebugUnitTest                  # unit tests
```

### If the build fails

- `Unresolved reference` or Hilt errors that make no sense: delete the `build/` folders and
  `.gradle/`, then build again.
- Stuck Gradle: run `./build.sh -k`, then try again.
- Wrong Java: make sure Gradle uses JDK 21 (Android Studio → Settings → Build Tools → Gradle →
  Gradle JDK).

---

## Disclaimer

Tunova is an independent, unofficial project for personal and educational use, provided as is,
without warranty of any kind. It is free and not monetized.

- It is **not affiliated with, endorsed by, or sponsored by** YouTube, YouTube Music, Google,
  Spotify, Apple, Last.fm, Shazam, Discord or any other service it connects to. All names, logos and
  brands belong to their owners.
- Tunova does not host, store or distribute any music. Everything is fetched from third-party
  services when you ask for it, and those services can change or stop working at any time.
- Please support the artists you listen to, for example with a YouTube Premium or Apple Music
  subscription.
- You are responsible for how you use the app, including the terms of the services you connect and
  the copyright laws where you live.

---

## Credits & license

Tunova is free software under the [GNU General Public License v3.0](LICENSE). It is a modified
version of **Mochy Music** by [realidkroo](https://github.com/realidkroo)
([repository](https://github.com/realidkroo/mochy-music)), which builds on **ViviMusic** by
[vivizzz007](https://github.com/vivizzz007/vivi-music) and **Metrolist** by
[Mostafa Alagamy](https://github.com/mostafaalagamy/Metrolist). Tunova changes the name, app ID
(`com.tunova.music`), logo and parts of the app. See [CREDITS.md](CREDITS.md) for more.

### Projects Tunova builds on

- **SimpMusic** by [maxrave-dev](https://github.com/maxrave-dev/SimpMusic): lyrics provider.
- **ArchiveTune** by [Rukamori](https://github.com/rukamori/ArchiveTune): design and architecture
  inspiration.
- **RiMusic / InnerTube** by [fast4x](https://github.com/fast4x/RiMusic): YouTube Music InnerTube
  wrapper.
- **InnertubeX** by [nyxiereal](https://github.com/metrolistGroup/innertubex): YouTube stream
  extraction.
- **LRCLIB** by [tranxuanthang](https://github.com/tranxuanthang/lrclib) ([lrclib.net](https://lrclib.net/)):
  synced lyrics.
- **Monochrome Music** by [monochrome-music](https://github.com/monochrome-music/monochrome)
  ([monochrome.st](https://monochrome.st)): FLAC streams.
- **AutoEq** ([autoeq.app](https://autoeq.app)): the equalizer database.
- **lrc.red** ([lrc.red](https://lrc.red)): word-timed lyrics.
- **Kurl** by [John Shields](https://github.com/johnshields/kurl): the default music link resolver
  for "Share to streaming apps" (see [docs/notes/link-resolvers.md](docs/notes/link-resolvers.md)).
- **Redomi** by [acszo](https://github.com/acszo/Redomi): inspiration for finding a song across
  streaming services.

### Open lyrics APIs Tunova uses

- **LyricsPlus** by [Ibra Al Tabian](https://github.com/ibratabian17/LyricsPlus)
- **Better Lyrics API** by [Boidushya](https://github.com/better-lyrics/api)
- **LRCLIB** by [tranxuanthang](https://github.com/tranxuanthang/lrclib)
- **SimpMusic Lyrics** by [maxrave-dev](https://github.com/maxrave-dev/SimpMusic)
- **Unison Lyrics** ([repository](https://github.com/better-lyrics/unison))

The full list of bundled libraries and their licenses is in the app under About → License, and in
[third_party_notices.txt](app/src/main/assets/licenses/third_party_notices.txt).
