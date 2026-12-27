package io.github.metricambient.luxtunes.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController

// ---- Playback ----------------------------------------------------------------------------------

/**
 * Settings → Playback: what happens when: songs ending and starting, phone calls and other
 * apps, headset buttons, and plugging in or connecting headphones, speakers, and cars.
 */
@Composable
fun PlaybackSettingsScreen(nav: NavHostController) {
    val prefs = app().prefs
    val s by prefs.settings.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Playback")
        Heading("Playing")
        ToggleRow(
            "Autoplay", "Plays the next song when one ends.", s.autoplay,
        ) { on -> prefs.update { it.copy(autoplay = on) } }
        ToggleRow(
            "Launch Now Playing View",
            "Starting a song opens Now Playing.",
            s.launchNowPlaying,
        ) { on -> prefs.update { it.copy(launchNowPlaying = on) } }
        ToggleRow(
            "Skip sponsored podcast segments",
            "Jumps over ads that LuxTunes or this phone found in podcast episodes.",
            s.skipSponsors,
        ) { on -> prefs.update { it.copy(skipSponsors = on) } }
        HorizontalDivider(color = Lux.panel)

        Heading("Calls and Other Apps")
        ToggleRow("Pause on Phone Call", "Pauses during phone calls.", s.pauseOnCall) { on ->
            prefs.update { it.copy(pauseOnCall = on) }
        }
        ToggleRow("Resume on Phone Call", "Carries on playing when the call ends.", s.resumeAfterCall) { on ->
            prefs.update { it.copy(resumeAfterCall = on) }
        }
        ToggleRow(
            "Pause on Focus Lost",
            "Pauses while another app plays sound.",
            s.pauseOnFocusLoss,
        ) { on -> prefs.update { it.copy(pauseOnFocusLoss = on) } }
        ToggleRow(
            "Ignore Other Apps",
            "Keeps playing whatever other apps do. Calls follow the settings above.",
            s.ignoreOtherApps,
        ) { on -> prefs.update { it.copy(ignoreOtherApps = on) } }
        HorizontalDivider(color = Lux.panel)

        Heading("Headset Buttons")
        ToggleRow(
            "Obey Headset Commands",
            "Play, pause, and skip with headphone and Bluetooth buttons.",
            s.obeyHeadset,
        ) { on -> prefs.update { it.copy(obeyHeadset = on) } }
        ToggleRow(
            "High Priority Mode",
            "Headset buttons reach LuxTunes even when it is not playing.",
            s.highPriority,
        ) { on -> prefs.update { it.copy(highPriority = on) } }
        HorizontalDivider(color = Lux.panel)

        Heading("Wired Headphones")
        ToggleRow(
            "Begin Play on Connect",
            "Starts playing when headphones are plugged in.",
            s.playOnWired,
        ) { on -> prefs.update { it.copy(playOnWired = on) } }
        HorizontalDivider(color = Lux.panel)

        Heading("Bluetooth")
        ToggleRow(
            "Begin Play on Bluetooth Connect",
            "Starts playing when Bluetooth headphones, a speaker, or a car connects.",
            s.playOnBluetooth,
        ) { on -> prefs.update { it.copy(playOnBluetooth = on) } }
        ToggleRow(
            "Block Receiver Auto Play",
            "Ignores the \"play\" a car or speaker sends by itself when it connects.",
            s.blockReceiverPlay,
        ) { on -> prefs.update { it.copy(blockReceiverPlay = on) } }
    }
}

// ---- Help -------------------------------------------------------------------------------------

private val HELP: List<Pair<String, String>> = listOf(
    "Getting your music onto the phone" to
        "LuxTunes Mobile plays the music that LuxTunes (on your computer) copies to the phone.\n\n" +
        "1. Connect the phone to the computer with a USB cable and choose \"File transfer\" on the phone.\n" +
        "2. In LuxTunes, pick the phone under Devices, choose what to sync, and sync.\n" +
        "3. Open this app. It finds the LuxTunes folder by itself and shows your library.\n\n" +
        "If the app asks where your library is, choose the phone's storage or the SD card " +
        "(whichever you synced to). You can change it later in Settings → Library & Sync.",
    "Plays, ratings, and playlists go back to LuxTunes" to
        "Everything you do here is remembered: songs played and skipped, star ratings, " +
        "playlists and saved Radio Mixes you make or change, song details you edit, songs you add, " +
        "and equalizer changes. At the next sync, LuxTunes picks it all up, so your computer library stays " +
        "up to date.\n\n" +
        "A song counts as played when it plays to the end, and as skipped when you press Next " +
        "between 2 and 20 seconds into it (from the app, the notification, headphones, or the " +
        "car). Tapping quickly through songs doesn't count as skipping them.\n\n" +
        "Settings → Library & Sync shows what's waiting to go back. Rename Library there gives " +
        "the library a new name, which goes to LuxTunes at the next sync too.",
    "Syncing over Wi-Fi" to
        "With the phone and the computer on the same network, you can sync without a cable " +
        "(Android 10 or newer). They're paired once, by cable: in LuxTunes, tick \u201cSync this " +
        "phone over Wi-Fi\u201d on the phone's Summary and sync. Wi-Fi Sync then turns on here by " +
        "itself, and the computer shows in Settings → Wi-Fi Sync. (LuxTunes needs Wi-Fi sync turned " +
        "on in its Preferences → Network.)\n\n" +
        "To sync, open Wi-Fi Sync in the ⋮ menu (or tap the computer in Settings → Wi-Fi Sync):\n" +
        "• Sync Now: choose what to sync here, as on the phone's page in LuxTunes, and tap Sync. " +
        "With a choice like Selected playlists, artists, albums, and genres, each list has its own " +
        "button under it: tap Artists (for example) to tick the ones you want, then Done. Sync To " +
        "picks internal storage or the SD card. " +
        "Questions from the sync show up here, and Cancel Sync stops it safely. When the sync is " +
        "done, the phone disconnects; to sync again, tap Sync Now again.\n" +
        "• Connect Only: the phone shows under DEVICES in LuxTunes, and the sync is run from there.\n\n" +
        "While it runs, a bar above the floating player (and in Now Playing) shows the progress; tap " +
        "it to open the sync screen. When the sync is done, the bar shows the result for a few seconds.\n\n" +
        "The sync goes on with the screen off or in another app; the notification shows it. You can " +
        "keep listening meanwhile: plays and ratings are kept, and the library updates when the sync " +
        "is done.\n\n" +
        "The phone only connects from the network it was paired on. If the computer's address or the " +
        "network changes, sync once by cable. Forget This Computer (in a computer's menu) stops it " +
        "from ever syncing with this phone over Wi-Fi.",
    "Podcasts" to
        "You can subscribe to podcasts on the phone, as in LuxTunes.\n\n" +
        "At the top of the Podcasts tab:\n" +
        "• Subscribe…: paste the podcast's feed address (its RSS link, usually on the " +
        "podcast's website). You get its newest episode.\n" +
        "• Refresh All: gets the new episodes of every podcast you subscribe to: only ones that " +
        "came out after the newest one you have. While it runs, " +
        "it turns into Cancel.\n" +
        "• Settings: Podcast Settings (below).\n\n" +
        "A number in a circle before a podcast's name is how many episodes were downloaded on the phone " +
        "since you last opened it. Opening the podcast clears the number, and its new episodes get a " +
        "dot until you go to another screen. Playing a new episode takes its dot away.\n\n" +
        "Long-press a podcast (or use its ⋮ menu) for Copy RSS Link, Download All, and Unsubscribe….\n\n" +
        "Open a podcast to see its episodes. Beside All Episodes, Refresh gets the new episodes of " +
        "just that podcast.\n\n" +
        "Tap All Episodes to see every episode it offers, newest first:\n" +
        "• The round button in front of an episode downloads it. Tap as many as you like: each waits " +
        "its turn (an empty ring), then downloads (a spinning ring). Tap a ring to cancel just that " +
        "episode; Cancel stops them all. Episodes already on the phone have no button. Tap an " +
        "episode to read about it.\n" +
        "• Download All gets every episode that isn't on the phone yet. It works on Wi-Fi only, " +
        "and says first how much space they take.\n" +
        "• Unsubscribe… stops getting new episodes, after asking. The ones you have stay.\n" +
        "Played episodes have a check, and their names are greyed. One you're partway through " +
        "shows how far in you are, at the right end of its second line.\n\n" +
        "An episode never downloads twice. If LuxTunes on your computer already put it on the " +
        "phone, it's skipped. If you downloaded one on the phone and LuxTunes later sends its own " +
        "copy, the phone keeps LuxTunes' copy, with your plays, rating, and place, and removes its own.\n\n" +
        "Podcasts, audiobooks, movies, and TV episodes start where you stopped. Where you stopped goes to LuxTunes at the " +
        "next sync.\n\n" +
        "Podcast Settings can remove old episodes: unplayed ones after some days, and played ones " +
        "after some days. Both are off at first. An episode you're partway through always stays. " +
        "They're the same settings as in LuxTunes on your computer. Find them on the Podcasts tab " +
        "(Settings), or in Settings → Library & Sync. Removed episodes stay listed in All Episodes, " +
        "where you can download them again.\n\n" +
        "Sponsor segments: LuxTunes on your computer finds ads in podcast episodes (chapters named as " +
        "ads, and audio that repeats across episodes, like a pre-recorded ad), and playing jumps " +
        "over them, with a short message. They're shaded on the position bar. If you drag into " +
        "one, it plays. The phone looks through episodes downloaded on it itself, right after each " +
        "download (when the battery isn't low), and tells LuxTunes what it found. While it works, a bar " +
        "above the floating player shows how far it is; Stop ends it for now, and it carries on later. " +
        "Settings → Playback → Skip sponsored podcast segments turns skipping and looking off. Ads " +
        "already found are kept, and turning it back on looks through the episodes still waiting.\n\n" +
        "The app only goes online when you tap, and it asks first, every time. Downloads keep going " +
        "with the screen off. The bar above the floating player shows them, with Cancel.\n\n" +
        "New episodes and subscriptions go to LuxTunes on your computer at the next sync. Podcasts " +
        "you subscribe to in LuxTunes show here too. An episode you delete isn't downloaded again " +
        "by a refresh.",
    "Playing music" to
        "Tap a song to play it (Settings → Tabs & Browsing → Default Song Action decides what plays: the " +
        "list from that song, just that song, or the list shuffled). Tapping the song already " +
        "playing from that same list opens Now Playing without starting it again.\n\n" +
        "The floating bar near the bottom shows what's playing; tap it for Now Playing. Beside " +
        "it, Play plays whatever screen you're on (a tab, an artist, an album, a playlist, or the " +
        "Radio Mix). The Shuffle switch next to it (lit while on) makes Play shuffle; each screen " +
        "remembers whether you had it on. Tapping the bar grows it into Now Playing, art and all; Back shrinks it back.\n\n" +
        "In Now Playing, the stars above the controls rate the song (Settings → Appearance → Hide " +
        "Ratings hides them). Tap the album art (or the empty " +
        "space around it) to see the lyrics, and again to hide them; a song without lyrics says so. " +
        "With timed lyrics from LuxTunes, the " +
        "line being sung lights up and stays in the middle (Settings → Appearance turns this off).\n\n" +
        "Shuffle and Repeat are next to the play button. Turning Shuffle off goes back to the " +
        "original order. When they're on, they light up with a dot underneath.\n\n" +
        "Hold down Previous or Next to rewind or fast-forward through the song.\n\n" +
        "In anything long (movies, TV shows, audiobooks, podcasts, or anything of 30 minutes or " +
        "more), you can scrub finely: while dragging the position bar, slide your finger down " +
        "off it. The farther down, the slower the place moves: half speed, quarter speed, then " +
        "fine. Grab the round thumb to start from where you are without jumping.\n\n" +
        "Audiobooks and podcasts with chapters show them as small marks on the bar. The Chapters " +
        "button in the bar at the bottom (in place of Radio Mix) lists them, the one playing " +
        "marked; tap one to go to its start. Handy after reading ahead in the printed book.\n\n" +
        "Names too long to fit (song, artist, album, a page's title) scroll across after a few " +
        "seconds, then pause and go again.\n\n" +
        "The bar at the bottom of Now Playing has Get Info, Radio Mix (a mix from the song; Chapters instead for an item with chapters), the " +
        "sleep timer, the equalizer, Add to Playlist, the queue (the Radio Mix while one plays), " +
        "and More. To go back, use the phone's own Back.\n\n" +
        "Shuffle works as in LuxTunes: albums you've heard in the last two weeks come up early " +
        "less often, and songs you heard in the last two days (or this session) wait until " +
        "everything else has played. Albums and artists are kept well apart: in a big list, " +
        "the same album doesn't come back for up to 150 songs, nor the same artist for up to 40. " +
        "Songs marked Skip When Shuffling in LuxTunes are left out. With Repeat All on, each " +
        "pass through the list is shuffled again.",
    "Finding things fast" to
        "Start scrolling a long list and a handle appears on the right edge. Drag it to jump " +
        "anywhere in the list; a big letter in the middle shows where you are (or the year, " +
        "rating, or plays, depending on how the list is sorted).\n\n" +
        "At the top of each tab: Search and Sort. Search covers the whole library (the buttons " +
        "along its top narrow it to artists, albums, songs, or playlists); it's also in every More " +
        "menu. It ignores case and accents (\"lumen\" finds Lümen, \"sigur ros\" finds Sigur Rós), " +
        "and finds songs with every word you type, in any of their details. Sort " +
        "has Inverse sort, to turn any order around: least played first, oldest first, Z to A. " +
        "Each tab remembers where you were in it.\n\n" +
        "The Albums tab has quick filters along the top: All, Recently Added, and Compilations.\n\n" +
        "The tabs are along the bottom, with More at the bottom right (Search, Radio Mix, Sleep Timer, Add Folder, " +
        "Wi-Fi Sync and Connect to TV once they are set up, Rescan Device, Change Theme, Check for Updates, " +
        "and Settings). When there are more tabs " +
        "than fit, an arrow at the edge shows which way they are; tap it or swipe the tabs.",
    "Adding songs from the phone" to
        "Settings → Library & Sync → Add Folder to Library (also in the ⋮ menus) moves the songs in " +
        "a folder on the phone into the LuxTunes folder, sorted into artist and album folders the " +
        "way LuxTunes does, and adds them to the library straight away.\n\n" +
        "To keep the originals where they are, turn on Do not move original files on import " +
        "(Settings → Library & Sync). The songs are then copied, so each one takes up twice the space.\n\n" +
        "At the next sync, LuxTunes on your computer adds them to its library too.",
    "Editing song details" to
        "Get Info (in a song's ⋮ menu, an album's or artist's ⋮ menu, Now Playing's More, or the info " +
        "button in select mode) has an Edit button. Change the name, artist, album, year, track " +
        "and disc numbers, and more.\n\n" +
        "Genre, Artists, and Featured Artist are pills: type a name and press Enter (or pick a " +
        "suggestion, or choose one from the library with ▾); typing ; (and , for genres) also " +
        "makes a pill, and pasting \"A; B\" makes two. ✕ removes a pill; tapping it puts it back " +
        "in the box to change. A song with several genres is listed under each in the Genres tab.\n\n" +
        "Artists is only for a song by several artists: a song by \"Lümen & Grayfield\" with " +
        "Artists Lümen and Grayfield is listed under each of them in the Artists tab, and Radio Mix " +
        "From This Artist takes it in. When each part of the Artist is already an artist of its " +
        "own, Edit suggests them.\n\n" +
        "With several songs, only the details you change are changed; a box showing Mixed means " +
        "the songs differ there.\n\n" +
        "The changes show straight away and go to LuxTunes at the next sync, which writes them " +
        "into the song files.",
    "Radio Mix" to
        "Radio Mix makes an endless mix of related songs from your library. Start one with the " +
        "Radio Mix button (two notes in a circular arrow) at the bottom of Now Playing (from the " +
        "song), an album page (from the album) or an artist page (from the artist), or from a ⋮ " +
        "menu: Start Radio Mix from Song, Album, or Artist. Songs are picked by how close their " +
        "genres are, with the artist, your playlists, plays, ratings, and year counting too. Near " +
        "the end, 25 more songs are added, never repeating one. Find it again at the top of the " +
        "Playlists tab or in the main More menu.\n\n" +
        "On the Radio Mix screen: ♥ likes a song on Radio Mixes like this one; ⊘ (not interested) " +
        "skips it, takes it off, and keeps it off ones like it. Remove from Radio Mix counts the same " +
        "as ⊘. Tap the lit one again to undo. Refresh makes a new mix from the same start; Discover " +
        "(lit while on) prioritizes related songs you rarely or never play. More (⋮) has Likes & " +
        "Dislikes (also in Settings).\n\n" +
        "Save Mix keeps the mix under Playlists → Radio Mixes. Opening a saved mix brings it back " +
        "with its songs as they were, and it keeps adding songs as it plays; what happens to it " +
        "while it plays (songs added or taken off, Refresh, Discover) stays with it. A saved mix " +
        "is named after what it started from, with \u201cRadio\u201d after it; Rename and Delete " +
        "are in its ⋮ menu.\n\n" +
        "Saved mixes sync with LuxTunes (when LuxTunes on the computer has them): their names, " +
        "what they start from, and Discover. Their songs stay on each device, so a mix saved on " +
        "the computer starts fresh the first time it is opened here. Likes and dislikes stay on " +
        "this phone.",
    "Queue (Up Next)" to
        "In any ⋮ menu, Add to Queue plays songs right after the current one (and after anything " +
        "you queued before). Add to End of Queue puts them at the very end.\n\n" +
        "See or change the queue with the list button at the bottom of Now Playing (Back " +
        "returns to Now Playing), or with Up Next at the top of the Playlists tab.",
    "Artists, albums, and playlists" to
        "On an artist page, two buttons beside the picture switch with one tap: shuffling by " +
        "songs or by albums (or long-press the Shuffle switch beside the floating bar and pick " +
        "Shuffle by Song or Shuffle by Album; while Shuffle is on, it shows Song or Album), and Song View (all the songs in one list) or Album View. Each artist " +
        "remembers its own shuffle choices; Song View or Album View is kept for next time.\n\n" +
        "To go back, use the phone's own Back. The bar at the bottom of a page has Get Info for " +
        "the page's songs at the left (Search on pages without songs) and More (⋮) at the right. " +
        "Between them, as in Now Playing: Radio Mix (a mix from the album or artist; on a playlist " +
        "it opens the Radio Mix), the sleep timer, the equalizer, Add to Playlist (for the page's " +
        "songs), and the queue.\n\n" +
        "Below an artist's albums, Featured On lists songs by other artists that feature them, " +
        "and Play takes them in with the artist's own songs " +
        "(Settings → Tabs & Browsing → Exclude Featured hides them).\n\n" +
        "Songs on a compilation (a soundtrack, a \"Now\" album) are listed under the compilation in " +
        "Artists: its Album Artist, or Various Artists. They also show under each of their artists " +
        "who has songs outside compilations; an artist only ever on compilations gets no entry of " +
        "their own (Search and Radio Mix still find them). Settings → Tabs & Browsing → Group Compilations " +
        "turns this off: then compilation songs are listed under each of their artists.",
    "Playlists and smart playlists" to
        "The Playlists tab starts with Up Next and the Radio Mix playing, side by side. Below them " +
        "are groups, each under a small heading: Radio Mixes (saved mixes), Smart Playlists, " +
        "Playlists, and Folders. Tap a heading to fold its group away, and again to show it.\n\n" +
        "Under Playlists, tap Create Playlist. Or add songs from any ⋮ menu: Add to Playlist.\n\n" +
        "Create Smart Playlist makes a playlist that fills itself from rules, like \"Rating is " +
        "5 stars\" or \"Genre contains Rock\". Smart playlists work as in LuxTunes.\n\n" +
        "Folders from LuxTunes show under Folders. Tap one to see what's in it. " +
        "New Folder makes one; a playlist or folder made inside a folder goes in it. A playlist's " +
        "or folder's ⋮ menu has Move to Folder…, and a folder's has Rename… and Delete Folder. " +
        "Deleting a folder keeps its playlists: they move up one level.\n\n" +
        "New playlists, folders, and changes go to LuxTunes at the next sync. (Folders need " +
        "LuxTunes 0.9.9 or newer.)",
    "Selecting several songs" to
        "Long-press a song, album, or artist to start ticking, then tick the others you want (the " +
        "box at the top right ticks everything; tap it again to clear). Then add them to the " +
        "queue or a playlist, open Get Info (to edit " +
        "them together), or delete them from the phone.\n\n" +
        "Deleting only removes the file from this phone. LuxTunes decides what's on the phone: " +
        "if the song is still chosen there, the next sync copies it back.",
    "Equalizer and sound" to
        "Settings → Sound has the equalizer (with the same presets as LuxTunes), crossfade " +
        "between songs, playback speed for music, audiobooks, and podcasts, ReplayGain (evens out " +
        "loudness) and mono.\n\n" +
        "The equalizer button at the bottom of Now Playing switches presets quickly. It lights up " +
        "while the equalizer is on.\n\n" +
        "Set EQ… in a song's, album's, artist's, or playlist's ⋮ menu gives those songs their own " +
        "preset (as LuxTunes does). It goes to LuxTunes at the next sync.\n\n" +
        "What happens during phone calls and when another app plays sound (pause, carry on " +
        "afterwards, or ignore other apps) is in Settings → Playback → Calls and Other Apps.",
    "Making it look your way" to
        "Settings → Appearance: choose Dark, Material, or Light, and your own background, accent, and " +
        "text colors. Auto Accent takes the accent from the album art (the song playing, or the " +
        "album or artist on screen); when the art has no color that stands out, your own accent " +
        "is used. Further down: no album " +
        "art, highlighting timed lyrics, and Hide Ratings (no stars in Now Playing).\n\n" +
        "Settings → Tabs & Browsing: choose which tabs show and what a tap does. In the overview, " +
        "long-press a tab at the bottom and drag it where you want it (hold it near an edge to " +
        "scroll the bar). It also has smart playlists at the end of the list, grouping " +
        "compilations, and hiding Featured On.\n\n" +
        "Settings → Playback: Autoplay, and whether Now Playing opens when a song starts.",
    "Sleep timer" to
        "Tap the moon at the bottom of Now Playing (or choose Sleep Timer… in a ⋮ menu) and pick " +
        "how long: 15 minutes to 8 hours. When the time is up, the music fades out and pauses; " +
        "Play carries on from the same spot.\n\n" +
        "While it runs, the moon shows the time left. Tap it to change the time or turn it off.",
    "Headphones and Bluetooth" to
        "Settings → Playback: use headset buttons, start playing when headphones or " +
        "Bluetooth connect, and stop a car from starting music by itself.\n\n" +
        "Connecting starts music only while LuxTunes is running (open, or in the background): " +
        "Android doesn't let apps start because headphones were connected.\n\n" +
        "High Priority Mode sends headset buttons to LuxTunes even when it isn't playing, so " +
        "pressing play picks up where you left off.",
    "Android Auto" to
        "With the phone connected to a car (or Android Auto on the phone), LuxTunes shows on the " +
        "car's screen with four tabs: Playlists, Artists, Albums, and Radio Mix. Pick a song in a " +
        "list and the list plays from there; an artist has Shuffle at the top; the Radio Mix tab " +
        "can start a new mix from the song playing. Search, and \"play …\" by voice, find artists, " +
        "albums, and songs.\n\n" +
        "Android Auto only lists apps from the Play Store unless you allow others: in the Android " +
        "Auto settings on the phone, tap Version several times to turn on developer settings, " +
        "then in its ⋮ menu choose Developer settings and turn on Unknown sources.\n\n" +
        "Only car apps and the phone's own media controls can browse your library this way.",
    "Movies and TV shows" to
        "Turn on the Movies and TV Shows tabs in Settings → Tabs & Browsing. Videos play full screen: tap " +
        "the picture to show or hide the controls.",
    "Updates" to
        "Check for Updates is in the main More menu and in Settings. The app asks before " +
        "going online, downloads the new version from the project's GitHub page, and Android " +
        "asks you to confirm installing it.",
    "LuxTunes on a TV" to
        "There's a separate LuxTunes app for Android TV and Google TV boxes, LuxTunes-TV.apk, on the " +
        "same GitHub page. It plays your library streamed from LuxTunes on your computer, over your " +
        "home network (pair it with TV Streaming in LuxTunes' Preferences → Network). This phone app " +
        "never streams, and the two can be installed side by side.",
    "The phone as a TV remote" to
        "On the TV, turn on Settings → Phone Remote; it shows the TV's address. On the phone, open " +
        "Settings → Connect to TV, enter that address, tap Pair, and type the code the TV shows. " +
        "Both need Android 10 or newer.\n\n" +
        "While connected, the phone shows the TV's library instead of its own: Playlists, Artists, " +
        "Albums, Songs, and Search. Tap a song to play it on the TV; ⋮ adds it to the TV's queue, " +
        "starts a Radio Mix, or goes to its album or artist. The bar at the bottom shows what the " +
        "TV is playing; tap it for Now Playing, with Radio Mix, the same ⋮ choices, and Up Next. " +
        "The phone's notification controls the TV. No music plays on the phone.\n\n" +
        "You can make playlists and add songs to them; they're made in LuxTunes on the computer. " +
        "If you ticked Remember this phone on the TV, the phone can also rename and delete " +
        "playlists and remove songs from them, and it connects again later without a code: tap " +
        "Connect beside the TV (Connect to TV is also in the main More menu).\n\n" +
        "Disconnect, or closing the app, ends the connection. It never reconnects by itself.",
    "Something's not right" to
        "• No music: make sure the sync finished, then use Rescan Device in the main More menu or Settings.\n" +
        "• Plays or ratings didn't reach LuxTunes: open the app once after listening, before syncing.\n" +
        "• No album art: art arrives with the sync; until then, the art inside the song file is used.\n" +
        "• The app can't see the library: Settings → Library & Sync → Change Library Location.\n" +
        "• Took the SD card out and now sync to internal storage: the app switches to the library there by " +
        "itself, and offers the card again if you put it back.\n\n" +
        "Still stuck? Settings → Report a Problem sends the app's logs by e-mail. You see the whole " +
        "report first, with song names, folders, device names, and addresses taken out, and you can " +
        "add what happened. The app keeps its logs on the phone and never sends them by itself.",
)

/** Settings → Help: short guides; tap one to open it. */
@Composable
fun HelpScreen(nav: NavHostController) {
    var open by rememberSaveable { mutableStateOf(-1) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Help")
        HELP.forEachIndexed { i, (title, body) ->
            Column(Modifier.fillMaxWidth().animateContentSize()) {
                Row(
                    Modifier.fillMaxWidth().clickable { open = if (open == i) -1 else i }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, color = Lux.text, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Icon(if (open == i) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Lux.icon)
                }
                if (open == i) {
                    Text(body, color = Lux.dim, fontSize = 16.sp, lineHeight = 22.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
                }
            }
            HorizontalDivider(color = Lux.panel)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---- Licenses ---------------------------------------------------------------------------------

/** The open-source parts the app is built from, with their licenses. */
/** The open-source parts the apps are built from, with their licenses (also on the TV's About page). */
internal val LIBRARIES = listOf(
    "AndroidX: Jetpack Compose, Material 3 and icons, Activity, Core, Lifecycle, Navigation" to "Apache License 2.0",
    "AndroidX Media3 (ExoPlayer, session, extractor, UI)" to "Apache License 2.0",
    "Kotlin standard library and kotlinx.coroutines" to "Apache License 2.0",
    "Coil (image loading), with OkHttp and Okio" to "Apache License 2.0",
    "Guava" to "Apache License 2.0",
    "Genre data: MusicBrainz and Wikidata" to "CC0 (public domain)",
)

@Composable
fun LicensesScreen(nav: NavHostController) {
    var showing by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val text = remember(showing) {
        showing?.let { file ->
            runCatching { context.assets.open("licenses/$file").bufferedReader().use { it.readText() } }.getOrNull()
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(nav, "Open-Source Licenses")
        Heading("LuxTunes Mobile")
        Text(
            "GNU General Public License, version 3 or later. You may share and change it under " +
                "those terms; it comes with no warranty.",
            color = Lux.dim, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp),
        )
        ChoiceRow("Read the GNU GPL 3.0", "The full license text") { showing = "gpl-3.0.txt" }
        HorizontalDivider(color = Lux.panel)
        Heading("Built with")
        for ((name, license) in LIBRARIES) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(name, color = Lux.text, fontSize = 16.sp)
                Text(license, color = Lux.dim, fontSize = 14.sp)
            }
        }
        ChoiceRow("Read the Apache License 2.0", "The full license text") { showing = "apache-2.0.txt" }
        if (text != null) {
            HorizontalDivider(color = Lux.panel)
            Text(
                text, color = Lux.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(16.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
