# Aeri Mobile

A native YouTube Music client for Android, inspired by the design and look of
[Aeri](https://github.com/grapedjuice/aeri), formerly called ytm-rs (and this app, YTM-rs Mobile).
It is a separate project, not an official version of Aeri. It is neither a port of the Rust code nor a
WebView: the interface is written in Kotlin + Jetpack Compose and music plays through Media3/ExoPlayer.

## Download

You can download the built APK directly by clicking [Download APK (latest version)](https://github.com/allejandro3/ytm-rs_but_movile/releases/latest/download/YTM-rs_movile.apk) or by visiting the [GitHub Releases](https://github.com/allejandro3/ytm-rs_but_movile/releases).

![Home](shots/31_final_cold_home.png)

## MVP features

- **Home** with the real YouTube Music feed (`FEmusic_home`): "Recently played",
  mixes for you, new releases and community playlists, in horizontal sections.
- **Explore**: new albums and singles, the country's charts and top artists, and YouTube Music's
  moods and genres.
- **Search** for songs, albums/playlists and artists, with suggestions and history.
- **Real YouTube Music playback**, using NewPipeExtractor to resolve the audio. With a Premium
  account, the signed web player (WEB_REMIX `player`) is asked first, since it is the one that
  returns that quality (Opus or AAC at about 256 kbps); then the other players the desktop client
  uses, and finally the extractor.
- **Full player**: artwork, progress, seek, shuffle, repeat, previous/next, Like and Dislike.
  Tapping the artist's name opens their page.
- **Synced lyrics** from LRCLIB, and from YouTube Music's Lyrics tab when LRCLIB has no timed
  version: the current line is highlighted and the list follows it; tapping any line jumps to that
  moment. If the source only has untimed text, it is shown as plain lyrics. Lyrics are stored on
  the phone, also when a song is downloaded, so they can be read offline. No account is needed.
- **Editable playback queue** (native to Media3): jump straight to any song, reorder by dragging
  the handle on the left or with Move up/Move down, remove a song, clear the queue keeping only the
  current song, and **Undo** in the removed or cleared notice. In addition, any song in a list
  (search, artist, album/playlist, library) can be **played next**, **added to the queue** or used
  to **start its radio** from its ⋮ menu, without stopping what is playing.
- **Autoplay with YouTube Music radio**: when the queue reaches its last song, the app asks
  YouTube Music for that song's radio (`RDAMVM<id>` on `next`, like the web client) and queues it,
  so the music never stops. It is requested while the last song is playing, not after it has
  ended, so there is no silence between songs. The switch is in the queue and in Settings, and is
  on by default.
- **Library synced with the account**: liked songs and playlists are read from the Google account
  (the `LM` playlist and the playlist library), and liking a song or saving a playlist is sent to
  the account right away. Without a network, the change is stored and sent on the next sync.
  Without a session, everything stays local.
- **Your own playlists**: from the ⋮ menu of any song you can create a playlist containing it, or
  add it to an existing one (those on the phone and those in the account, with a mark on the ones
  that already contain it). Playlists created here can be renamed, reordered by removing and adding
  songs, and deleted. With a session they are also created in the YouTube Music account (private),
  so they show up in the app and in other clients; without a session they stay on the phone and
  work the same way.
- **Editable account playlists**: the ones you own can be reordered, renamed and deleted, and songs
  can be removed from them, on their own page. If the account does not accept a change, the app
  says so and shows again what it really contains.
- **Dislike**: from the player or the ⋮ menu. It is sent to the account (or left pending while
  offline), removes the Like if there was one and keeps the song out of the automatic radio.
- **Even sound**: volume normalization brings every song to the same level using YouTube's own
  measurement (it lowers as much as needed and raises 6 dB at most). Silences can also be skipped
  and, in music videos, whatever is not music according to
  [SponsorBlock](https://sponsor.ajay.app), which is not told which song is playing. All three are
  in Settings and off by default.
- **The queue is not lost**: when you reopen the app it is still there, paused where you left it.
- **YouTube Music links**: sharing the link of a song, album, playlist or artist with the app opens
  it there. Links can also be opened directly; from Android 12 this must be allowed in the system
  settings (Apps › Aeri Mobile › Open by default).
- **Account albums and artists** in the Library and, if enabled in Settings, what you listen to in
  the app is also saved to your YouTube history.
- **Background playback** with a media notification and system controls.
- **YouTube Music live streams** (live radios and streams): they play over HLS, the player shows
  the **LIVE** badge and they cannot be downloaded.
- **Local library**: liked songs, recently played, saved playlists and search history.
- **Album/playlist detail** with full or shuffled playback and saving to the library.
- Real **artist page**: channel header (banner, verified avatar, subscribers and description),
  popular songs, and the artist's albums and playlists.
- **Downloads for offline listening**: any song can be saved to the app's storage (audio + artwork)
  from search, the artist, the album, the player or the library; there is also a button to download
  a whole album or playlist, and any download in progress can be cancelled. A foreground service
  keeps downloading with the screen off and shows the progress and a **Cancel** button in the
  notification. Songs can be copied to the **Music/Aeri** folder one by one, all at once from the
  Downloads tab or automatically (Settings › Downloads › Save a copy to Music): there other players
  can see them and they remain even if the app is uninstalled.
- **Google account sign-in** from Settings ("Account" screen): with Google's own page in a window
  inside the app, by pasting the browser session (`Cookie` header or Cookie-Editor's JSON export,
  also from a phone) or by **continuing as a guest**, a local profile without an account that keeps
  the library and the last feed on the phone. The session is stored in the app; signing out clears
  the cookies. On signing in or out, Home reloads immediately with the new identity, and
  **Refresh** forces a real request even if the previous one has just loaded.
- **Channel selector**: the session can act as the account's own channel or as any of its brand
  channels (Settings › Account › YouTube Music channel), like the desktop client. Each channel has
  its own library and history, so Home reloads when you switch; you can also choose which of the
  signed-in Google accounts the app acts as.
- **Languages**: English, Spanish (Spain) and Spanish (Mexico). The app follows the phone's language; from Android 13 it can
  also be picked in the system settings (Apps › Aeri Mobile › Language). Logs are in English.
- **Settings**: system/dark/light theme, six accent colors, Google account and local data removal.

## Requirements

- Android Studio with JDK 17 or later (tested with Android Studio's JBR).
- Android SDK Platform 37.0 and Build-Tools 36.0.0.
- Android 8.0 (API 26) or later.

## Building

1. Create `local.properties` with the path to your SDK:

   ```properties
   sdk.dir=C\:\\Users\\YOUR_USER\\AppData\\Local\\Android\\Sdk
   ```

2. Build the debug APK:

   ```powershell
   $env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"
   .\gradlew.bat :app:assembleDebug
   ```

3. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

You can also open the project folder directly in Android Studio and run the `app` configuration.

The tests need no phone, account or connection (the network is simulated):

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

## Publishing

1. Raise `versionCode` (Android uses it to know which version is newer) and `versionName` in
   `app/build.gradle.kts`.
2. Create `keystore.properties` in the root with the usual key. Android only installs one version
   over another if both carry the same signature, so keep it safe; the file is not committed to Git.

   ```properties
   storeFile=C:/path/to/your-key.jks
   storePassword=…
   keyAlias=…
   keyPassword=…
   ```

3. Build the APK with `.\gradlew.bat :app:assembleRelease`. It is signed and written to
   `app/build/outputs/apk/release/app-release.apk`; without that file it comes out unsigned and
   cannot be installed.
4. When uploading it to Releases, name it `YTM-rs_movile.apk`: the download link above uses that
   name.

## Architecture

| Layer | Files | Responsibility |
| --- | --- | --- |
| Data | `data/Models.kt`, `MusicRepository.kt`, `NewPipeDownloader.kt`, `Downloads.kt`, `Lyrics.kt`, `LibrarySync.kt` | Models, search, playlists, artist page, suggestions, audio resolution, offline downloads with NewPipeExtractor, synced lyrics from LRCLIB and the library synced with the account (liked songs and playlists). |
| Persistence | `data/LibraryStore.kt`, `Prefs.kt`, `LocalProfileStore.kt`, `FeedCache.kt` | Liked songs, recents, playlists, searches and preferences in SharedPreferences; guest profile and Home feed stored on disk. |
| Playback | `playback/PlaybackService.kt`, `YtmDataSourceFactory.kt`, `PlayerViewModel.kt`, `DownloadService.kt` | MediaSessionService, ExoPlayer, lazy resolution of `ytm://audio/<videoId>` URLs and foreground downloads with a progress notification. |
| UI | `ui/YtmRoot.kt`, `ui/screens/*`, `ui/components/*` | Tab navigation, mini player, Compose screens and visual theme. |
| Theme | `ui/theme/*` | DM Sans, Figtree, ytm-rs red, light/dark schemes and accents. |

Songs are queued as Media3 items with a `ytm://audio/<videoId>` URI. When ExoPlayer is about to
open a song, `YtmDataSourceFactory` asks NewPipeExtractor for a fresh audio URL and substitutes it
in the `DataSource`. That way the queue, the notification and auto-advance work natively without
resolving the whole playlist when it is opened.

The queue is edited on that same Media3 list: `PlayerViewModel` exposes `playNext`, `enqueue`,
`removeFromQueue`, `clearQueue`, `moveInQueue` (with *gap* semantics: 0 is above the first item,
like YouTube Music's queue) and `undoLastQueueChange`, which keeps the list of `MediaItem`, the
index and the position from before the change and restores them with `setMediaItems`, so the song
that was playing keeps playing from where it was. Removing the current song is not allowed: there
would be nothing to replace it. Each change is announced once as a notice in `YtmRoot` (Removed
from the queue / Queue cleared / Will play next / Added to the queue) and the first two offer
**Undo**; a new change discards the previous undo, because the queue to go back to no longer
exists.

In `ui/screens/PlayerScreen.kt`, the queue sheet draws each row with its drag handle
(`QueueDragHandle`, which only drags after a long press) and its ⋮ menu (`QueueRowMenu`). The drag
uses the `LazyColumn`'s `layoutInfo` to work out which gap the row has reached, moves one place per
gesture and scrolls the list automatically when the row nears an edge. Rows deliberately have no
`key` of their own: a queue can hold the same song twice and the handle's gesture must survive the
row's own reordering. Songs already played are dimmed, and the current one is highlighted.

Autoplay uses the same radio as the web client's "Start radio" button: `POST next` with
`playlistId: RDAMVM<videoId>` and `params: wAEB8gECeAE%3D` (`InnerTube.radio`), plus its
continuation pages. It is requested when the queue is on its last song (`topUp`, from
`onMediaItemTransition`) rather than after it has stopped, and when the response arrives with the
queue already exhausted it jumps to the first new song with `seekToDefaultPosition`: a player left
in `STATE_ENDED` would replay the finished song from the start.

Your own playlists live in `data/PlaylistStore.kt` (`myplaylist://<id>` addresses them just as
`playlist?list=` addresses an account one) and are edited with the same verbs as the web client:
`playlist/create`, `browse/edit_playlist` with `ACTION_ADD_VIDEO`, `ACTION_REMOVE_VIDEO`,
`ACTION_SET_PLAYLIST_NAME` and `ACTION_REMOVE_VIDEO_BY_VIDEO_ID`, and `playlist/delete`. A change
is made on the phone first and in the account afterwards; without a session the account part does
not happen and the local playlist is the source of truth. The ones the account already has are
marked by asking youtube.com (`playlist/get_add_to_playlist`), which is the only place that says
which playlists contain a song: that request is signed as the WEB client (its own name, version and
origin) and, if it fails, it does not take the session down with it, because the dialog still works
without the marks.

A playlist is read from its own YouTube Music page (`InnerTube.playlistPage`), which brings all the
songs, the `setVideoId` of each one and, if it belongs to the account, the editable header. Moving a
song is `ACTION_MOVE_VIDEO_BEFORE` with the `setVideoId` of the one that ends up after it, or
without it to send it to the end, as in the desktop client. Changes are sent one at a time and in
order. Albums and mixes are still read with NewPipeExtractor.

`playback/PlaybackExtras.kt` accompanies the player: it applies each song's volume
(`LoudnessStore`), skips the `SponsorBlock` segments, saves the queue (`QueueStore`) and reports to
the account history. Explore is read with `InnerTube.moods`, `newAlbums` and `charts`, and links are
interpreted by `data/MusicLink.kt`.

`MusicRepository.resolveAudio` decides which YouTube player each song is requested from, in the
same order as the desktop client, and `data/AudioClient.kt` records which identity each URL must be
opened with. For Premium audio, `InnerTube.audioStream` requests the signed `player` with the web
player's timestamp and `data/WebPlayerDecoder.kt` solves the two URL challenges (`sig` and `n`)
with yt-dlp's EJS solver (`assets/ejs`), the same one the desktop client uses. It runs on the system
WebView's JavaScript engine, without network or files, and prepares each player version only once.
Before using the URL, it checks that it still responds past the first megabyte, which is where
YouTube cuts off the ones it does not want to serve in full; if not, the extractor takes over.

The artist page is built the same way NewPipe does it: the channel info is read (`ChannelInfo`,
which brings banner, avatar, verification and subscribers) along with its `albums` and `playlists`
tabs; songs come from the `tracks` tab if it exists or, otherwise, from a YouTube Music search
filtered by the artist's name. Titles are normalized to remove the repeated artist name and
marketing suffixes ("Coldplay - Yellow (Official Video)" becomes "Yellow"), as YouTube Music does.
If that channel has nothing (which happens with many "- Topic" ones), the lists come from the
artist's page on YouTube Music (`InnerTube.artistLists`).

Downloads use the same queue model. `DownloadManager` resolves the audio URL with NewPipeExtractor
and copies it with OkHttp to `filesDir/downloads/<id>.m4a` (plus a local artwork file), storing the
metadata as JSON. When a song is opened, `YtmDataSourceFactory` hands over the local file if it
exists and only requests a fresh URL when it has not been downloaded, so the queue, the
notification and auto-advance work the same online and offline. None of this needs storage
permissions: it lives in the app's private space.

Each download keeps its OkHttp `Call`: the progress button of a row (or of an album header) cancels
the call and deletes the `.part` file, so a half-finished download never appears as an available
song. Albums and playlists are queued and downloaded one after another.

The queue is run by `playback/DownloadService`, a `dataSync` foreground service: it keeps the
download going with the app in the background or the screen off and publishes in the notification
the current title, the batch progress ("3 of 13") and a **Cancel** button. When it finishes or is
cancelled, the service stops and removes the notification automatically.

`data/Lyrics.kt` asks [LRCLIB](https://lrclib.net) for lyrics by title, artist and duration (with a
fallback search and stripping suffixes such as "(Official Video)") and accepts synced LRC or plain
text. If there is no timed version, it looks in YouTube Music's Lyrics tab, without sending the
account. What is found is stored in `filesDir/lyrics` (the last 500, plus those of downloaded
songs); a failed connection is not remembered as "has no lyrics". `PlayerViewModel` loads them once
per song and `ui/screens/LyricsSheet.kt` highlights the current line, auto-scrolls and jumps to the
moment of the line you tap.

The Google session is stored in `data/SessionStore.kt` (YouTube cookies, taken in
`ui/screens/LoginScreen.kt`). Those cookies travel with every request to YouTube:
`NewPipeDownloader` sends them to the extractor and `data/InnerTube.kt` signs them with
`SAPISIDHASH` for YouTube Music's own calls (`FEmusic_home` feed and account profile).
The guest profile lives separately, in `data/LocalProfileStore.kt`: it is not a session and has no
cookies. The last Home feed the app loaded is stored in `data/FeedCache.kt` and served when YouTube
does not respond, so Home stays available offline. When the identity changes, both the in-memory
and on-disk copies are deleted, and an old request arriving late can no longer overwrite them with
the previous identity's feed.
A `Track` marked as live is queued with `MimeTypes.APPLICATION_M3U8`, so
`DefaultMediaSourceFactory` opens an `HlsMediaSource`: the manifest and segments are resolved with
the same `YtmDataSourceFactory` (which only transforms `ytm://` URIs).

The sign-in screen offers only the routes that leave a usable state:

1. **Sign in with Google**. `ui/screens/GoogleSignInWindow.kt` opens Google's page in a WebView, as
   the desktop client does, waits for it to reach music.youtube.com and takes the YouTube cookies.
   The window always shows which domain the page belongs to, does not impersonate another browser
   and deletes its own cookies when closed. Google may reject it depending on the account; the
   other two routes remain for that.
2. **Paste the browser session**. From a phone: install Firefox for Android, add the Cookie-Editor
   extension (open source), open music.youtube.com with the session signed in and export the
   cookies as "Header string" (or JSON); paste them into the app. From a computer: F12 → Network →
   a request to music.youtube.com → `Cookie` header. The screen includes both tutorials and checks
   that `SID`/`HSID` and `SAPISID` exist before saving.
3. **Continue as a guest**: a local profile without an account. The library was already local and
   the Home feed is stored in `data/FeedCache.kt`, so it stays there across launches and offline.

Chrome Custom Tab is not used: Chrome keeps its cookies in its own store and leaves no usable
session in the app. Neither is Credential Manager or OAuth: the ID token they return is meant for
authenticating against your own backend and is useless for the InnerTube API, which requires
browser session cookies (plus the `SAPISIDHASH` hash).

Without a session, the app does not go around as a stranger either: it stores the `visitorData`
token Google issues (the `visitor_id` endpoint, and the one `responseContext` carries in every
response) and sends it in the `X-Goog-Visitor-Id` header and in `context.client.visitorData`, just
like the web client. That token belongs to the device and not to the account, so it survives
signing out, and it is what makes anonymous responses come out complete and stable instead of
degrading.

## Known limitations

- Google decides whether to accept sign-in in the app's window: if it rejects an account, you have
  to paste the browser session (`Cookie`). Without an account, the app works with the anonymous feed
  and the local library, and the last Home loaded is kept on the phone.
- YouTube may for a while limit playback and downloads from a connection ("confirm you're not a
  bot"). With a session, the app tries other players, but without Premium the song may take a few
  more seconds to start, and if none responds all you can do is wait or switch networks.
- Live streams cannot be downloaded (they are not files, they are HLS broadcasts): the download
  button is replaced by the "LIVE" badge.
- The lyrics of a song that has never been opened or downloaded need a connection, and there are
  songs that neither source has. Live streams have no lyrics.
- A private, country-blocked or removed video shows a message, but cannot be played. An
  age-restricted one needs an adult account and, in practice, Premium: YouTube does not hand the
  full audio to other accounts this way.
- The library syncs when the app opens and from the button in the Library tab, not instantly. Likes
  and dislikes made offline are sent later; changes inside an account playlist need a connection.
- Premium quality depends on YouTube not changing its player: if the solver stops understanding it,
  the app keeps playing at the usual quality until it is updated.
- Downloads live in the app's private storage and are deleted when it is uninstalled, except those
  copied to Music/Aeri (Music/YTM before the rename). Those copies take up space separately and are
  not deleted along with the download.
- A song's volume is known when YouTube delivers it: songs downloaded with an earlier version play
  without normalization.

## Credits and license

- Inspired by **Aeri** (formerly ytm-rs) by grapedjuice (GPL-3.0); the icon and visual identity it
  had as ytm-rs are reused.
- Non-music segments: **SponsorBlock**, with its community's data.
- Extraction engine: **NewPipeExtractor** (GPL-3.0).
- Web player decryption: **[yt-dlp/ejs](https://github.com/yt-dlp/ejs)** (Unlicense), which includes
  **meriyah** (ISC) and **astring** (MIT); their notices are in the files themselves.
- Playback: **AndroidX Media3 / ExoPlayer**.
- Typefaces: **DM Sans**, **Figtree** and **Inter** (SIL Open Font License).

This project is not affiliated with YouTube or Google. It uses public YouTube Music data and
includes no advertising and no circumvention of paid content; offline downloads are local copies of
publicly accessible tracks and are only for listening to them without a connection. Because it uses
NewPipeExtractor, the project is distributed under **GPL-3.0**.
