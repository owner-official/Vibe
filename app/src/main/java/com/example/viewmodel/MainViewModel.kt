package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.MusicRepository
import com.example.data.SearchPersonalizer
import com.example.data.SearchSuggestionItem
import com.example.data.SearchTasteProfile
import com.example.data.local.AppCacheManager
import com.example.data.local.LocalPlaylistWithCount
import com.example.data.local.PreferencesRepository
import com.example.data.local.SonoraDatabase
import com.example.data.local.SubscribedArtistEntity
import com.example.data.local.toArtist
import com.example.data.remote.NetworkModule
import com.example.model.AppThemeMode
import com.example.model.Artist
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.EqualizerPreset
import com.example.model.PipedInstanceInfo
import com.example.model.PlaybackState
import com.example.model.RemotePlaylist
import com.example.model.ResolvedVideoStream
import com.example.model.StreamSourceMode
import com.example.model.Track
import com.example.model.TrackSource
import com.example.model.UserPreferences
import com.example.model.VideoQualityPreference
import com.example.model.YouTubeVideoItem
import com.example.player.SonoraPlaybackEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeUiState(
    val selectedGenre: String = "All",
    val isLoading: Boolean = true,
    val trendingTracks: List<Track> = emptyList(),
    val visibleTrendingCount: Int = 10,
    val recommendedTracks: List<Track> = emptyList(),
    val recommendedSeedTitle: String = "",
    val undergroundTracks: List<Track> = emptyList(),
    val curatedPlaylists: List<RemotePlaylist> = emptyList(),
    val errorMessage: String? = null
)

data class TrendsUiState(
    val selectedGenre: String = "All",
    val selectedTime: String = "week",
    val isLoading: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val visibleTrackCount: Int = 10,
    val errorMessage: String? = null
)

enum class SearchFilter(val label: String) {
    ALL("All"),
    TRACKS("Songs"),
    VIDEOS("Videos"),
    ARTISTS("Artists"),
    PLAYLISTS("Playlists")
}

data class SearchUiState(
    val query: String = "",
    val activeFilter: SearchFilter = SearchFilter.ALL,
    val suggestions: List<SearchSuggestionItem> = emptyList(),
    val personalizedArtists: List<String> = emptyList(),
    val personalizedQuickPicks: List<Track> = emptyList(),
    val personalizedTrackIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasSearched: Boolean = false,
    val allFetchedTracks: List<Track> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val currentPage: Int = 1,
    val canLoadMore: Boolean = false,
    val artists: List<Artist> = emptyList(),
    val playlists: List<RemotePlaylist> = emptyList(),
    val videos: List<YouTubeVideoItem> = emptyList(),
    val videosQuery: String = "",
    val musicQuery: String = "",
    val isLoadingVideos: Boolean = false,
    val videoErrorMessage: String? = null,
    val errorMessage: String? = null
)

data class ActiveVideoSession(
    val video: YouTubeVideoItem,
    val startAudioOnly: Boolean = false
)

data class ArtistDetailUiState(
    val isLoading: Boolean = false,
    val artist: Artist? = null,
    val tracks: List<Track> = emptyList(),
    val errorMessage: String? = null
)

data class PlaylistDetailUiState(
    val isLoading: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val isLocalPlaylist: Boolean = false,
    val localPlaylistId: Long? = null,
    val remotePlaylist: RemotePlaylist? = null,
    val isSpecialLibraryType: String? = null, // "LIKED", "HISTORY", "LOCAL_AUDIO", "DOWNLOADS"
    val tracks: List<Track> = emptyList(),
    val errorMessage: String? = null
)

data class SubscriptionsFeedUiState(
    val selectedGroup: String = "All",
    val isLoadingFeed: Boolean = false,
    val latestTracks: List<Track> = emptyList(),
    val discoverArtists: List<Artist> = emptyList()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = SonoraDatabase.getInstance(application)
    val repository = MusicRepository(
        context = application,
        dao = database.sonoraDao(),
        audiusApi = NetworkModule.audiusApi,
        pipedApi = NetworkModule.pipedApi
    )
    private val preferencesRepo = PreferencesRepository(application)
    val playbackEngine = SonoraPlaybackEngine.getInstance(application)

    val preferences: StateFlow<UserPreferences> = preferencesRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    val playbackState: StateFlow<PlaybackState> = playbackEngine.state

    val likedTracks: StateFlow<List<Track>> = repository.likedTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val likedTrackIds: StateFlow<Set<String>> = repository.likedTrackIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val listenHistory: StateFlow<List<Track>> = repository.listenHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val localPlaylists: StateFlow<List<LocalPlaylistWithCount>> = repository.localPlaylists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscribedArtists: StateFlow<List<SubscribedArtistEntity>> = repository.subscribedArtists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscribedArtistIds: StateFlow<Set<String>> = repository.subscribedArtists
        .map { list -> list.map { it.artistId }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val subscriptionGroups: StateFlow<List<String>> = repository.subscriptionGroups
        .map { list -> list.map { it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarkedPlaylists: StateFlow<List<RemotePlaylist>> = repository.bookmarkedPlaylists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarkedPlaylistIds: StateFlow<Set<String>> = repository.bookmarkedPlaylists
        .map { list -> list.map { it.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val localAudioTracks: StateFlow<List<Track>> = repository.localAudioTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val searchHistory: StateFlow<List<String>> = repository.searchHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedTracks: StateFlow<List<Track>> = repository.downloadedTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedTrackIds: StateFlow<Set<String>> = repository.downloadedTrackIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val downloadedTotalBytes: StateFlow<Long> = repository.downloadedTotalBytes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val downloadProgress: StateFlow<Map<String, Float>> = repository.downloadProgress

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    private val _homeState = MutableStateFlow(HomeUiState())
    val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

    private val _trendsState = MutableStateFlow(TrendsUiState())
    val trendsState: StateFlow<TrendsUiState> = _trendsState.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _activeVideo = MutableStateFlow<ActiveVideoSession?>(null)
    val activeVideo: StateFlow<ActiveVideoSession?> = _activeVideo.asStateFlow()

    private val _artistDetailState = MutableStateFlow(ArtistDetailUiState())
    val artistDetailState: StateFlow<ArtistDetailUiState> = _artistDetailState.asStateFlow()

    private val _playlistDetailState = MutableStateFlow(PlaylistDetailUiState())
    val playlistDetailState: StateFlow<PlaylistDetailUiState> = _playlistDetailState.asStateFlow()

    private val _subscriptionsFeedState = MutableStateFlow(SubscriptionsFeedUiState())
    val subscriptionsFeedState: StateFlow<SubscriptionsFeedUiState> = _subscriptionsFeedState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val _instanceTestStatus = MutableStateFlow<String?>(null)
    val instanceTestStatus: StateFlow<String?> = _instanceTestStatus.asStateFlow()

    private val _pipedInstances = MutableStateFlow<List<PipedInstanceInfo>>(emptyList())
    val pipedInstances: StateFlow<List<PipedInstanceInfo>> = _pipedInstances.asStateFlow()

    private val _isLoadingInstances = MutableStateFlow(false)
    val isLoadingInstances: StateFlow<Boolean> = _isLoadingInstances.asStateFlow()

    val activeArtworkUrl: StateFlow<String?> = playbackState
        .map { it.currentTrack?.artworkUrl }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeTrackId: StateFlow<String?> = playbackState
        .map { it.currentTrack?.id }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val isPlayingFlow: StateFlow<Boolean> = playbackState
        .map { it.isPlaying }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val hasActiveTrack: StateFlow<Boolean> = playbackState
        .map { it.currentTrack != null }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private var homeFeedJob: kotlinx.coroutines.Job? = null
    private var trendsFeedJob: kotlinx.coroutines.Job? = null
    private var hasLoadedSettingsData: Boolean = false

    init {
        playbackEngine.onTrackStarted = { track ->
            viewModelScope.launch {
                repository.recordListenHistory(track, preferences.value.pauseListenHistory)
            }
        }
        playbackEngine.streamUrlResolver = { track, attemptStage ->
            val currentPrefs = preferences.value
            repository.resolvePlayableStreamUrl(
                track = track,
                pipedBaseUrl = currentPrefs.pipedInstanceUrl,
                audioQuality = currentPrefs.audioQuality,
                audioFormat = currentPrefs.audioFormat,
                proxyPipedStreams = currentPrefs.proxyPipedStreams,
                attemptStage = attemptStage
            )
        }
        playbackEngine.streamPrefetcher = { nextTrack ->
            val currentPrefs = preferences.value
            repository.prefetchTrackStream(
                track = nextTrack,
                pipedBaseUrl = currentPrefs.pipedInstanceUrl,
                audioQuality = currentPrefs.audioQuality,
                audioFormat = currentPrefs.audioFormat,
                proxyPipedStreams = currentPrefs.proxyPipedStreams,
                isDownloaded = downloadedTrackIds.value.contains(nextTrack.id)
            )
        }
        playbackEngine.videoStreamResolver = { track ->
            val currentPrefs = preferences.value
            repository.resolveVideoStreamForTrack(
                track = track,
                pipedBaseUrl = currentPrefs.pipedInstanceUrl,
                videoQuality = currentPrefs.videoQuality
            )
        }
        playbackEngine.sponsorBlockResolver = { track ->
            repository.fetchSponsorBlockSegments(track)
        }
        playbackEngine.lyricsResolver = { track ->
            repository.fetchTrackLyrics(track)
        }
        playbackEngine.relatedTracksResolver = { track ->
            repository.fetchRelatedRadioTracks(track, preferences.value.pipedInstanceUrl)
        }
        playbackEngine.onStreamFallbackNotice = { notice ->
            _snackbarMessages.tryEmit(notice)
        }

        viewModelScope.launch {
            preferencesRepo.preferencesFlow.collect { prefs ->
                playbackEngine.setPlaybackParameters(prefs.playbackSpeed, prefs.playbackPitch)
                playbackEngine.applyEqualizerPreset(prefs.eqPreset)
                playbackEngine.setAutoplayNext(prefs.autoplayNext)
                playbackEngine.setSponsorBlockEnabled(prefs.sponsorBlockEnabled)
                playbackEngine.setRadioAutoplayEnabled(prefs.radioAutoplayEnabled)
                playbackEngine.setVideoQualityPreference(prefs.videoQuality)
            }
        }

        // Quietly cache cover art locally for any previously downloaded songs missing offline covers
        viewModelScope.launch {
            runCatching { repository.backfillMissingDownloadCovers() }
        }

        viewModelScope.launch {
            repository.listenHistory
                .distinctUntilChangedBy { list -> list.take(3).map { it.id } }
                .collect { history ->
                    if (history.isEmpty()) {
                        _homeState.update { it.copy(recommendedTracks = emptyList(), recommendedSeedTitle = "") }
                    } else {
                        val seedTitle = history.firstOrNull { !it.isLocal }?.title.orEmpty()
                        val recs = repository.fetchHistoryRecommendations(history, likedTracks.value)
                        _homeState.update {
                            it.copy(
                                recommendedTracks = recs,
                                recommendedSeedTitle = seedTitle
                            )
                        }
                    }
                }
        }

        viewModelScope.launch {
            combine(
                repository.listenHistory,
                repository.likedTracks,
                repository.downloadedTracks,
                repository.subscribedArtists
            ) { history, liked, downloaded, subs ->
                val profile = SearchPersonalizer.buildTasteProfile(
                    listenHistory = history,
                    likedTracks = liked,
                    downloadedTracks = downloaded,
                    subscribedArtists = subs,
                    localAudioTracks = localAudioTracks.value,
                    searchHistory = searchHistory.value
                )
                val quickPicks = (liked.take(4) + history.take(6))
                    .distinctBy { it.id }
                    .take(6)
                profile.topFavoriteArtists to quickPicks
            }.collect { (favArtists, quickPicks) ->
                _searchState.update {
                    it.copy(
                        personalizedArtists = favArtists,
                        personalizedQuickPicks = quickPicks
                    )
                }
            }
        }

        // Prioritize Home feed on cold start so low-end phones render content immediately
        // without contending against duplicate Trends/Settings/Artist network calls!
        loadHomeFeed("All")
        viewModelScope.launch {
            kotlinx.coroutines.delay(650L)
            loadDiscoverArtists()
            refreshCacheSize()
        }
    }

    fun ensureTrendsLoaded() {
        val state = _trendsState.value
        if (state.tracks.isEmpty() && !state.isLoading) {
            loadTrendsFeed(state.selectedGenre, state.selectedTime)
        }
    }

    fun ensureSettingsDataLoaded() {
        refreshCacheSize()
        if (!hasLoadedSettingsData && _pipedInstances.value.isEmpty() && !_isLoadingInstances.value) {
            hasLoadedSettingsData = true
            loadPublicPipedInstances()
        }
    }

    // --- Home Feed (Progressive: renders trending tracks immediately without waiting on secondary carousels) ---
    fun loadHomeFeed(genre: String = _homeState.value.selectedGenre) {
        homeFeedJob?.cancel()
        homeFeedJob = viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            _homeState.update { it.copy(selectedGenre = genre, isLoading = true, errorMessage = null) }

            val trendingDeferred = async {
                repository.fetchTrendingTracks(prefs.streamSource, prefs.pipedInstanceUrl, genre, "week")
            }
            val undergroundDeferred = async { repository.fetchUndergroundTracks(prefs.streamSource) }
            val playlistsDeferred = async { repository.fetchTrendingPlaylists(prefs.streamSource, "week") }

            // Emit primary trending tracks immediately as soon as InnerTube responds!
            val trendingResult = trendingDeferred.await()
            val trendingList = trendingResult.getOrDefault(emptyList())
            val errorMsg = if (trendingList.isEmpty() && trendingResult.isFailure) {
                trendingResult.exceptionOrNull()?.localizedMessage
                    ?: "Could not reach streaming source. Check connection or switch instance in Settings."
            } else null

            _homeState.update {
                it.copy(
                    isLoading = false,
                    trendingTracks = trendingList,
                    visibleTrendingCount = 10,
                    errorMessage = errorMsg
                )
            }

            // Seed Trends tab for "All / week" with zero extra network call!
            if (genre == "All" && trendingList.isNotEmpty() && _trendsState.value.tracks.isEmpty() &&
                _trendsState.value.selectedGenre == "All" && _trendsState.value.selectedTime == "week"
            ) {
                _trendsState.update {
                    it.copy(
                        isLoading = false,
                        tracks = trendingList,
                        visibleTrackCount = 10,
                        errorMessage = null
                    )
                }
            }

            val undergroundResult = undergroundDeferred.await()
            val playlistsResult = playlistsDeferred.await()
            _homeState.update {
                it.copy(
                    undergroundTracks = undergroundResult.getOrDefault(it.undergroundTracks),
                    curatedPlaylists = playlistsResult.getOrDefault(it.curatedPlaylists)
                )
            }
        }
    }

    fun loadMoreHomeTracks() {
        _homeState.update { state ->
            state.copy(
                visibleTrendingCount = (state.visibleTrendingCount + 10).coerceAtMost(state.trendingTracks.size)
            )
        }
    }

    // --- Trends Feed ---
    fun loadTrendsFeed(
        genre: String = _trendsState.value.selectedGenre,
        time: String = _trendsState.value.selectedTime
    ) {
        trendsFeedJob?.cancel()
        trendsFeedJob = viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            _trendsState.update {
                it.copy(selectedGenre = genre, selectedTime = time, isLoading = true, errorMessage = null)
            }
            val result = repository.fetchTrendingTracks(prefs.streamSource, prefs.pipedInstanceUrl, genre, time)
            _trendsState.update {
                it.copy(
                    isLoading = false,
                    tracks = result.getOrDefault(emptyList()),
                    visibleTrackCount = 10,
                    errorMessage = result.exceptionOrNull()?.localizedMessage
                )
            }
        }
    }

    fun loadMoreTrendsTracks() {
        _trendsState.update { state ->
            state.copy(
                visibleTrackCount = (state.visibleTrackCount + 10).coerceAtMost(state.tracks.size)
            )
        }
    }

    private var suggestionJob: kotlinx.coroutines.Job? = null
    private var searchJob: kotlinx.coroutines.Job? = null

    private fun currentTasteProfile(): SearchTasteProfile {
        return SearchPersonalizer.buildTasteProfile(
            listenHistory = listenHistory.value,
            likedTracks = likedTracks.value,
            downloadedTracks = downloadedTracks.value,
            subscribedArtists = subscribedArtists.value,
            localAudioTracks = localAudioTracks.value,
            searchHistory = searchHistory.value
        )
    }

    // --- Personalized Relevance-First Search + Instant Live Suggestions ---
    fun onSearchQueryChanged(query: String) {
        val trimmed = query.trim()
        val isVideoMode = _searchState.value.activeFilter == SearchFilter.VIDEOS
        val profile = currentTasteProfile()
        val instantLocal = if (trimmed.length >= 2 && !isVideoMode) {
            SearchPersonalizer.buildInstantLocalSuggestions(trimmed, profile)
        } else {
            emptyList()
        }

        _searchState.update {
            it.copy(
                query = query,
                hasSearched = false,
                suggestions = instantLocal
            )
        }
        suggestionJob?.cancel()
        if (trimmed.length >= 2) {
            suggestionJob = viewModelScope.launch {
                kotlinx.coroutines.delay(180L)
                val hits = if (_searchState.value.activeFilter == SearchFilter.VIDEOS) {
                    repository.fetchGeneralYouTubeSuggestions(trimmed)
                } else {
                    repository.fetchSearchSuggestions(trimmed, currentTasteProfile())
                }
                _searchState.update { cur ->
                    if (cur.query.trim() == trimmed && !cur.hasSearched) {
                        cur.copy(suggestions = hits)
                    } else cur
                }
            }
        }
    }

    private var videoSearchJob: kotlinx.coroutines.Job? = null

    fun openYouTubeVideo(video: YouTubeVideoItem, startAudioOnly: Boolean = false) {
        playbackEngine.pause()
        _activeVideo.value = ActiveVideoSession(video = video, startAudioOnly = startAudioOnly)
    }

    fun closeYouTubeVideo() {
        _activeVideo.value = null
    }

    fun playYouTubeVideoInBackgroundAudio(
        video: YouTubeVideoItem,
        relatedVideos: List<YouTubeVideoItem> = _searchState.value.videos,
        resumePositionMs: Long = 0L
    ) {
        _activeVideo.value = null
        val targetTrack = video.toAudioTrack()
        val audioQueue = buildList {
            add(targetTrack)
            relatedVideos.forEach { rel ->
                if (rel.videoId != video.videoId) add(rel.toAudioTrack())
            }
        }
        playbackEngine.playQueue(
            tracks = audioQueue,
            startIndex = 0,
            sourceLabel = "YouTube Audio",
            shuffle = false
        )
        if (resumePositionMs > 1_500L) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(900L)
                if (playbackEngine.state.value.currentTrack?.id == targetTrack.id) {
                    playbackEngine.seekTo(resumePositionMs)
                }
            }
        }
        _snackbarMessages.tryEmit("Playing audio only: ${video.title}")
    }

    fun playYouTubeVideoList(
        videos: List<YouTubeVideoItem>,
        startIndex: Int,
        sourceLabel: String = "Videos",
        startInVideoMode: Boolean = true
    ) {
        if (videos.isEmpty()) return
        _activeVideo.value = null
        val tracks = videos.map { it.toAudioTrack() }
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        if (startInVideoMode) {
            playbackEngine.playVideoQueue(
                tracks = tracks,
                startIndex = safeIdx,
                sourceLabel = sourceLabel
            )
        } else {
            playbackEngine.playQueue(
                tracks = tracks,
                startIndex = safeIdx,
                sourceLabel = sourceLabel,
                shuffle = false,
                startInVideoMode = false
            )
        }
    }

    fun setVideoMode(enabled: Boolean) {
        playbackEngine.setVideoMode(enabled)
    }

    fun selectVideoQuality(index: Int) {
        playbackEngine.selectVideoQuality(index)
    }

    suspend fun resolveYouTubeVideoStream(videoId: String): ResolvedVideoStream? {
        val currentPrefs = preferences.value
        return repository.resolveYouTubeVideoStream(
            videoId = videoId,
            pipedBaseUrl = currentPrefs.pipedInstanceUrl,
            videoQuality = currentPrefs.videoQuality
        )
    }

    fun onSearchFilterSelected(filter: SearchFilter) {
        val prev = _searchState.value
        _searchState.update { it.copy(activeFilter = filter) }
        val clean = prev.query.trim()
        if (prev.hasSearched && clean.isNotBlank()) {
            if (filter == SearchFilter.VIDEOS) {
                if (prev.videosQuery != clean && !prev.isLoadingVideos) {
                    fetchYouTubeVideosForQuery(clean)
                }
            } else if (prev.musicQuery != clean && !prev.isLoading) {
                executeSearch(clean, filter)
            }
        }
    }

    private fun fetchYouTubeVideosForQuery(clean: String) {
        videoSearchJob?.cancel()
        videoSearchJob = viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            _searchState.update {
                it.copy(
                    isLoadingVideos = true,
                    videoErrorMessage = null
                )
            }
            val result = repository.searchYouTubeVideos(clean, prefs.pipedInstanceUrl)
            val list = result.getOrDefault(emptyList())
            val err = if (list.isEmpty()) {
                result.exceptionOrNull()?.localizedMessage ?: "No YouTube videos found for \"$clean\"."
            } else null
            _searchState.update {
                if (it.query.trim() == clean) {
                    it.copy(
                        isLoadingVideos = false,
                        videos = list,
                        videosQuery = clean,
                        videoErrorMessage = err
                    )
                } else it
            }
        }
    }

    fun executeSearch(
        query: String = _searchState.value.query,
        filter: SearchFilter = _searchState.value.activeFilter
    ) {
        val clean = query.trim()
        if (clean.isBlank()) return
        suggestionJob?.cancel()
        searchJob?.cancel()
        videoSearchJob?.cancel()

        // Dedicated YouTube Video-only search path when Videos section is selected
        if (filter == SearchFilter.VIDEOS) {
            searchJob = viewModelScope.launch {
                val prefs = preferencesRepo.preferencesFlow.first()
                repository.saveSearchQuery(clean, prefs.pauseSearchHistory)
                _searchState.update {
                    it.copy(
                        query = clean,
                        activeFilter = SearchFilter.VIDEOS,
                        suggestions = emptyList(),
                        isLoading = false,
                        isLoadingVideos = true,
                        hasSearched = true,
                        errorMessage = null,
                        videoErrorMessage = null
                    )
                }
                val result = repository.searchYouTubeVideos(clean, prefs.pipedInstanceUrl)
                val list = result.getOrDefault(emptyList())
                val err = if (list.isEmpty()) {
                    result.exceptionOrNull()?.localizedMessage ?: "No YouTube videos found for \"$clean\"."
                } else null
                _searchState.update {
                    it.copy(
                        isLoadingVideos = false,
                        videos = list,
                        videosQuery = clean,
                        videoErrorMessage = err
                    )
                }
            }
            return
        }

        searchJob = viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            val tasteProfile = currentTasteProfile()
            repository.saveSearchQuery(clean, prefs.pauseSearchHistory)
            _searchState.update {
                it.copy(
                    query = clean,
                    activeFilter = filter,
                    suggestions = emptyList(),
                    isLoading = true,
                    isLoadingMore = false,
                    hasSearched = true,
                    currentPage = 1,
                    canLoadMore = false,
                    errorMessage = null,
                    videoErrorMessage = null
                )
            }
            val tracksDeferred = async { repository.searchTracksPage(clean, page = 1, tasteProfile = tasteProfile) }
            val artistsDeferred = async {
                repository.searchArtists(clean, prefs.streamSource, prefs.pipedInstanceUrl, tasteProfile = tasteProfile)
            }
            val playlistsDeferred = async {
                repository.searchPlaylists(clean, prefs.streamSource, prefs.pipedInstanceUrl, tasteProfile = tasteProfile)
            }

            val tracksRes = tracksDeferred.await()
            val artistsRes = artistsDeferred.await()
            val playlistsRes = playlistsDeferred.await()

            val rankedTracksResult = tracksRes.getOrNull()
            val allTracks = rankedTracksResult?.tracks.orEmpty()
            val personalizedIds = rankedTracksResult?.personalizedTrackIds.orEmpty()
            val firstBatch = allTracks.take(10)
            val artists = artistsRes.getOrDefault(emptyList())
            val playlists = playlistsRes.getOrDefault(emptyList())

            val err = if (allTracks.isEmpty() && artists.isEmpty() && playlists.isEmpty()) {
                tracksRes.exceptionOrNull()?.localizedMessage
            } else null

            _searchState.update {
                it.copy(
                    isLoading = false,
                    musicQuery = clean,
                    allFetchedTracks = allTracks,
                    tracks = firstBatch,
                    personalizedTrackIds = personalizedIds,
                    currentPage = 1,
                    canLoadMore = allTracks.size > firstBatch.size || firstBatch.size >= 8,
                    artists = artists,
                    playlists = playlists,
                    errorMessage = err
                )
            }
        }
    }

    fun loadMoreSearchTracks() {
        val cur = _searchState.value
        if (cur.isLoading || cur.isLoadingMore || cur.query.isBlank()) return

        // If buffered tracks already have more items, reveal the next batch of 10 immediately!
        if (cur.allFetchedTracks.size > cur.tracks.size) {
            val nextVisible = cur.allFetchedTracks.take(cur.tracks.size + 10)
            _searchState.update {
                it.copy(
                    tracks = nextVisible,
                    canLoadMore = cur.allFetchedTracks.size > nextVisible.size || cur.currentPage < 4
                )
            }
            return
        }

        if (cur.currentPage >= 4) {
            _searchState.update { it.copy(canLoadMore = false) }
            return
        }

        viewModelScope.launch {
            val nextPage = cur.currentPage + 1
            val tasteProfile = currentTasteProfile()
            _searchState.update { it.copy(isLoadingMore = true) }
            val nextRanked = repository.searchTracksPage(cur.query, page = nextPage, tasteProfile = tasteProfile).getOrNull()
            val nextBatch = nextRanked?.tracks.orEmpty()
            val existingIds = cur.allFetchedTracks.map { it.id }.toSet()
            val existingKeys = cur.allFetchedTracks.map { "${it.title.lowercase().trim()}|${it.artistName.lowercase().trim()}" }.toSet()
            val freshUnique = nextBatch.filter { t ->
                t.id !in existingIds &&
                    "${t.title.lowercase().trim()}|${t.artistName.lowercase().trim()}" !in existingKeys
            }
            val updatedAll = cur.allFetchedTracks + freshUnique
            val updatedVisible = updatedAll.take(cur.tracks.size + 10)
            val updatedPersonalized = cur.personalizedTrackIds + nextRanked?.personalizedTrackIds.orEmpty()
            _searchState.update {
                it.copy(
                    isLoadingMore = false,
                    allFetchedTracks = updatedAll,
                    tracks = updatedVisible,
                    personalizedTrackIds = updatedPersonalized,
                    currentPage = nextPage,
                    canLoadMore = freshUnique.isNotEmpty() && (updatedAll.size > updatedVisible.size || nextPage < 4)
                )
            }
        }
    }

    fun deleteSearchHistoryItem(query: String) {
        viewModelScope.launch { repository.deleteSearchQuery(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            repository.clearSearchHistory()
            _snackbarMessages.tryEmit("Search history cleared")
        }
    }

    // --- Subscriptions & Groups ---
    fun selectSubscriptionGroup(groupName: String) {
        _subscriptionsFeedState.update { it.copy(selectedGroup = groupName) }
        refreshSubscriptionsFeed()
    }

    fun refreshSubscriptionsFeed() {
        viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            val selectedGroup = _subscriptionsFeedState.value.selectedGroup
            val subs = subscribedArtists.value.let { all ->
                if (selectedGroup == "All") all else all.filter { it.groupName == selectedGroup }
            }
            if (subs.isEmpty()) {
                _subscriptionsFeedState.update { it.copy(isLoadingFeed = false, latestTracks = emptyList()) }
                return@launch
            }
            _subscriptionsFeedState.update { it.copy(isLoadingFeed = true) }
            val fetched = subs.take(8).map { sub ->
                async {
                    val artist = sub.toArtist()
                    repository.fetchArtistDetail(artist.id, artist.source, prefs.pipedInstanceUrl)
                        .getOrNull()?.second?.take(5).orEmpty()
                }
            }.awaitAll().flatten().distinctBy { it.id }

            _subscriptionsFeedState.update {
                it.copy(isLoadingFeed = false, latestTracks = fetched)
            }
        }
    }

    private fun loadDiscoverArtists() {
        viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            val res = repository.searchArtists("top music artists", prefs.streamSource, prefs.pipedInstanceUrl)
            _subscriptionsFeedState.update {
                it.copy(discoverArtists = res.getOrDefault(emptyList()).take(12))
            }
        }
    }

    fun loadPublicPipedInstances() {
        viewModelScope.launch {
            _isLoadingInstances.value = true
            val res = repository.fetchPublicPipedInstances()
            _pipedInstances.value = res.getOrDefault(emptyList()).take(15)
            _isLoadingInstances.value = false
        }
    }

    fun toggleSubscribe(artist: Artist) {
        viewModelScope.launch {
            val isSub = subscribedArtistIds.value.contains(artist.id)
            repository.toggleSubscribe(artist, isSub)
            _snackbarMessages.tryEmit(
                if (isSub) "Unsubscribed from ${artist.name}" else "Subscribed to ${artist.name}"
            )
            refreshSubscriptionsFeed()
        }
    }

    fun assignArtistToGroup(artistId: String, groupName: String) {
        viewModelScope.launch {
            repository.assignArtistToGroup(artistId, groupName)
            _snackbarMessages.tryEmit(
                if (groupName.isBlank()) "Removed from group" else "Added to group \"$groupName\""
            )
        }
    }

    fun createSubscriptionGroup(name: String) {
        viewModelScope.launch {
            repository.createSubscriptionGroup(name)
            _snackbarMessages.tryEmit("Created group \"$name\"")
        }
    }

    fun deleteSubscriptionGroup(name: String) {
        viewModelScope.launch {
            repository.deleteSubscriptionGroup(name)
            if (_subscriptionsFeedState.value.selectedGroup == name) {
                _subscriptionsFeedState.update { it.copy(selectedGroup = "All") }
            }
            _snackbarMessages.tryEmit("Deleted group \"$name\"")
        }
    }

    // --- Artist Detail ---
    fun openArtist(artistId: String, source: TrackSource = TrackSource.AUDIUS, fallbackName: String = "") {
        if (artistId.isBlank() || artistId == "local_artist") {
            _snackbarMessages.tryEmit("Local tracks do not have an online artist profile")
            return
        }
        viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            _artistDetailState.value = ArtistDetailUiState(
                isLoading = true,
                artist = if (fallbackName.isNotBlank()) Artist(id = artistId, name = fallbackName, source = source) else null
            )
            val res = repository.fetchArtistDetail(artistId, source, prefs.pipedInstanceUrl, fallbackName)
            res.onSuccess { (artist, tracks) ->
                _artistDetailState.value = ArtistDetailUiState(
                    isLoading = false,
                    artist = artist,
                    tracks = tracks
                )
            }.onFailure { err ->
                _artistDetailState.update {
                    it.copy(isLoading = false, errorMessage = err.localizedMessage ?: "Could not load artist")
                }
            }
        }
    }

    // --- Playlist Detail (Remote, Local, or Special Library collections) ---
    fun openRemotePlaylist(playlist: RemotePlaylist) {
        viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            _playlistDetailState.value = PlaylistDetailUiState(
                isLoading = true,
                title = playlist.name,
                subtitle = "By ${playlist.creatorName}",
                artworkUrl = playlist.artworkUrl,
                remotePlaylist = playlist
            )
            val res = repository.fetchRemotePlaylistTracks(playlist.id, playlist.source, prefs.pipedInstanceUrl)
            res.onSuccess { tracks ->
                _playlistDetailState.update { it.copy(isLoading = false, tracks = tracks) }
            }.onFailure { err ->
                _playlistDetailState.update {
                    it.copy(isLoading = false, errorMessage = err.localizedMessage ?: "Failed to load playlist")
                }
            }
        }
    }

    fun openLocalPlaylist(playlist: LocalPlaylistWithCount) {
        _playlistDetailState.value = PlaylistDetailUiState(
            isLoading = false,
            title = playlist.name,
            subtitle = "${playlist.trackCount} tracks · Local playlist",
            artworkUrl = playlist.coverUrl,
            isLocalPlaylist = true,
            localPlaylistId = playlist.id
        )
    }

    fun openSpecialLibraryCollection(type: String) {
        val (title, subtitle) = when (type) {
            "LIKED" -> "Liked Tracks" to "Your favorite songs"
            "HISTORY" -> "Listen History" to "Recently played tracks"
            "LOCAL_AUDIO" -> "Local Audio" to "Imported device files"
            "DOWNLOADS" -> "Offline Downloads" to "Saved on device for offline listening"
            else -> "Library" to ""
        }
        _playlistDetailState.value = PlaylistDetailUiState(
            isLoading = false,
            title = title,
            subtitle = subtitle,
            isSpecialLibraryType = type
        )
    }

    fun observeTracksForLocalPlaylist(playlistId: Long): StateFlow<List<Track>> {
        return repository.observeLocalPlaylistTracks(playlistId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    }

    // --- Library Mutations ---
    fun toggleLikeTrack(track: Track) {
        viewModelScope.launch {
            val isLiked = likedTrackIds.value.contains(track.id)
            repository.toggleLike(track, isLiked)
            _snackbarMessages.tryEmit(if (isLiked) "Removed from Liked Tracks" else "Saved to Liked Tracks")
        }
    }

    fun createLocalPlaylist(name: String, description: String = "", initialTrack: Track? = null) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val id = repository.createPlaylist(name, description)
            if (initialTrack != null) {
                repository.addTrackToPlaylist(id, initialTrack)
                _snackbarMessages.tryEmit("Added to new playlist \"$name\"")
            } else {
                _snackbarMessages.tryEmit("Created playlist \"$name\"")
            }
        }
    }

    fun renameLocalPlaylist(playlistId: Long, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            repository.renamePlaylist(playlistId, newName)
            _playlistDetailState.update {
                if (it.localPlaylistId == playlistId) it.copy(title = newName) else it
            }
            _snackbarMessages.tryEmit("Renamed playlist to \"$newName\"")
        }
    }

    fun deleteLocalPlaylist(playlistId: Long) {
        viewModelScope.launch {
            repository.deletePlaylist(playlistId)
            _snackbarMessages.tryEmit("Playlist deleted")
        }
    }

    fun addTrackToLocalPlaylist(playlistId: Long, playlistName: String, track: Track) {
        viewModelScope.launch {
            repository.addTrackToPlaylist(playlistId, track)
            playbackEngine.appendTrackIfPlayingSource(playlistName, track)
            _snackbarMessages.tryEmit("Added to \"$playlistName\"")
        }
    }

    fun removeTrackFromLocalPlaylist(playlistId: Long, trackId: String) {
        viewModelScope.launch {
            repository.removeTrackFromPlaylist(playlistId, trackId)
            _snackbarMessages.tryEmit("Removed from playlist")
        }
    }

    fun toggleBookmarkPlaylist(playlist: RemotePlaylist) {
        viewModelScope.launch {
            val isSaved = bookmarkedPlaylistIds.value.contains(playlist.id)
            repository.toggleBookmarkPlaylist(playlist, isSaved)
            _snackbarMessages.tryEmit(if (isSaved) "Removed bookmark" else "Playlist bookmarked")
        }
    }

    fun importLocalAudioFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val count = repository.importLocalAudioUris(uris)
            _snackbarMessages.tryEmit("Imported $count local audio ${if (count == 1) "file" else "files"}")
        }
    }

    fun removeLocalAudioTrack(streamUrl: String) {
        viewModelScope.launch {
            repository.removeLocalAudioTrack(streamUrl)
            _snackbarMessages.tryEmit("Removed local track")
        }
    }

    fun clearListenHistory() {
        viewModelScope.launch {
            repository.clearListenHistory()
            _snackbarMessages.tryEmit("Listen history cleared")
        }
    }

    fun removeHistoryTrack(trackId: String) {
        viewModelScope.launch {
            repository.removeHistoryTrack(trackId)
            _snackbarMessages.tryEmit("Removed from listen history")
        }
    }

    // --- Offline Downloads (Play Policy Compliant App-Private Storage) ---
    fun downloadTrack(track: Track) {
        if (track.isLocal) {
            _snackbarMessages.tryEmit("Already stored offline on device")
            return
        }
        if (downloadedTrackIds.value.contains(track.id)) {
            _snackbarMessages.tryEmit("\"${track.title}\" is already downloaded")
            return
        }
        if (downloadProgress.value.containsKey(track.id)) {
            _snackbarMessages.tryEmit("Already downloading \"${track.title}\"")
            return
        }
        viewModelScope.launch {
            _snackbarMessages.tryEmit("Downloading \"${track.title}\" for offline…")
            val prefs = preferences.value
            val result = repository.downloadTrackForOffline(
                track = track,
                pipedBaseUrl = prefs.pipedInstanceUrl,
                audioQuality = prefs.audioQuality,
                audioFormat = prefs.audioFormat,
                proxyPipedStreams = prefs.proxyPipedStreams
            )
            result.onSuccess {
                _snackbarMessages.tryEmit("Saved \"${track.title}\" for offline playback")
                refreshCacheSize()
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Download failed: ${err.localizedMessage ?: "Try again"}")
            }
        }
    }

    fun removeDownload(track: Track) {
        viewModelScope.launch {
            repository.removeDownloadedTrack(track.id)
            _snackbarMessages.tryEmit("Removed \"${track.title}\" from offline downloads")
            refreshCacheSize()
        }
    }

    // --- App Cache Management ---
    fun refreshCacheSize() {
        viewModelScope.launch {
            val size = withContext(Dispatchers.IO) {
                AppCacheManager.calculateDiskCacheBytes(getApplication())
            }
            _cacheSizeBytes.value = size
        }
    }

    fun clearAppCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AppCacheManager.clearAllCaches(getApplication())
            }
            _cacheSizeBytes.value = 0L
            _snackbarMessages.tryEmit("App cache cleared (offline downloads kept)")
        }
    }

    // --- Playback Actions ---
    fun playTrackList(tracks: List<Track>, index: Int, sourceLabel: String, shuffle: Boolean = false) {
        playbackEngine.playQueue(tracks, index, sourceLabel, shuffle)
    }

    fun playNext(track: Track) {
        playbackEngine.playNext(track)
        _snackbarMessages.tryEmit("Playing \"${track.title}\" next")
    }

    fun addToQueue(track: Track) {
        playbackEngine.addToQueue(track)
        _snackbarMessages.tryEmit("Added \"${track.title}\" to queue")
    }

    fun startTrackRadio(track: Track) {
        playbackEngine.startRadioFromTrack(track)
        _snackbarMessages.tryEmit("Starting radio based on \"${track.title}\"")
    }

    // --- Settings Actions ---
    fun setThemeMode(mode: AppThemeMode) { viewModelScope.launch { preferencesRepo.setThemeMode(mode) } }
    fun setAmoledBlack(enabled: Boolean) { viewModelScope.launch { preferencesRepo.setAmoledBlack(enabled) } }
    fun setDynamicColor(enabled: Boolean) { viewModelScope.launch { preferencesRepo.setDynamicColor(enabled) } }
    fun setCoverAdaptiveTheme(enabled: Boolean) { viewModelScope.launch { preferencesRepo.setCoverAdaptiveTheme(enabled) } }
    fun setStreamSource(mode: StreamSourceMode) {
        viewModelScope.launch {
            preferencesRepo.setStreamSource(mode)
            loadHomeFeed(_homeState.value.selectedGenre)
            loadTrendsFeed(_trendsState.value.selectedGenre, _trendsState.value.selectedTime)
        }
    }

    fun setAudioQuality(quality: AudioQualityPreference) {
        viewModelScope.launch {
            preferencesRepo.setAudioQuality(quality)
            _snackbarMessages.tryEmit("Audio quality: ${quality.label}")
        }
    }

    fun setVideoQuality(quality: VideoQualityPreference) {
        viewModelScope.launch {
            preferencesRepo.setVideoQuality(quality)
            playbackEngine.setVideoQualityPreference(quality)
            _snackbarMessages.tryEmit("Video quality: ${quality.label}")
        }
    }

    fun setAudioFormat(format: AudioFormatPreference) {
        viewModelScope.launch {
            preferencesRepo.setAudioFormat(format)
            _snackbarMessages.tryEmit("Audio format: ${format.label}")
        }
    }

    fun setProxyPipedStreams(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setProxyPipedStreams(enabled) }
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setSponsorBlockEnabled(enabled) }
    }

    fun setRadioAutoplayEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setRadioAutoplayEnabled(enabled) }
    }

    fun setPipedInstanceUrl(url: String) {
        viewModelScope.launch {
            preferencesRepo.setPipedInstanceUrl(url)
            _snackbarMessages.tryEmit("Saved Piped instance URL")
        }
    }

    fun testPipedInstance(url: String) {
        viewModelScope.launch {
            _instanceTestStatus.value = "Testing connection…"
            val res = repository.testPipedInstance(url)
            _instanceTestStatus.value = res.fold(
                onSuccess = { count -> "Connected! Instance returned $count trending streams." },
                onFailure = { err -> "Unreachable: ${err.localizedMessage ?: "Connection failed"}" }
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        playbackEngine.setPlaybackParameters(speed, playbackState.value.playbackPitch)
        viewModelScope.launch { preferencesRepo.setPlaybackSpeed(speed) }
    }

    fun setPlaybackPitch(pitch: Float) {
        playbackEngine.setPlaybackParameters(playbackState.value.playbackSpeed, pitch)
        viewModelScope.launch { preferencesRepo.setPlaybackPitch(pitch) }
    }

    fun setEqPreset(preset: EqualizerPreset) {
        playbackEngine.applyEqualizerPreset(preset)
        viewModelScope.launch { preferencesRepo.setEqPreset(preset) }
    }

    fun setPauseListenHistory(paused: Boolean) { viewModelScope.launch { preferencesRepo.setPauseListenHistory(paused) } }
    fun setPauseSearchHistory(paused: Boolean) { viewModelScope.launch { preferencesRepo.setPauseSearchHistory(paused) } }
    fun setAutoplayNext(enabled: Boolean) { viewModelScope.launch { preferencesRepo.setAutoplayNext(enabled) } }
    fun setOwnerProfile(name: String, tagline: String) {
        viewModelScope.launch {
            preferencesRepo.setOwnerProfile(name, tagline)
            _snackbarMessages.tryEmit("Owner profile updated")
        }
    }
}
