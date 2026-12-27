# LuxTunes Mobile

An Android music player for the music that [LuxTunes](https://github.com/metric-ambient/luxtunes)
syncs to your phone. Plays, skips, ratings, playlists, and edits go back to LuxTunes at the
next sync.

There are two apps, built from this one project:

- **LuxTunes** for phones (`LuxTunes-Mobile.apk`): plays the library synced to the phone.
- **LuxTunes for TV** (`LuxTunes-TV.apk`), for Android TV and Google TV boxes: plays your
  library streamed from LuxTunes on your computer, over your home network. Until it is paired
  with a computer, it shows an example library. The phone app has none of the streaming
  code, and every build checks that.

The phone can also be a remote for the TV app (Settings → **Connect to TV**): it browses the
TV's library, chooses what plays, starts Radio Mixes, and adds to the TV's queue and playlists. No music plays on
the phone, and its own library does not change.

> **Disclaimer**
>
> LuxTunes was written entirely by Claude Opus 5.5.
> For the purpose of copyright, **metric-ambient is the author** of this software.
>
> The code has not been reviewed line by line by a person. It reads and writes your music
> files and the LuxTunes folder, moves or copies songs you add, deletes songs you delete, and
> talks to the internet when you allow it. Bugs could lose or damage data: **keep backups of your music
> and your devices** before using it.
>
> LuxTunes is provided **"as is", without warranty of any kind**, express or implied,
> including fitness for a particular purpose. You run it at your own risk; the author is not
> liable for any damage or data loss. See the [GPL-3.0 license](LICENSE), sections 15 and 16.

## What it does

### On the phone

- Plays what LuxTunes put in the `LuxTunes` folder on the phone (internal storage or SD
  card), with LuxTunes' own song details, ratings, play counts, lyrics, and playlists.
- Browse by artist, album, song, and playlist, with the tabs along the bottom (drag to
  reorder), a floating player with Play and a Shuffle switch for the screen you are on (remembered per screen), a full
  library search, an album grid with quick filters, long-press to tick several, a
  fast-scroll handle with letters, and sorting (also in reverse).
- Now Playing with album art, star ratings, and lyrics; timed lyrics (LuxTunes 0.8.5+)
  light up the line being sung. Hold Previous or Next to rewind or fast-forward. Works in
  split screen and landscape. Lock-screen, notification, and Bluetooth controls; the
  notification stays while paused.
- Records plays, skips, and ratings and hands them to LuxTunes at the next sync. A skip
  is pressing Next between 2 and 20 seconds into a song, as in LuxTunes.
- Shuffle works as in LuxTunes: albums heard lately come up early less often, songs heard
  in the last two days wait until last, and albums and artists are kept well apart. Also shuffle by albums or by artists.
- The Playlists tab has Up Next and the Radio Mix at the top, then Radio Mixes, Smart
  Playlists, Playlists, and Folders, each under a heading that folds away.
- Playlists and smart playlists made or changed on the phone go back to LuxTunes at the
  next sync (LuxTunes 0.6.0 or newer). Smart playlists use LuxTunes' own rules and stay
  up to date on the phone.
- Playlist folders from LuxTunes (0.9.9 or newer): open a folder to see what is in it, make
  folders, move playlists and folders, rename, and delete (the playlists inside are kept).
- Featured artists shown with each song ("Song (ft. Ann, Bo)"), found by search, and
  listed under Featured On on their artist page. Compilations are listed under the
  compilation (or Various Artists), as in LuxTunes.
- Radio Mix: start one from a song, album, or artist (the Radio Mix button or a ⋮ menu) for an endless mix of related songs
  from your library, picked by genre closeness (from a built-in genre list), artist, your
  playlists, plays, ratings, and year. Like (♥) or turn down (⊘) songs, Refresh, Discover
  (songs you rarely play), and Save Mix: Playlists → Radio Mixes brings a saved mix back with its
  songs, and it keeps growing as it plays. Saved mixes (their names, what they start from, and
  Discover) sync with LuxTunes when it has them; their songs and the likes stay on the phone.
- Songs with several genres ("Metalcore, Post-hardcore") are listed under each genre, and
  songs by several artists (LuxTunes 0.9.2's Artists, "Lümen; Grayfield") under each artist.
  Get Info edits Genre, Artists, and Featured Artist as pills.
- Search ignores case and accents ("lumen" finds Lümen) and matches every word typed.
- Android Auto: Playlists, Artists, Albums, and Radio Mix tabs on the car's screen, search and
  "play …" by voice. (Android Auto lists apps not from the Play Store only after you turn on
  Unknown sources in its developer settings.)
- Movies and TV shows play full screen.
- Settings → Sound: LuxTunes' ten-band equalizer with the same presets (synced with the
  computer) and a preset per song, album, artist, or playlist (Set EQ…), crossfade, playback speed for music and for
  audiobooks/podcasts, ReplayGain, and mono. Settings → Playback: autoplay, what happens
  during phone calls and when other apps play sound, and headphones and Bluetooth.
- Sleep timer, from 15 minutes to 8 hours, fading out at the end.
- Headphone and Bluetooth options: headset buttons, play on connect, and stopping a car
  from starting music by itself.
- Dark, Material, and Light themes with your own colors, or an accent color taken from the
  album art.
- Tabs for artists, album artists, genres, composers, podcasts, audiobooks, movies, and TV
  shows (choose them in Settings → Tabs & Browsing). Get Info edits song details (sent to
  LuxTunes at the next sync). Deleting songs from the phone is only until the next sync, if
  they are still chosen in LuxTunes.
- Wi-Fi Sync (Android 10 or newer): pair the phone with LuxTunes once over the USB cable,
  then sync on the same network without it. Sync Now chooses what to sync on the phone, with
  LuxTunes' own choices and space estimate, its questions, progress, and Cancel; Connect Only
  lets LuxTunes run the sync. It keeps going with the screen off (with a notification).
- Podcasts: Subscribe… (paste a feed address), Refresh All, and Settings on the
  Podcasts tab. Each podcast's All Episodes lists every episode, to download one or all (Wi-Fi
  only), refresh just that podcast, or unsubscribe. Podcast Settings can remove old episodes
  (the same settings as in LuxTunes). Always a tap and a question first, over https:// only.
  Episodes download one after another, each with its own button to cancel, and new ones get a
  dot when you open the podcast. Subscriptions and episodes go to LuxTunes at the next sync.
- Skips sponsor segments in podcasts: the ones LuxTunes finds, and ones the phone finds itself
  in episodes downloaded on it, right after each download when the battery isn't low (sent to
  LuxTunes at the next sync). Settings → Playback turns skipping and looking off.
- Add Folder to Library moves (or copies) songs already on the phone into the library;
  they go to LuxTunes at the next sync (LuxTunes 0.8.2 or newer).
- Long items (movies, TV shows, audiobooks, podcasts, or 30 minutes or more) scrub finely:
  slide your finger down off the position bar while dragging to slow it down. Audiobooks and
  podcasts with chapters (MP3 or M4A/M4B) show them on the bar and in a Chapters list.
- Picks up where you left off: the play queue, the song, and the position. Podcasts and
  audiobooks each start where you stopped, and that goes back to LuxTunes too (0.9.9 or newer).
- Settings → Report a Problem e-mails the app's logs, with personal details taken out, after
  showing you the whole report.
- No Google services, so it also runs on de-Googled phones. (See Privacy for what goes online.)

Needs Android 8 or newer.

### On the TV

- A layout made for the remote: a side bar (Now Playing, Search, Music, Movies, TV Shows,
  Podcasts, Audiobooks, and Settings) and grids of covers. Music shows Playlists, Artists, and
  Albums, with Shuffle All.
- Albums, playlists, and Radio Mixes list their songs, with each song's artist where the list
  has several, and a ⋮ button per song (Radio Mix, Add to Queue, Add to End of Queue).
- Now Playing shows the art, timed lyrics, and, below the controls, what plays next, more by
  the artist, and Go to Radio Mix while a mix plays. A Radio Mix keeps growing as it plays.
- Movies and TV episodes start where you stopped, with Resume or Start Over.
- Skips the sponsor segments LuxTunes found in podcast episodes (Settings turns it off), and
  plays gapless albums without a fade.
- Plays, skips, and where you stopped go back to LuxTunes on the computer.
- Search groups its results into artists, albums, songs, and everything else.
- Settings → Send Log to Computer gives the TV's log, with personal details taken out, to
  LuxTunes for its Report a Problem (LuxTunes 1.0.0 or newer).

Needs Android 10 or newer.

## Privacy

No account, no ads, and no usage data is sent. Your music, ratings, plays, and playlists go
only to your own computer, over USB or your own network, when you sync.

**Going online.** The phone app goes online only for Check for Updates (github.com) and
podcasts (each podcast's own website), and only after you tap and confirm. The TV app goes
online only for Check for Updates. Every connection uses HTTPS, and an update is checked
against GitHub's published checksum. GitHub and podcast sites see your internet address, as
any website would.

**On your home network.** Local addresses only, and only between paired devices. Both sides
check certificates (TLS 1.3), each device's key stays in Android's protected key storage, and
there is no server in between. Nothing announces itself or searches the network.

- Wi-Fi sync: the phone connects to LuxTunes on your computer (port 52740) only when you tap
  Sync Now or Connect Only, only to a computer it was paired with by cable, and only on the
  network where it was paired. The computer can reach only the `LuxTunes` folders. The app
  makes up a random identifier once, so LuxTunes recognizes the phone.
- TV streaming: the TV connects only to the computer it was paired with (with a one-time code
  shown on the computer), and only while the TV app is open. The protocol is in the LuxTunes
  repo ([docs/tv-streaming-protocol.md](https://github.com/metric-ambient/luxtunes/blob/main/docs/tv-streaming-protocol.md)).
- Phone remote: the TV accepts phones (port 52795) only while Settings → Phone Remote is on
  and the TV app is open, and only phones paired with the code it shows. The phone connects
  only when you choose Connect, and closing the phone app ends it. A phone kept with
  "Remember this phone" connects again without a code; any other phone is forgotten when it
  disconnects or goes quiet for two minutes.

**Problem reports.** The apps keep their own logs in private storage and never send them by
themselves. On the phone, Settings → Report a Problem shows the whole report, with names,
folders, device names, and addresses taken out, then hands it to your e-mail app. On the TV,
Settings → Send Log to Computer sends the cleaned log to the paired computer, where LuxTunes'
Help → Report a Problem… includes it.

Radio Mix is worked out on the phone. The current mix, its songs, and your likes and dislikes
stay in the app's private storage. Only saved mixes go to LuxTunes at a sync: their names,
what they start from, and Discover.

## Credits

Genre data: MusicBrainz and Wikidata (CC0), in `app/src/main/assets/genres.json`, from the
LuxTunes desktop app.

## Installing

### On a phone

1. Download `LuxTunes-Mobile.apk` from the latest release onto your phone
   ([direct link](https://github.com/metric-ambient/luxtunes-mobile/releases/latest/download/LuxTunes-Mobile.apk)).
2. Open it. Android asks you to allow installing apps from your browser or file manager
   the first time; allow it, then tap **Install**.
3. Open LuxTunes Mobile and allow **All files access** when asked. The app needs it to
   read the LuxTunes folder and write `changes.json` there.
4. Sync your phone from LuxTunes on the computer (USB, "File transfer" mode), then open
   the app.

### On a TV box

A TV has no browser for downloads, so the APK goes on with a helper app:

1. On the TV box, install **Downloader** (by AFTVnews) from the Play Store.
2. Open it and enter the address
   `https://github.com/metric-ambient/luxtunes-mobile/releases/latest/download/LuxTunes-TV.apk`.
3. When it has downloaded, choose **Install**. The first time, Android asks you to allow
   Downloader to install apps; allow it, then go back and choose Install again.
4. LuxTunes appears on the TV's home screen (on some TVs, under **Apps**).
5. On the computer, turn on **TV Streaming** in LuxTunes (Preferences → Network) and choose
   **Pair a TV…**. On the TV, open Settings → **Pair with a Computer** and enter the address
   and the code it shows. The TV needs Android 10 or newer.

To use a phone as the remote: on the TV, turn on Settings → **Phone Remote** (it shows the
TV's address). On the phone, open Settings → **Connect to TV**, enter that address, choose
**Pair**, and enter the code the TV shows. Tick **Remember this phone** on the TV to skip the
code next time and to let that phone rename and delete playlists. Both need Android 10 or newer.

Updates come from the TV app itself: Settings → **Check for Updates**. The first time,
the TV asks you to allow LuxTunes to install apps.

(Or, from a computer with `adb`: `adb connect <the TV's address>`, then
`adb install LuxTunes-TV.apk`.)

## How it works with LuxTunes

The folder format is described in the LuxTunes repo
([docs/android-library-format.md](https://github.com/metric-ambient/luxtunes/blob/main/docs/android-library-format.md)).

- `library.db` (written by LuxTunes) is read-only for the app. The app copies it into its
  own storage whenever a sync replaces it.
- `changes.json` is how the phone talks back: plays and skips since the last sync, ratings
  changed on the phone, and (format 2) playlist changes, equalizer changes, songs added with
  Add Folder, edited song details, and saved Radio Mixes (when `library.db` has a
  `radio_mixes` table), and sponsor segments found on the phone (when `library.db` sends its
  own). LuxTunes adds them to the library and empties the
  file, keeping anything the phone wrote while it was reading; the app then keeps only what
  hasn't arrived yet. Besides that file, the app only writes song files it adds with Add
  Folder, and deletes the ones you delete.
- `changes.json` is updated as soon as something happens, and again when the phone is
  plugged in for file transfer, so it's current when LuxTunes reads it.
- Lyrics come from LuxTunes when it has them (timed ones too, from LuxTunes 0.8.5),
  otherwise from the song file's own tags.
- LuxTunes decides what's on the phone: a song deleted on the phone comes back at the
  next sync if it's still selected in LuxTunes.

## Tech stack

| Part | Library |
|---|---|
| Language | Kotlin |
| Interface | Jetpack Compose (Material 3) |
| Playback | AndroidX Media3 (ExoPlayer, MediaSession) |
| Images | Coil |
| Data | SQLite |

## Project layout

```
app/src/main/java/io/github/metricambient/luxtunes/    shared by both apps
    data/       LuxTunes folder, library import, the app's database, changes.json
    pairing/    pairing with a one-time code, and each device's own certificate
    playback/   playback service and the connection to it
    remote/     the phone as a remote for the TV app
    ui/         the phone's screens (Compose)
app/src/phone/  the phone app's own parts (its manifest)
app/src/tv/     the TV app: its screens (tv/), streaming (tv/streaming/), the phone remote
                (tv/remote/), its manifest, and its banner
app/src/test/   unit tests (fake data only); app/src/testTv/ for the TV's
release-notes/  each release's notes (1.0.0.md for v1.0.0); a tag without them is not published
scripts/check-phone-apk.sh   stops the build if TV code gets into the phone APK
scripts/check_push.py        stops a commit or push of anything that is not a project file
.githooks/pre-push           runs that check on every push
```

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
