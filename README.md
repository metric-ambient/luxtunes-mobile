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
TV's library, chooses what plays, and adds to the TV's queue and playlists. No music plays on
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
  computer) and a preset per song, album, artist, or playlist (Set EQ…), crossfade or gapless, playback speed for music and for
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
  Subscriptions and episodes go to LuxTunes at the next sync.
- Add Folder to Library moves (or copies) songs already on the phone into the library;
  they go to LuxTunes at the next sync (LuxTunes 0.8.2 or newer).
- Picks up where you left off: the play queue, the song, and the position. Podcasts and
  audiobooks each start where you stopped, and that goes back to LuxTunes too (0.9.9 or newer).
- Goes online only when you tap Check for Updates or a podcast button, and asks first every
  time. Sync over Wi-Fi stays on your own network. No Google services, so it also runs on
  de-Googled phones.

Needs Android 8 or newer.

### On the TV

- A layout made for the remote: a side bar (Now Playing, Search, Music, Movies, TV Shows,
  Podcasts, Audiobooks, and Settings) and grids of covers. Music shows Playlists, Artists, and
  Albums, with Shuffle All.
- Albums, playlists, and Radio Mixes list their songs, with each song's artist where the list
  has several, and a ⋮ button per song (Radio Mix, Add to Queue, Add to End of Queue).
- Now Playing shows the art, timed lyrics, and, below the controls, what plays next, more by
  the artist, and Go to Radio Mix while a mix plays.
- Movies and TV episodes start where you stopped, with Resume or Start Over.
- Plays, skips, and where you stopped go back to LuxTunes on the computer.
- Search groups its results into artists, albums, songs, and everything else.

Needs Android 10 or newer.

## Privacy

LuxTunes Mobile collects nothing about you: no accounts, ads, analytics, or tracking.
Your music, ratings, plays, and playlists stay on the phone and go only to your own
computer, over USB or your own Wi-Fi network, when you sync.

The app goes online only when you tap Check for Updates, or Subscribe, Refresh, or Download
for podcasts, and it asks first every time. Nothing goes online by itself. GitHub (for
updates) and each podcast's website then see your internet address, as any website would.

Wi-Fi sync pairs the phone with your computer over the USB cable: each keeps the other's
certificate, and the phone's key stays in Android's protected key storage. The phone only
connects when you tap Sync Now or Connect Only, only to a paired computer, and only from the
network it was paired on; it never listens and never searches the network. The computer can
only reach the `LuxTunes` folders. The app makes up a random identifier once, so LuxTunes
recognizes the phone; it is not tied to the phone or to you.

The TV app goes online only when you choose Check for Updates. Streaming reaches only the
computer it was paired with, on your home network, and only while the app is open: never the
internet. Pairing uses a one-time code shown on the computer; each side keeps the other's
certificate, the TV's key stays in Android's protected key storage, and the code never crosses
the network. The protocol is in the LuxTunes repo
([docs/tv-streaming-protocol.md](https://github.com/metric-ambient/luxtunes/blob/main/docs/tv-streaming-protocol.md)).

The phone remote works only when you choose Connect to TV, only with a TV you name by its
address on your home network, and only while both apps are open; closing the phone app ends
it, and it never reconnects by itself. The TV listens for phones only while its Settings →
Phone Remote is on and the TV app is open, and answers only phones that paired with the code it
shows. A phone kept with "Remember this phone" connects again without a code; any other phone
is forgotten when it disconnects or goes quiet for two minutes. Neither side searches the
network or announces itself.

Radio Mix is worked out on the phone. The current mix, its songs, and your Radio Mix likes and
dislikes are kept in the app's private storage (never the shared `LuxTunes` folder), and are
never sent. Only saved mixes go to LuxTunes at a sync: their names, what they start from, and
Discover.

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
  `radio_mixes` table). LuxTunes adds them to the library and empties the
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
scripts/check-phone-apk.sh   stops the build if TV code gets into the phone APK
scripts/check_push.py        stops a commit or push of anything that is not a project file
.githooks/pre-push           runs that check on every push
```

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
