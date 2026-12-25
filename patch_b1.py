p = "app/src/main/java/com/anyclaw/unifiedmusic/MainActivity.kt"
t = open(p, encoding="utf-8").read()

t = t.replace(
    "import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi",
    "import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi\nimport com.anyclaw.unifiedmusic.data.spotify.SpotifyPlaylist",
    1
)

anchor_st = "var spSearchTracks by remember"
idx_st = t.find(anchor_st)
assert idx_st >= 0, "spSearchTracks not found"
eol = t.find("\n", idx_st)
extra_st = """
    var spPlaylists by remember { mutableStateOf<List<SpotifyPlaylist>>(emptyList()) }
    var selectedSpPlaylist by remember { mutableStateOf<SpotifyPlaylist?>(null) }
    var spPlaylistTracks by remember { mutableStateOf<List<SpotifyTrack>>(emptyList()) }
    var lyricsTrackDialog by remember { mutableStateOf<YandexTrack?>(null) }"""
t = t[:eol] + extra_st + t[eol:]

old_le = "LaunchedEffect(tab, searchSource, query, yandexApi) {"
new_le = """LaunchedEffect(Unit) {
        val dataUri = (context as? android.app.Activity)?.intent?.data
        if (dataUri != null && dataUri.scheme == "unifiedmusic" && dataUri.host == "spotify-callback") {
            runCatching { spApi.exchangeCodeOrRedirect(dataUri.toString()) }
                .onSuccess {
                    spToken = spStore.getAccessToken()
                    Toast.makeText(context, "Spotify подключён!", Toast.LENGTH_SHORT).show()
                }
        }
        if (homeSource == "queue") {
            if (isYandexConnected) {
                homeSource = "wave"
                if (yandexWaveTracks.isEmpty()) loadYandexWave()
            } else {
                homeSource = "yt"
                if (ytExploreTracks.isEmpty()) loadYtExplore()
            }
        }
    }

    """ + old_le
assert old_le in t, "LaunchedEffect not found"
t = t.replace(old_le, new_le, 1)

old_sp_fn = "fun loadSpSaved() {"
sp_pl_fns = """fun loadSpPlaylists() {
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { spApi.fetchUserPlaylists() }
                .onSuccess { spPlaylists = it }
                .onFailure { yandexError = it.message ?: "Ошибка плейлистов Spotify" }
            yandexLoading = false
        }
    }

    fun openSpPlaylist(pl: SpotifyPlaylist) {
        selectedSpPlaylist = pl; spPlaylistTracks = emptyList()
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { spApi.fetchPlaylistTracks(pl.id) }
                .onSuccess { spPlaylistTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка треков плейлиста" }
            yandexLoading = false
        }
    }

    """ + old_sp_fn
assert old_sp_fn in t, "loadSpSaved not found"
t = t.replace(old_sp_fn, sp_pl_fns, 1)

open(p, "w", encoding="utf-8").write(t)
print("Блок Б1 готов!")
