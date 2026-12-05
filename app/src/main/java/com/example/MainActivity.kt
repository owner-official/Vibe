package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.StreamSourceMode
import com.example.model.Track
import com.example.ui.components.AddToPlaylistBottomSheet
import com.example.ui.components.TextInputDialog
import com.example.ui.components.TrackOptionsBottomSheet
import com.example.ui.player.FullPlayerOverlay
import com.example.ui.player.MiniPlayerBar
import com.example.ui.screens.ArtistDetailScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SubscriptionsScreen
import com.example.ui.screens.TrendsScreen
import com.example.ui.theme.SonoraTheme
import com.example.viewmodel.MainViewModel

private enum class MainTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    TRENDS(R.string.nav_trends, Icons.Filled.Whatshot, Icons.Outlined.Whatshot),
    SUBSCRIPTIONS(R.string.nav_subscriptions, Icons.Filled.Subscriptions, Icons.Outlined.Subscriptions),
    LIBRARY(R.string.nav_library, Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic)
}

private sealed interface AppScreen {
    data object RootTabs : AppScreen
    data object Search : AppScreen
    data object Settings : AppScreen
    data object ArtistDetail : AppScreen
    data object PlaylistDetail : AppScreen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()

            SonoraTheme(
                themeMode = prefs.themeMode,
                amoledBlack = prefs.amoledBlack,
                dynamicColor = prefs.dynamicColor
            ) {
                SonoraAppRoot(viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SonoraAppRoot(viewModel: MainViewModel) {
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val trendsState by viewModel.trendsState.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val artistDetailState by viewModel.artistDetailState.collectAsStateWithLifecycle()
    val playlistDetailState by viewModel.playlistDetailState.collectAsStateWithLifecycle()
    val subscriptionsFeedState by viewModel.subscriptionsFeedState.collectAsStateWithLifecycle()
    val likedTracks by viewModel.likedTracks.collectAsStateWithLifecycle()
    val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
    val listenHistory by viewModel.listenHistory.collectAsStateWithLifecycle()
    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    val subscribedArtists by viewModel.subscribedArtists.collectAsStateWithLifecycle()
    val subscribedArtistIds by viewModel.subscribedArtistIds.collectAsStateWithLifecycle()
    val subscriptionGroups by viewModel.subscriptionGroups.collectAsStateWithLifecycle()
    val bookmarkedPlaylists by viewModel.bookmarkedPlaylists.collectAsStateWithLifecycle()
    val bookmarkedPlaylistIds by viewModel.bookmarkedPlaylistIds.collectAsStateWithLifecycle()
    val localAudioTracks by viewModel.localAudioTracks.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val instanceTestStatus by viewModel.instanceTestStatus.collectAsStateWithLifecycle()
    val pipedInstances by viewModel.pipedInstances.collectAsStateWithLifecycle()
    val isLoadingInstances by viewModel.isLoadingInstances.collectAsStateWithLifecycle()

    var activeTab by remember { mutableStateOf(MainTab.HOME) }
    val backStack = remember { mutableStateListOf<AppScreen>(AppScreen.RootTabs) }
    val currentScreen = backStack.lastOrNull() ?: AppScreen.RootTabs

    var isFullPlayerExpanded by remember { mutableStateOf(false) }
    var optionsTrack by remember { mutableStateOf<Track?>(null) }
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }
    var createPlaylistWithTrack by remember { mutableStateOf<Track?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Request POST_NOTIFICATIONS gracefully on Android 13+ so background media controls appear
    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* playback works regardless of grant */ }
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Zero-permission SAF Audio File Picker (Google Play Policy Compliant!)
    val localAudioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importLocalAudioFiles(uris)
        }
    }

    fun pushScreen(screen: AppScreen) {
        if (backStack.lastOrNull() != screen) {
            backStack.add(screen)
        }
    }

    fun popScreen() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    fun shareTrack(track: Track) {
        val shareText = "Listening to \"${track.title}\" by ${track.artistName} on Sonora"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "Share track")) }
    }

    val openArtistFromTrack: (Track) -> Unit = { track ->
        viewModel.openArtist(track.artistId, track.source, track.artistName)
        pushScreen(AppScreen.ArtistDetail)
    }

    val hasMiniPlayer = playbackState.currentTrack != null
    val listBottomPadding = PaddingValues(bottom = if (hasMiniPlayer) 96.dp else 24.dp)

    val primaryGlow = MaterialTheme.colorScheme.primary
    val secondaryGlow = MaterialTheme.colorScheme.secondary

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryGlow.copy(alpha = 0.12f), Color.Transparent),
                        center = Offset(size.width * 0.15f, size.height * 0.05f),
                        radius = size.width * 0.85f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(secondaryGlow.copy(alpha = 0.08f), Color.Transparent),
                        center = Offset(size.width * 0.90f, size.height * 0.12f),
                        radius = size.width * 0.70f
                    )
                )
            }
    ) {
        val useNavRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail && currentScreen == AppScreen.RootTabs) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Spacer(Modifier.weight(0.2f))
                    MainTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                activeTab = tab
                                if (tab == MainTab.SUBSCRIPTIONS) viewModel.refreshSubscriptionsFeed()
                            },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = stringResource(tab.labelRes)
                                )
                            },
                            label = { Text(stringResource(tab.labelRes)) },
                            modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    if (currentScreen == AppScreen.RootTabs) {
                        TopAppBar(
                            windowInsets = WindowInsets.statusBars,
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = Color.Transparent
                            ),
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    colors = listOf(
                                                        MaterialTheme.colorScheme.primary,
                                                        MaterialTheme.colorScheme.tertiary
                                                    )
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.GraphicEq,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        onClick = { pushScreen(AppScreen.Settings) },
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                                        shape = RoundedCornerShape(9.dp),
                                        modifier = Modifier.border(
                                            0.8.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f),
                                            RoundedCornerShape(9.dp)
                                        )
                                    ) {
                                        val sourceTag = when (prefs.streamSource) {
                                            StreamSourceMode.SAAVN_HD -> "SAAVN"
                                            StreamSourceMode.AUDIUS -> "AUDIUS"
                                            StreamSourceMode.LIBRETUBE_LOCAL -> "LOCAL"
                                            StreamSourceMode.PIPED -> "PIPED"
                                        }
                                        Text(
                                            text = "$sourceTag · ${prefs.audioQuality.badge}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { pushScreen(AppScreen.Search) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("top_search_button")
                                ) {
                                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.action_search))
                                }
                                IconButton(
                                    onClick = { pushScreen(AppScreen.Settings) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("top_settings_button")
                                ) {
                                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.action_settings))
                                }
                            }
                        )
                    }
                },
                bottomBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (hasMiniPlayer) {
                            MiniPlayerBar(
                                playbackState = playbackState,
                                onExpand = { isFullPlayerExpanded = true },
                                onTogglePlayPause = { viewModel.playbackEngine.togglePlayPause() },
                                onSkipNext = { viewModel.playbackEngine.skipNext() },
                                onClose = { viewModel.playbackEngine.stopAndClear() }
                            )
                        }
                        if (!useNavRail && currentScreen == AppScreen.RootTabs) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                windowInsets = WindowInsets.navigationBars
                            ) {
                                MainTab.entries.forEach { tab ->
                                    val selected = activeTab == tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            activeTab = tab
                                            if (tab == MainTab.SUBSCRIPTIONS) viewModel.refreshSubscriptionsFeed()
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        modifier = Modifier.testTag("nav_bar_${tab.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (currentScreen) {
                        AppScreen.RootTabs -> {
                            when (activeTab) {
                                MainTab.HOME -> HomeScreen(
                                    state = homeState,
                                    listenHistory = listenHistory,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    likedTrackIds = likedTrackIds,
                                    activeQuality = prefs.audioQuality,
                                    onSelectGenre = viewModel::loadHomeFeed,
                                    onRetry = { viewModel.loadHomeFeed(homeState.selectedGenre) },
                                    onPlayTrackList = viewModel::playTrackList,
                                    onTrackMoreClick = { optionsTrack = it },
                                    onOpenRemotePlaylist = { pl ->
                                        viewModel.openRemotePlaylist(pl)
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onOpenTrendsTab = { activeTab = MainTab.TRENDS },
                                    onOpenHistory = {
                                        viewModel.openSpecialLibraryCollection("HISTORY")
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onOpenSettings = { pushScreen(AppScreen.Settings) },
                                    onImportLocalAudio = { localAudioPicker.launch(arrayOf("audio/*")) },
                                    bottomContentPadding = listBottomPadding
                                )

                                MainTab.TRENDS -> TrendsScreen(
                                    state = trendsState,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    likedTrackIds = likedTrackIds,
                                    onSelectGenre = { genre -> viewModel.loadTrendsFeed(genre = genre) },
                                    onSelectTime = { time -> viewModel.loadTrendsFeed(time = time) },
                                    onRetry = { viewModel.loadTrendsFeed() },
                                    onPlayTrackList = viewModel::playTrackList,
                                    onTrackMoreClick = { optionsTrack = it },
                                    bottomContentPadding = listBottomPadding
                                )

                                MainTab.SUBSCRIPTIONS -> SubscriptionsScreen(
                                    subscribedArtists = subscribedArtists,
                                    subscribedArtistIds = subscribedArtistIds,
                                    groups = subscriptionGroups,
                                    feedState = subscriptionsFeedState,
                                    currentTrackId = playbackState.currentTrack?.id,
                                    likedTrackIds = likedTrackIds,
                                    onSelectGroup = viewModel::selectSubscriptionGroup,
                                    onCreateGroup = viewModel::createSubscriptionGroup,
                                    onDeleteGroup = viewModel::deleteSubscriptionGroup,
                                    onRefreshFeed = viewModel::refreshSubscriptionsFeed,
                                    onOpenArtist = { artist ->
                                        viewModel.openArtist(artist.id, artist.source, artist.name)
                                        pushScreen(AppScreen.ArtistDetail)
                                    },
                                    onToggleSubscribe = viewModel::toggleSubscribe,
                                    onPlayTrackList = viewModel::playTrackList,
                                    onTrackMoreClick = { optionsTrack = it },
                                    bottomContentPadding = listBottomPadding
                                )

                                MainTab.LIBRARY -> LibraryScreen(
                                    likedCount = likedTracks.size,
                                    historyCount = listenHistory.size,
                                    localAudioCount = localAudioTracks.size,
                                    bookmarkedPlaylists = bookmarkedPlaylists,
                                    localPlaylists = localPlaylists,
                                    onOpenLikedTracks = {
                                        viewModel.openSpecialLibraryCollection("LIKED")
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onOpenHistory = {
                                        viewModel.openSpecialLibraryCollection("HISTORY")
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onOpenLocalAudio = {
                                        viewModel.openSpecialLibraryCollection("LOCAL_AUDIO")
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onImportLocalAudio = { localAudioPicker.launch(arrayOf("audio/*")) },
                                    onOpenBookmarkedPlaylist = { pl ->
                                        viewModel.openRemotePlaylist(pl)
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onOpenLocalPlaylist = { pl ->
                                        viewModel.openLocalPlaylist(pl)
                                        pushScreen(AppScreen.PlaylistDetail)
                                    },
                                    onCreatePlaylist = { name -> viewModel.createLocalPlaylist(name) },
                                    onRenamePlaylist = viewModel::renameLocalPlaylist,
                                    onDeletePlaylist = viewModel::deleteLocalPlaylist,
                                    bottomContentPadding = listBottomPadding
                                )
                            }
                        }

                        AppScreen.Search -> SearchScreen(
                            state = searchState,
                            searchHistory = searchHistory,
                            currentTrackId = playbackState.currentTrack?.id,
                            likedTrackIds = likedTrackIds,
                            subscribedArtistIds = subscribedArtistIds,
                            onBack = ::popScreen,
                            onQueryChange = viewModel::onSearchQueryChanged,
                            onSearch = { q -> viewModel.executeSearch(q) },
                            onSelectFilter = viewModel::onSearchFilterSelected,
                            onDeleteHistoryItem = viewModel::deleteSearchHistoryItem,
                            onClearHistory = viewModel::clearSearchHistory,
                            onPlayTrackList = viewModel::playTrackList,
                            onTrackMoreClick = { optionsTrack = it },
                            onOpenArtist = { artist ->
                                viewModel.openArtist(artist.id, artist.source, artist.name)
                                pushScreen(AppScreen.ArtistDetail)
                            },
                            onToggleSubscribe = viewModel::toggleSubscribe,
                            onOpenPlaylist = { pl ->
                                viewModel.openRemotePlaylist(pl)
                                pushScreen(AppScreen.PlaylistDetail)
                            },
                            bottomContentPadding = listBottomPadding
                        )

                        AppScreen.Settings -> SettingsScreen(
                            preferences = prefs,
                            instanceTestStatus = instanceTestStatus,
                            pipedInstances = pipedInstances,
                            isLoadingInstances = isLoadingInstances,
                            onBack = ::popScreen,
                            onThemeModeChange = viewModel::setThemeMode,
                            onAmoledChange = viewModel::setAmoledBlack,
                            onDynamicColorChange = viewModel::setDynamicColor,
                            onStreamSourceChange = viewModel::setStreamSource,
                            onAudioQualityChange = viewModel::setAudioQuality,
                            onAudioFormatChange = viewModel::setAudioFormat,
                            onProxyPipedChange = viewModel::setProxyPipedStreams,
                            onSponsorBlockChange = viewModel::setSponsorBlockEnabled,
                            onRadioAutoplayChange = viewModel::setRadioAutoplayEnabled,
                            onSavePipedUrl = viewModel::setPipedInstanceUrl,
                            onTestPipedUrl = viewModel::testPipedInstance,
                            onRefreshPipedInstances = viewModel::loadPublicPipedInstances,
                            onEqPresetChange = viewModel::setEqPreset,
                            onAutoplayChange = viewModel::setAutoplayNext,
                            onPauseListenHistoryChange = viewModel::setPauseListenHistory,
                            onPauseSearchHistoryChange = viewModel::setPauseSearchHistory,
                            onClearListenHistory = viewModel::clearListenHistory,
                            onClearSearchHistory = viewModel::clearSearchHistory,
                            bottomContentPadding = listBottomPadding
                        )

                        AppScreen.ArtistDetail -> {
                            val artistId = artistDetailState.artist?.id.orEmpty()
                            val currentGroup = subscribedArtists.firstOrNull { it.artistId == artistId }?.groupName.orEmpty()
                            ArtistDetailScreen(
                                state = artistDetailState,
                                isSubscribed = subscribedArtistIds.contains(artistId),
                                currentGroup = currentGroup,
                                availableGroups = subscriptionGroups,
                                currentTrackId = playbackState.currentTrack?.id,
                                likedTrackIds = likedTrackIds,
                                onBack = ::popScreen,
                                onToggleSubscribe = viewModel::toggleSubscribe,
                                onAssignGroup = viewModel::assignArtistToGroup,
                                onPlayTrackList = viewModel::playTrackList,
                                onTrackMoreClick = { optionsTrack = it },
                                bottomContentPadding = listBottomPadding
                            )
                        }

                        AppScreen.PlaylistDetail -> {
                            val localId = playlistDetailState.localPlaylistId
                            val localTracksFlow = remember(localId) {
                                if (localId != null) viewModel.observeTracksForLocalPlaylist(localId) else null
                            }
                            val localPlTracks = localTracksFlow?.collectAsStateWithLifecycle()?.value ?: emptyList()

                            val resolvedTracks = when {
                                playlistDetailState.isLocalPlaylist && localId != null -> localPlTracks
                                playlistDetailState.isSpecialLibraryType == "LIKED" -> likedTracks
                                playlistDetailState.isSpecialLibraryType == "HISTORY" -> listenHistory
                                playlistDetailState.isSpecialLibraryType == "LOCAL_AUDIO" -> localAudioTracks
                                else -> playlistDetailState.tracks
                            }

                            val removeCallback: ((Track) -> Unit)? = when {
                                playlistDetailState.isLocalPlaylist && localId != null -> { track ->
                                    viewModel.removeTrackFromLocalPlaylist(localId, track.id)
                                }
                                playlistDetailState.isSpecialLibraryType == "LOCAL_AUDIO" -> { track ->
                                    viewModel.removeLocalAudioTrack(track.streamUrl)
                                }
                                else -> null
                            }

                            PlaylistDetailScreen(
                                state = playlistDetailState,
                                resolvedTracks = resolvedTracks,
                                isBookmarked = playlistDetailState.remotePlaylist?.id?.let { bookmarkedPlaylistIds.contains(it) } == true,
                                currentTrackId = playbackState.currentTrack?.id,
                                likedTrackIds = likedTrackIds,
                                onBack = ::popScreen,
                                onPlayTrackList = viewModel::playTrackList,
                                onTrackMoreClick = { optionsTrack = it },
                                onToggleBookmark = viewModel::toggleBookmarkPlaylist,
                                onRemoveTrack = removeCallback,
                                onClearHistory = viewModel::clearListenHistory,
                                onImportLocalAudio = { localAudioPicker.launch(arrayOf("audio/*")) },
                                bottomContentPadding = listBottomPadding
                            )
                        }
                    }
                }
            }
        }

        // Expandable Full-Screen Audio Player Overlay
        AnimatedVisibility(
            visible = isFullPlayerExpanded && playbackState.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            val activeTrackId = playbackState.currentTrack?.id
            FullPlayerOverlay(
                playbackState = playbackState,
                currentQuality = prefs.audioQuality,
                isLiked = activeTrackId != null && likedTrackIds.contains(activeTrackId),
                onCollapse = { isFullPlayerExpanded = false },
                onTogglePlayPause = { viewModel.playbackEngine.togglePlayPause() },
                onSkipNext = { viewModel.playbackEngine.skipNext() },
                onSkipPrevious = { viewModel.playbackEngine.skipPrevious() },
                onSeekTo = { viewModel.playbackEngine.seekTo(it) },
                onSeekRelative = { viewModel.playbackEngine.seekRelative(it) },
                onToggleShuffle = { viewModel.playbackEngine.toggleShuffle() },
                onCycleRepeat = { viewModel.playbackEngine.cycleRepeatMode() },
                onToggleLike = viewModel::toggleLikeTrack,
                onAddToPlaylist = { addToPlaylistTrack = it },
                onOpenArtist = openArtistFromTrack,
                onMoreOptions = { optionsTrack = it },
                onSelectQueueIndex = { viewModel.playbackEngine.skipToIndex(it) },
                onRemoveQueueIndex = { viewModel.playbackEngine.removeFromQueue(it) },
                onClearUpcoming = { viewModel.playbackEngine.clearUpcomingQueue() },
                onSpeedChange = viewModel::setPlaybackSpeed,
                onPitchChange = viewModel::setPlaybackPitch,
                onApplyEqPreset = viewModel::setEqPreset,
                onEqBandChange = { band, gain -> viewModel.playbackEngine.setEqualizerBand(band, gain) },
                onAudioQualityChange = viewModel::setAudioQuality,
                onStartSleepTimer = { viewModel.playbackEngine.startSleepTimer(it) },
                onSleepEndOfTrack = { viewModel.playbackEngine.setSleepTimerEndOfTrack() },
                onCancelSleepTimer = { viewModel.playbackEngine.cancelSleepTimer() }
            )
        }
    }

    // Track Options Sheet
    optionsTrack?.let { track ->
        TrackOptionsBottomSheet(
            track = track,
            isLiked = likedTrackIds.contains(track.id),
            onDismiss = { optionsTrack = null },
            onPlayNext = { viewModel.playNext(track) },
            onAddToQueue = { viewModel.addToQueue(track) },
            onStartRadio = { viewModel.startTrackRadio(track) },
            onToggleLike = { viewModel.toggleLikeTrack(track) },
            onAddToPlaylist = { addToPlaylistTrack = track },
            onOpenArtist = {
                isFullPlayerExpanded = false
                openArtistFromTrack(track)
            },
            onShare = { shareTrack(track) }
        )
    }

    // Add to Playlist Sheet
    addToPlaylistTrack?.let { track ->
        AddToPlaylistBottomSheet(
            playlists = localPlaylists,
            onDismiss = { addToPlaylistTrack = null },
            onSelectPlaylist = { pl ->
                viewModel.addTrackToLocalPlaylist(pl.id, pl.name, track)
            },
            onCreateNewPlaylist = {
                createPlaylistWithTrack = track
            }
        )
    }

    // Create Playlist & Immediately Add Track Dialog
    createPlaylistWithTrack?.let { track ->
        TextInputDialog(
            title = stringResource(R.string.action_new_playlist),
            placeholder = "Playlist name",
            confirmLabel = stringResource(R.string.action_create),
            onDismiss = { createPlaylistWithTrack = null },
            onConfirm = { name ->
                viewModel.createLocalPlaylist(name = name, initialTrack = track)
            }
        )
    }
}
