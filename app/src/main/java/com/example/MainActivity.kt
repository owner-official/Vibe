package com.example

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.Track
import com.example.ui.components.AddToPlaylistBottomSheet
import com.example.ui.components.AppOpeningSplashScreen
import com.example.ui.components.OwnerBrandTitle
import com.example.ui.components.TextInputDialog
import com.example.ui.components.TrackOptionsBottomSheet
import com.example.ui.player.FullPlayerOverlay
import com.example.ui.player.MiniPlayerBar
import com.example.ui.screens.ArtistDetailScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.OwnerScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TrendsScreen
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SonoraTheme
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.flow.StateFlow

private enum class MainTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home),
    TRENDS(R.string.nav_trends, Icons.Rounded.Whatshot, Icons.Outlined.Whatshot),
    OWNER(R.string.nav_owner, Icons.Rounded.Person, Icons.Outlined.Person),
    LIBRARY(R.string.nav_library, Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic)
}

private sealed interface AppScreen {
    data object RootTabs : AppScreen
    data object Search : AppScreen
    data object Settings : AppScreen
    data object ArtistDetail : AppScreen
    data object PlaylistDetail : AppScreen
}

class MainActivity : ComponentActivity() {

    private var closeReceiverRegistered = false

    private val closeAppReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == com.example.player.SonoraPlaybackService.ACTION_FINISH_ACTIVITY) {
                closeActivityCleanly()
            }
        }
    }

    private fun closeActivityCleanly() {
        runCatching { finishAndRemoveTask() }.onFailure { finishAffinity() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.example.player.SonoraPlaybackEngine.getInstance(applicationContext).clearClosedState()

        val filter = IntentFilter(com.example.player.SonoraPlaybackService.ACTION_FINISH_ACTIVITY)
        ContextCompat.registerReceiver(
            this,
            closeAppReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        closeReceiverRegistered = true

        setContent {
            val viewModel: MainViewModel = viewModel()
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                viewModel.playbackEngine.appCloseEvents.collect {
                    closeActivityCleanly()
                }
            }

            val rootContent = remember(viewModel) {
                @Composable { SonoraAppRoot(viewModel = viewModel) }
            }

            SonoraTheme(
                themeMode = prefs.themeMode,
                amoledBlack = prefs.amoledBlack,
                dynamicColor = prefs.dynamicColor,
                coverAdaptiveTheme = prefs.coverAdaptiveTheme,
                auraModeEnabled = prefs.auraModeEnabled,
                activeArtworkUrlFlow = viewModel.activeArtworkUrl,
                content = rootContent
            )
        }
    }

    override fun onDestroy() {
        if (closeReceiverRegistered) {
            runCatching { unregisterReceiver(closeAppReceiver) }
            closeReceiverRegistered = false
        }
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SonoraAppRoot(viewModel: MainViewModel) {
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val hasMiniPlayer by viewModel.hasActiveTrack.collectAsStateWithLifecycle()

    var activeTab by rememberSaveable { mutableStateOf(MainTab.HOME) }
    val backStack = rememberSaveable(
        saver = listSaver(
            save = { list -> list.map { it.javaClass.simpleName } },
            restore = { saved ->
                saved.mapNotNull { name ->
                    when (name) {
                        "RootTabs" -> AppScreen.RootTabs
                        "Search" -> AppScreen.Search
                        "Settings" -> AppScreen.Settings
                        "ArtistDetail" -> AppScreen.ArtistDetail
                        "PlaylistDetail" -> AppScreen.PlaylistDetail
                        else -> null
                    }
                }.ifEmpty { listOf(AppScreen.RootTabs) }.toMutableStateList()
            }
        )
    ) { mutableStateListOf<AppScreen>(AppScreen.RootTabs) }
    val currentScreen = backStack.lastOrNull() ?: AppScreen.RootTabs

    var isFullPlayerExpanded by rememberSaveable { mutableStateOf(false) }
    var showOpeningSplash by rememberSaveable { mutableStateOf(true) }
    var optionsTrack by remember { mutableStateOf<Track?>(null) }
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }
    var createPlaylistWithTrack by remember { mutableStateOf<Track?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val homeListState = rememberLazyListState()
    val trendsListState = rememberLazyListState()
    val ownerListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()

    val perf = com.example.util.LocalPerformanceProfile.current
    LaunchedEffect(prefs.auraModeEnabled, perf.isLowRamDevice) {
        if (prefs.auraModeEnabled) {
            kotlinx.coroutines.delay(1500L)
            com.example.ui.player.prewarmGeminiWaveSprites(lowMemory = perf.isLowRamDevice)
        }
    }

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

    // Zero-permission SAF Audio File Picker (Google Play Policy Compliant)
    val localAudioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importLocalAudioFiles(uris)
        }
    }

    fun pushScreen(screen: AppScreen) {
        if (screen == AppScreen.Settings) {
            viewModel.ensureSettingsDataLoaded()
        }
        if (backStack.lastOrNull() != screen) {
            backStack.add(screen)
        }
    }

    fun popScreen() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    BackHandler(enabled = !showOpeningSplash && (isFullPlayerExpanded || backStack.size > 1 || activeTab != MainTab.HOME)) {
        when {
            isFullPlayerExpanded -> isFullPlayerExpanded = false
            backStack.size > 1 -> popScreen()
            activeTab != MainTab.HOME -> activeTab = MainTab.HOME
        }
    }

    fun shareTrack(track: Track) {
        val shareText = "Listening to \"${track.title}\" by ${track.artistName} on Owner's Vibe"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "Share track")) }
    }

    val openArtistFromTrack: (Track) -> Unit = remember(viewModel) {
        { track ->
            viewModel.openArtist(track.artistId, track.source, track.artistName)
            pushScreen(AppScreen.ArtistDetail)
        }
    }

    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LaunchedEffect(activeTab) {
        if (activeTab == MainTab.TRENDS) {
            viewModel.ensureTrendsLoaded()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useNavRail = maxWidth >= 600.dp
        val showFloatingNavDock = !useNavRail && currentScreen == AppScreen.RootTabs

        val listBottomPadding = remember(navBarBottomInset, showFloatingNavDock, hasMiniPlayer) {
            PaddingValues(
                bottom = navBarBottomInset + when {
                    showFloatingNavDock && hasMiniPlayer -> 186.dp
                    showFloatingNavDock -> 104.dp
                    hasMiniPlayer -> 116.dp
                    else -> 28.dp
                }
            )
        }

        // Single-pass cached ambient backdrop isolated in its own leaf composable so cover-art
        // palette updates NEVER recompose SonoraAppRoot, TopAppBar, or scrolling lists.
        AmbientGlowBackdrop(
            coverAdaptiveTheme = prefs.coverAdaptiveTheme,
            hasActiveTrack = hasMiniPlayer,
            amoledBlack = prefs.amoledBlack,
            isAura = prefs.auraModeEnabled,
            isDarkTheme = isDarkTheme
        )

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail && currentScreen == AppScreen.RootTabs) {
                NavigationRail(
                    containerColor = if (isDarkTheme) {
                        com.example.ui.theme.ObsidianSurfaceContainerLow
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Spacer(Modifier.weight(0.2f))
                    MainTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                activeTab = tab
                            },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = stringResource(tab.labelRes)
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(tab.labelRes),
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = {
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.padding(
                                bottom = navBarBottomInset + when {
                                    showFloatingNavDock && hasMiniPlayer -> 166.dp
                                    showFloatingNavDock -> 92.dp
                                    hasMiniPlayer -> 96.dp
                                    else -> 12.dp
                                }
                            )
                        )
                    },
                    topBar = {
                        if (currentScreen == AppScreen.RootTabs) {
                            TopAppBar(
                                windowInsets = WindowInsets.statusBars,
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = Color.Transparent,
                                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                                    actionIconContentColor = MaterialTheme.colorScheme.onBackground
                                ),
                                title = {
                                    OwnerBrandTitleSlot(
                                        isPlayingFlow = viewModel.isPlayingFlow,
                                        auraModeEnabled = prefs.auraModeEnabled,
                                        onToggleAuraMode = viewModel::toggleAuraMode
                                    )
                                },
                                actions = {
                                    val actionBg = if (isDarkTheme) {
                                        com.example.ui.theme.ObsidianSurfaceContainerLow
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    }
                                    val actionBorder = if (isDarkTheme) {
                                        com.example.ui.theme.ObsidianSpecularBorder
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                    }
                                    val actionIconTint = MaterialTheme.colorScheme.onBackground
                                    IconButton(
                                        onClick = { pushScreen(AppScreen.Search) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("top_search_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(actionBg)
                                                .border(0.8.dp, actionBorder, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = stringResource(R.string.action_search),
                                                tint = actionIconTint,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { pushScreen(AppScreen.Settings) },
                                        modifier = Modifier
                                            .padding(end = 6.dp)
                                            .size(48.dp)
                                            .testTag("top_settings_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(actionBg)
                                                .border(0.8.dp, actionBorder, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Settings,
                                                contentDescription = stringResource(R.string.action_settings),
                                                tint = actionIconTint,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        AnimatedContent(
                            targetState = currentScreen,
                            transitionSpec = {
                                if (perf.isLowRamDevice) {
                                    androidx.compose.animation.EnterTransition.None togetherWith
                                        androidx.compose.animation.ExitTransition.None
                                } else {
                                    val enteringSubScreen = targetState != AppScreen.RootTabs
                                    if (enteringSubScreen) {
                                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                            slideInHorizontally(
                                                initialOffsetX = { it / 10 },
                                                animationSpec = tween(240, easing = FastOutSlowInEasing)
                                            )).togetherWith(fadeOut(tween(150, easing = FastOutSlowInEasing)))
                                    } else {
                                        fadeIn(tween(200, easing = FastOutSlowInEasing)).togetherWith(
                                            fadeOut(tween(170, easing = FastOutSlowInEasing)) +
                                                slideOutHorizontally(
                                                    targetOffsetX = { it / 10 },
                                                    animationSpec = tween(200, easing = FastOutSlowInEasing)
                                                )
                                        )
                                    }
                                }
                            },
                            label = "screenTransition"
                        ) { screen ->
                            when (screen) {
                                AppScreen.RootTabs -> {
                                    AnimatedContent(
                                        targetState = activeTab,
                                        transitionSpec = {
                                            if (perf.isLowRamDevice) {
                                                androidx.compose.animation.EnterTransition.None togetherWith
                                                    androidx.compose.animation.ExitTransition.None
                                            } else {
                                                (fadeIn(tween(190, easing = FastOutSlowInEasing)) +
                                                    scaleIn(
                                                        initialScale = 0.985f,
                                                        animationSpec = tween(200, easing = FastOutSlowInEasing)
                                                    )).togetherWith(fadeOut(tween(130, easing = FastOutSlowInEasing)))
                                            }
                                        },
                                        label = "tabTransition"
                                    ) { tab ->
                                        when (tab) {
                                            MainTab.HOME -> {
                                                val homeState by viewModel.homeState.collectAsStateWithLifecycle()
                                                val listenHistory by viewModel.listenHistory.collectAsStateWithLifecycle()
                                                val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
                                                val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
                                                val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
                                                HomeScreen(
                                                    state = homeState,
                                                    listenHistory = listenHistory,
                                                    currentTrackId = activeTrackId,
                                                    likedTrackIds = likedTrackIds,
                                                    downloadedTrackIds = downloadedTrackIds,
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
                                                    onOpenSearch = { pushScreen(AppScreen.Search) },
                                                    onImportLocalAudio = { localAudioPicker.launch(arrayOf("audio/*")) },
                                                    onLoadMoreTrending = viewModel::loadMoreHomeTracks,
                                                    onSelectVibeMix = viewModel::selectVibeMix,
                                                    listState = homeListState,
                                                    bottomContentPadding = listBottomPadding
                                                )
                                            }

                                            MainTab.TRENDS -> {
                                                val trendsState by viewModel.trendsState.collectAsStateWithLifecycle()
                                                val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
                                                val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
                                                val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
                                                TrendsScreen(
                                                    state = trendsState,
                                                    currentTrackId = activeTrackId,
                                                    likedTrackIds = likedTrackIds,
                                                    downloadedTrackIds = downloadedTrackIds,
                                                    onSelectGenre = { genre -> viewModel.loadTrendsFeed(genre = genre) },
                                                    onSelectTime = { time -> viewModel.loadTrendsFeed(time = time) },
                                                    onRetry = { viewModel.loadTrendsFeed() },
                                                    onPlayTrackList = viewModel::playTrackList,
                                                    onTrackMoreClick = { optionsTrack = it },
                                                    onLoadMore = viewModel::loadMoreTrendsTracks,
                                                    listState = trendsListState,
                                                    bottomContentPadding = listBottomPadding
                                                )
                                            }

                                            MainTab.OWNER -> {
                                                val likedTracks by viewModel.likedTracks.collectAsStateWithLifecycle()
                                                val listenHistory by viewModel.listenHistory.collectAsStateWithLifecycle()
                                                val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
                                                val localAudioTracks by viewModel.localAudioTracks.collectAsStateWithLifecycle()
                                                val downloadedTracks by viewModel.downloadedTracks.collectAsStateWithLifecycle()
                                                val downloadedTotalBytes by viewModel.downloadedTotalBytes.collectAsStateWithLifecycle()
                                                val subscribedArtists by viewModel.subscribedArtists.collectAsStateWithLifecycle()
                                                val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
                                                val isPlaying by viewModel.isPlayingFlow.collectAsStateWithLifecycle()
                                                val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
                                                val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
                                                OwnerScreen(
                                                    preferences = prefs,
                                                    likedTracks = likedTracks,
                                                    listenHistory = listenHistory,
                                                    localPlaylistCount = localPlaylists.size,
                                                    localAudioCount = localAudioTracks.size,
                                                    downloadedCount = downloadedTracks.size,
                                                    downloadedTotalBytes = downloadedTotalBytes,
                                                    downloadedTrackIds = downloadedTrackIds,
                                                    subscribedArtists = subscribedArtists,
                                                    currentTrackId = activeTrackId,
                                                    isPlaying = isPlaying,
                                                    likedTrackIds = likedTrackIds,
                                                    onUpdateOwnerProfile = viewModel::setOwnerProfile,
                                                    onToggleCoverAdaptiveTheme = viewModel::setCoverAdaptiveTheme,
                                                    onOpenSettings = { pushScreen(AppScreen.Settings) },
                                                    onOpenLiked = {
                                                        viewModel.openSpecialLibraryCollection("LIKED")
                                                        pushScreen(AppScreen.PlaylistDetail)
                                                    },
                                                    onOpenHistory = {
                                                        viewModel.openSpecialLibraryCollection("HISTORY")
                                                        pushScreen(AppScreen.PlaylistDetail)
                                                    },
                                                    onOpenDownloads = {
                                                        viewModel.openSpecialLibraryCollection("DOWNLOADS")
                                                        pushScreen(AppScreen.PlaylistDetail)
                                                    },
                                                    onOpenLibrary = { activeTab = MainTab.LIBRARY },
                                                    onOpenLocalAudio = {
                                                        viewModel.openSpecialLibraryCollection("LOCAL_AUDIO")
                                                        pushScreen(AppScreen.PlaylistDetail)
                                                    },
                                                    onOpenArtist = { artist ->
                                                        viewModel.openArtist(artist.id, artist.source, artist.name)
                                                        pushScreen(AppScreen.ArtistDetail)
                                                    },
                                                    onPlayTrackList = viewModel::playTrackList,
                                                    onTrackMoreClick = { optionsTrack = it },
                                                    listState = ownerListState,
                                                    bottomContentPadding = listBottomPadding
                                                )
                                            }

                                            MainTab.LIBRARY -> {
                                                val likedTracks by viewModel.likedTracks.collectAsStateWithLifecycle()
                                                val listenHistory by viewModel.listenHistory.collectAsStateWithLifecycle()
                                                val localAudioTracks by viewModel.localAudioTracks.collectAsStateWithLifecycle()
                                                val downloadedTracks by viewModel.downloadedTracks.collectAsStateWithLifecycle()
                                                val downloadedTotalBytes by viewModel.downloadedTotalBytes.collectAsStateWithLifecycle()
                                                val bookmarkedPlaylists by viewModel.bookmarkedPlaylists.collectAsStateWithLifecycle()
                                                val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
                                                LibraryScreen(
                                                    likedCount = likedTracks.size,
                                                    historyCount = listenHistory.size,
                                                    localAudioCount = localAudioTracks.size,
                                                    downloadedCount = downloadedTracks.size,
                                                    downloadedTotalBytes = downloadedTotalBytes,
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
                                                    onOpenDownloads = {
                                                        viewModel.openSpecialLibraryCollection("DOWNLOADS")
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
                                                    listState = libraryListState,
                                                    bottomContentPadding = listBottomPadding
                                                )
                                            }
                                        }
                                    }
                                }

                                AppScreen.Search -> {
                                    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
                                    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
                                    val subscribedArtistIds by viewModel.subscribedArtistIds.collectAsStateWithLifecycle()
                                    val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
                                    val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
                                    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
                                    SearchScreen(
                                        state = searchState,
                                        searchHistory = searchHistory,
                                        currentTrackId = activeTrackId,
                                        likedTrackIds = likedTrackIds,
                                        downloadedTrackIds = downloadedTrackIds,
                                        subscribedArtistIds = subscribedArtistIds,
                                        onBack = ::popScreen,
                                        onQueryChange = viewModel::onSearchQueryChanged,
                                        onSearch = { q -> viewModel.executeSearch(q) },
                                        onSelectFilter = viewModel::onSearchFilterSelected,
                                        onLoadMoreTracks = viewModel::loadMoreSearchTracks,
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
                                }

                                AppScreen.Settings -> {
                                    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
                                    val downloadedTracks by viewModel.downloadedTracks.collectAsStateWithLifecycle()
                                    val downloadedTotalBytes by viewModel.downloadedTotalBytes.collectAsStateWithLifecycle()
                                    SettingsScreen(
                                        preferences = prefs,
                                        cacheSizeBytes = cacheSizeBytes,
                                        downloadedCount = downloadedTracks.size,
                                        downloadedTotalBytes = downloadedTotalBytes,
                                        onBack = ::popScreen,
                                        onThemeModeChange = viewModel::setThemeMode,
                                        onAuraModeChange = viewModel::setAuraModeEnabled,
                                        onCoverAdaptiveThemeChange = viewModel::setCoverAdaptiveTheme,
                                        onAmoledChange = viewModel::setAmoledBlack,
                                        onDynamicColorChange = viewModel::setDynamicColor,
                                        onAudioQualityChange = viewModel::setAudioQuality,
                                        onAudioFormatChange = viewModel::setAudioFormat,
                                        onSponsorBlockChange = viewModel::setSponsorBlockEnabled,
                                        onRadioAutoplayChange = viewModel::setRadioAutoplayEnabled,
                                        onEqPresetChange = viewModel::setEqPreset,
                                        onAutoplayChange = viewModel::setAutoplayNext,
                                        onPauseListenHistoryChange = viewModel::setPauseListenHistory,
                                        onPauseSearchHistoryChange = viewModel::setPauseSearchHistory,
                                        onClearListenHistory = viewModel::clearListenHistory,
                                        onClearSearchHistory = viewModel::clearSearchHistory,
                                        onClearCache = viewModel::clearAppCache,
                                        onOpenDownloads = {
                                            viewModel.openSpecialLibraryCollection("DOWNLOADS")
                                            pushScreen(AppScreen.PlaylistDetail)
                                        },
                                        bottomContentPadding = listBottomPadding
                                    )
                                }

                                AppScreen.ArtistDetail -> {
                                    val artistDetailState by viewModel.artistDetailState.collectAsStateWithLifecycle()
                                    val subscribedArtists by viewModel.subscribedArtists.collectAsStateWithLifecycle()
                                    val subscribedArtistIds by viewModel.subscribedArtistIds.collectAsStateWithLifecycle()
                                    val subscriptionGroups by viewModel.subscriptionGroups.collectAsStateWithLifecycle()
                                    val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
                                    val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
                                    val artistId = artistDetailState.artist?.id.orEmpty()
                                    val currentGroup = subscribedArtists.firstOrNull { it.artistId == artistId }?.groupName.orEmpty()
                                    ArtistDetailScreen(
                                        state = artistDetailState,
                                        isSubscribed = subscribedArtistIds.contains(artistId),
                                        currentGroup = currentGroup,
                                        availableGroups = subscriptionGroups,
                                        currentTrackId = activeTrackId,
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
                                    val playlistDetailState by viewModel.playlistDetailState.collectAsStateWithLifecycle()
                                    val bookmarkedPlaylistIds by viewModel.bookmarkedPlaylistIds.collectAsStateWithLifecycle()
                                    val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
                                    val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
                                    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
                                    val localId = playlistDetailState.localPlaylistId
                                    val activeTracksFlow = remember(
                                        playlistDetailState.isLocalPlaylist,
                                        localId,
                                        playlistDetailState.isSpecialLibraryType
                                    ) {
                                        when {
                                            playlistDetailState.isLocalPlaylist && localId != null ->
                                                viewModel.observeTracksForLocalPlaylist(localId)
                                            playlistDetailState.isSpecialLibraryType == "LIKED" ->
                                                viewModel.likedTracks
                                            playlistDetailState.isSpecialLibraryType == "HISTORY" ->
                                                viewModel.listenHistory
                                            playlistDetailState.isSpecialLibraryType == "LOCAL_AUDIO" ->
                                                viewModel.localAudioTracks
                                            playlistDetailState.isSpecialLibraryType == "DOWNLOADS" ->
                                                viewModel.downloadedTracks
                                            else -> null
                                        }
                                    }
                                    val resolvedTracks = activeTracksFlow
                                        ?.collectAsStateWithLifecycle()
                                        ?.value
                                        ?: playlistDetailState.tracks

                                    val removeCallback: ((Track) -> Unit)? = when {
                                        playlistDetailState.isLocalPlaylist && localId != null -> { track ->
                                            viewModel.removeTrackFromLocalPlaylist(localId, track.id)
                                        }
                                        playlistDetailState.isSpecialLibraryType == "HISTORY" -> { track ->
                                            viewModel.removeHistoryTrack(track.id)
                                        }
                                        playlistDetailState.isSpecialLibraryType == "DOWNLOADS" -> { track ->
                                            viewModel.removeDownload(track)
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
                                        currentTrackId = activeTrackId,
                                        likedTrackIds = likedTrackIds,
                                        downloadedTrackIds = downloadedTrackIds,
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

                // Soft bottom scrim so floating MiniPlayer Island & Navigation Island pop cleanly
                if (hasMiniPlayer || showFloatingNavDock) {
                    val bottomScrimBg = MaterialTheme.colorScheme.background
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(
                                if (perf.isLowRamDevice) {
                                    if (hasMiniPlayer && showFloatingNavDock) 144.dp else 88.dp
                                } else {
                                    if (hasMiniPlayer && showFloatingNavDock) 190.dp else 112.dp
                                }
                            )
                            .drawWithCache {
                                val scrimBrush = if (perf.isLowRamDevice) {
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            bottomScrimBg.copy(alpha = 0.92f)
                                        )
                                    )
                                } else {
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            bottomScrimBg.copy(alpha = 0.72f),
                                            bottomScrimBg.copy(alpha = 0.94f)
                                        )
                                    )
                                }
                                onDrawBehind {
                                    drawRect(scrimBrush)
                                }
                            }
                    )
                }

                // Floating Island Stack: MiniPlayer ABOVE Navigation Island (with clean gap & nav bar inset)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(
                        visible = hasMiniPlayer && !isFullPlayerExpanded,
                        enter = if (perf.isLowRamDevice) {
                            slideInVertically(tween(180), initialOffsetY = { it / 2 })
                        } else {
                            slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(tween(220))
                        },
                        exit = if (perf.isLowRamDevice) {
                            slideOutVertically(tween(150), targetOffsetY = { it / 2 })
                        } else {
                            slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(tween(180))
                        },
                        modifier = Modifier.zIndex(1f)
                    ) {
                        val miniUiState by viewModel.miniPlayerState.collectAsStateWithLifecycle()
                        val onExpandMini = remember { { isFullPlayerExpanded = true } }
                        val onToggleMiniPlay = remember(viewModel) { { viewModel.playbackEngine.togglePlayPause() } }
                        val onMiniNext = remember(viewModel) { { viewModel.playbackEngine.skipNext() } }
                        val onMiniPrev = remember(viewModel) { { viewModel.playbackEngine.skipPrevious() } }
                        val onMiniClose = remember(viewModel) { { viewModel.playbackEngine.stopAndClear() } }
                        MiniPlayerBar(
                            uiState = miniUiState,
                            onExpand = onExpandMini,
                            onTogglePlayPause = onToggleMiniPlay,
                            onSkipNext = onMiniNext,
                            onSkipPrevious = onMiniPrev,
                            onClose = onMiniClose,
                            auraModeEnabled = prefs.auraModeEnabled,
                            coverAdaptiveTheme = prefs.coverAdaptiveTheme,
                            isWavePaused = isFullPlayerExpanded,
                            progressFlow = viewModel.playbackProgressFlow
                        )
                    }

                    if (showFloatingNavDock) {
                        FloatingNavigationIsland(
                            activeTab = activeTab,
                            isDarkTheme = isDarkTheme,
                            onSelectTab = { tab -> activeTab = tab }
                        )
                    }
                }
            }
        }

        // Expandable Full-Screen Audio Player Overlay
        AnimatedVisibility(
            visible = isFullPlayerExpanded && hasMiniPlayer,
            enter = if (perf.isLowRamDevice) {
                slideInVertically(
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    initialOffsetY = { it }
                )
            } else {
                slideInVertically(
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    initialOffsetY = { it }
                ) + fadeIn(tween(220, easing = FastOutSlowInEasing))
            },
            exit = if (perf.isLowRamDevice) {
                slideOutVertically(
                    animationSpec = tween(150, easing = FastOutSlowInEasing),
                    targetOffsetY = { it }
                )
            } else {
                slideOutVertically(
                    animationSpec = tween(250, easing = FastOutSlowInEasing),
                    targetOffsetY = { it }
                ) + fadeOut(tween(180))
            }
        ) {
            val fullPlaybackState by viewModel.miniPlayerMetaState.collectAsStateWithLifecycle()
            val fullDownloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
            val fullLikedIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
            val fullDownloadedIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
            val fullActiveTrackId = fullPlaybackState.currentTrack?.id
            FullPlayerOverlay(
                playbackEngine = viewModel.playbackEngine,
                playbackState = fullPlaybackState,
                progressFlow = viewModel.playbackProgressFlow,
                currentQuality = prefs.audioQuality,
                currentFormat = prefs.audioFormat,
                radioAutoplayEnabled = prefs.radioAutoplayEnabled,
                isLiked = fullActiveTrackId != null && fullLikedIds.contains(fullActiveTrackId),
                isDownloaded = fullActiveTrackId != null && fullDownloadedIds.contains(fullActiveTrackId),
                downloadProgress = fullActiveTrackId?.let { fullDownloadProgress[it] },
                onCollapse = { isFullPlayerExpanded = false },
                onTogglePlayPause = { viewModel.playbackEngine.togglePlayPause() },
                onSkipNext = { viewModel.playbackEngine.skipNext() },
                onSkipPrevious = { viewModel.playbackEngine.skipPrevious() },
                onSeekTo = { viewModel.playbackEngine.seekTo(it) },
                onSeekRelative = { viewModel.playbackEngine.seekRelative(it) },
                onToggleShuffle = { viewModel.playbackEngine.toggleShuffle() },
                onCycleRepeat = { viewModel.playbackEngine.cycleRepeatMode() },
                onToggleLike = viewModel::toggleLikeTrack,
                onDownloadClick = { t ->
                    if (fullDownloadedIds.contains(t.id)) {
                        viewModel.removeDownload(t)
                    } else {
                        viewModel.downloadTrack(t)
                    }
                },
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
                onAudioFormatChange = viewModel::setAudioFormat,
                onRadioAutoplayChange = viewModel::setRadioAutoplayEnabled,
                onRefreshStream = viewModel::refreshCurrentAudioStream,
                onStartSleepTimer = { viewModel.playbackEngine.startSleepTimer(it) },
                onSleepEndOfTrack = { viewModel.playbackEngine.setSleepTimerEndOfTrack() },
                onCancelSleepTimer = { viewModel.playbackEngine.cancelSleepTimer() }
            )
        }

        // Cinematic Royal Sapphire Opening Splash Screen with new main app logo
        AnimatedVisibility(
            visible = showOpeningSplash,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(420, easing = FastOutSlowInEasing)) +
                scaleOut(targetScale = 1.06f, animationSpec = tween(420, easing = FastOutSlowInEasing))
        ) {
            AppOpeningSplashScreen(
                onFinished = { showOpeningSplash = false }
            )
        }
    }

    // Track Options Sheet
    optionsTrack?.let { track ->
        val sheetLikedIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
        val sheetDownloadedIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
        val isTrackDownloaded = sheetDownloadedIds.contains(track.id)
        val sheetDownloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
        TrackOptionsBottomSheet(
            track = track,
            isLiked = sheetLikedIds.contains(track.id),
            isDownloaded = isTrackDownloaded,
            downloadProgress = sheetDownloadProgress[track.id],
            onDismiss = { optionsTrack = null },
            onPlayNext = { viewModel.playNext(track) },
            onAddToQueue = { viewModel.addToQueue(track) },
            onStartRadio = { viewModel.startTrackRadio(track) },
            onToggleLike = { viewModel.toggleLikeTrack(track) },
            onDownloadClick = {
                if (isTrackDownloaded) {
                    viewModel.removeDownload(track)
                } else {
                    viewModel.downloadTrack(track)
                }
            },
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
        val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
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

@Composable
private fun AmbientGlowBackdrop(
    coverAdaptiveTheme: Boolean,
    hasActiveTrack: Boolean,
    amoledBlack: Boolean,
    isAura: Boolean,
    isDarkTheme: Boolean
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val bgColor = MaterialTheme.colorScheme.background
    val coverPalette = LocalCoverPalette.current
    val useAdaptive = coverAdaptiveTheme && hasActiveTrack && coverPalette.isExtracted
    val primaryGlow = if (useAdaptive) {
        coverPalette.accent
    } else if (isAura) {
        Color(0xFF38E8FF)
    } else {
        MaterialTheme.colorScheme.primary
    }
    val secondaryGlow = if (useAdaptive) coverPalette.secondary else Color(0xFF0EA5E9)
    val glowAlpha = if (amoledBlack) 0.06f else 0.09f
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                if (perf.isLowRamDevice) {
                    val wash = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to primaryGlow.copy(alpha = if (isDarkTheme) glowAlpha else glowAlpha * 0.6f),
                            0.36f to Color.Transparent
                        )
                    )
                    onDrawBehind {
                        drawRect(brush = wash)
                    }
                } else {
                    val topGlow = Brush.radialGradient(
                        colors = listOf(
                            primaryGlow.copy(
                                alpha = if (isDarkTheme) glowAlpha else glowAlpha * 0.6f
                            ),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.22f, size.height * 0.05f),
                        radius = size.width * 0.78f
                    )
                    val bottomOcean = if (isAura) {
                        Brush.radialGradient(
                            colors = listOf(
                                secondaryGlow.copy(alpha = if (isDarkTheme) 0.12f else 0.04f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.50f, size.height * 0.99f),
                            radius = size.width * 0.80f
                        )
                    } else null
                    val subtleBottomFade = if (!isAura && useAdaptive) {
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.34f to bgColor.copy(alpha = 0.86f)
                            )
                        )
                    } else null
                    onDrawBehind {
                        drawRect(brush = topGlow)
                        if (subtleBottomFade != null) drawRect(brush = subtleBottomFade)
                        if (bottomOcean != null) drawRect(brush = bottomOcean)
                    }
                }
            }
    )
}

@Composable
private fun OwnerBrandTitleSlot(
    isPlayingFlow: StateFlow<Boolean>,
    auraModeEnabled: Boolean,
    onToggleAuraMode: () -> Unit
) {
    val isPlaying by isPlayingFlow.collectAsStateWithLifecycle()
    OwnerBrandTitle(
        isPlaying = isPlaying,
        auraModeEnabled = auraModeEnabled,
        onToggleAuraMode = onToggleAuraMode
    )
}

/**
 * Restrained Flagship Obsidian Capsule Navigation Dock (`CircleShape`) pairing effortlessly
 * below the floating MiniPlayerBar with `0.8.dp` hairline specular borders and zero per-tab animation overhead.
 */
@Composable
private fun FloatingNavigationIsland(
    activeTab: MainTab,
    isDarkTheme: Boolean,
    onSelectTab: (MainTab) -> Unit
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val auraModeEnabled = com.example.ui.theme.LocalAuraModeEnabled.current
    val capsuleShape = CircleShape
    val containerColor = if (isDarkTheme) {
        com.example.ui.theme.ObsidianSurfaceContainerLow.copy(alpha = 0.96f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f)
    }
    val outerBorderColor = if (auraModeEnabled && isDarkTheme) {
        Color(0xFF66D9FF).copy(alpha = 0.24f)
    } else if (isDarkTheme) {
        com.example.ui.theme.ObsidianSpecularBorder
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    val selectedColor = if (isDarkTheme) {
        if (auraModeEnabled) Color(0xFF66D9FF) else com.example.ui.theme.IvoryText
    } else {
        MaterialTheme.colorScheme.primary
    }
    val unselectedColor = if (isDarkTheme) {
        com.example.ui.theme.MutedSilver
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val selectedPillBg = if (isDarkTheme) {
        if (auraModeEnabled) Color(0xFF152236) else com.example.ui.theme.ObsidianSurfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    }
    val selectedPillBorder = if (isDarkTheme) {
        if (auraModeEnabled) Color(0xFF66D9FF).copy(alpha = 0.34f) else com.example.ui.theme.ObsidianSpecularBorder
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
    }

    val sheenModifier = if (perf.isLowRamDevice) {
        Modifier
    } else {
        Modifier.drawWithCache {
            val sheenBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.White.copy(alpha = if (isDarkTheme) 0.06f else 0.18f),
                    0.35f to Color.Transparent
                )
            )
            onDrawBehind {
                drawRect(brush = sheenBrush)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(capsuleShape)
                .border(0.8.dp, outerBorderColor, capsuleShape),
            color = containerColor,
            contentColor = selectedColor,
            shape = capsuleShape
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(sheenModifier)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val label = stringResource(tab.labelRes)
                    val iconTint = if (selected) selectedColor else unselectedColor
                    val iconModifier = if (perf.isLowRamDevice) {
                        Modifier.size(21.dp)
                    } else {
                        val tabIconScale by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (selected) 1.12f else 1.0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "nav_tab_scale_${tab.name}"
                        )
                        Modifier
                            .size(21.dp)
                            .graphicsLayer {
                                scaleX = tabIconScale
                                scaleY = tabIconScale
                            }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(CircleShape)
                            .background(if (selected) selectedPillBg else Color.Transparent)
                            .then(
                                if (selected) {
                                    Modifier.border(0.8.dp, selectedPillBorder, CircleShape)
                                } else Modifier
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelectTab(tab) }
                            )
                            .padding(vertical = 7.dp, horizontal = 4.dp)
                            .testTag("nav_bar_${tab.name.lowercase()}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = label,
                            tint = iconTint,
                            modifier = iconModifier
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = iconTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

