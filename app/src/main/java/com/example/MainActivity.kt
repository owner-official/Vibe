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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.model.Track
import com.example.ui.components.AddToPlaylistBottomSheet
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()

            SonoraTheme(
                themeMode = prefs.themeMode,
                amoledBlack = prefs.amoledBlack,
                dynamicColor = prefs.dynamicColor,
                coverAdaptiveTheme = prefs.coverAdaptiveTheme,
                activeArtworkUrl = playbackState.currentTrack?.artworkUrl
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
    val downloadedTracks by viewModel.downloadedTracks.collectAsStateWithLifecycle()
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
    val downloadedTotalBytes by viewModel.downloadedTotalBytes.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()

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
            viewModel.refreshCacheSize()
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

    fun shareTrack(track: Track) {
        val shareText = "Listening to \"${track.title}\" by ${track.artistName} on Owner's Vibe"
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
    val coverPalette = LocalCoverPalette.current
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useNavRail = maxWidth >= 600.dp
        val showFloatingNavDock = !useNavRail && currentScreen == AppScreen.RootTabs

        val listBottomPadding = PaddingValues(
            bottom = navBarBottomInset + when {
                showFloatingNavDock && hasMiniPlayer -> 182.dp
                showFloatingNavDock -> 104.dp
                hasMiniPlayer -> 112.dp
                else -> 28.dp
            }
        )

        // Dynamix-inspired blurred cover-art ambient wash across top of the app
        val activeArtUrl = remember(playbackState.currentTrack?.artworkUrl) {
            com.example.util.ArtworkUrlHelper.upgrade(playbackState.currentTrack?.artworkUrl)
        }
        if (prefs.coverAdaptiveTheme && !activeArtUrl.isNullOrBlank()) {
            val bgModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .blur(72.dp)
                    .alpha(if (isDarkTheme) (if (prefs.amoledBlack) 0.22f else 0.30f) else 0.16f)
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .alpha(0f)
            }
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(activeArtUrl)
                    .crossfade(500)
                    .size(200)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = bgModifier
            )
            // Soft radial & vertical scrim blending cover blur seamlessly into the theme canvas
            val bgColor = MaterialTheme.colorScheme.background
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    coverPalette.accent.copy(alpha = if (prefs.amoledBlack) 0.16f else 0.22f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.18f, size.height * 0.06f),
                                radius = size.width * 0.95f
                            )
                        )
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    coverPalette.secondary.copy(alpha = if (prefs.amoledBlack) 0.11f else 0.15f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.88f, size.height * 0.15f),
                                radius = size.width * 0.80f
                            )
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    0.26f to bgColor.copy(alpha = 0.65f),
                                    0.44f to bgColor
                                )
                            )
                        )
                    }
            )
        } else {
            val primaryGlow = MaterialTheme.colorScheme.primary
            val secondaryGlow = MaterialTheme.colorScheme.secondary
            Box(
                modifier = Modifier
                    .fillMaxSize()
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
            )
        }

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail && currentScreen == AppScreen.RootTabs) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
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
                                    OwnerBrandTitle(
                                        accentColor = MaterialTheme.colorScheme.primary
                                    )
                                },
                                actions = {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("top_search_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Surface(
                                            onClick = { pushScreen(AppScreen.Search) },
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                                            contentColor = MaterialTheme.colorScheme.onBackground,
                                            border = if (isDarkTheme) {
                                                BorderStroke(0.75.dp, Color.White.copy(alpha = 0.14f))
                                            } else null,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Search,
                                                    contentDescription = stringResource(R.string.action_search),
                                                    tint = MaterialTheme.colorScheme.onBackground,
                                                    modifier = Modifier.size(21.dp)
                                                )
                                            }
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .padding(end = 6.dp)
                                            .size(48.dp)
                                            .testTag("top_settings_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Surface(
                                            onClick = { pushScreen(AppScreen.Settings) },
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                                            contentColor = MaterialTheme.colorScheme.onBackground,
                                            border = if (isDarkTheme) {
                                                BorderStroke(0.75.dp, Color.White.copy(alpha = 0.14f))
                                            } else null,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Settings,
                                                    contentDescription = stringResource(R.string.action_settings),
                                                    tint = MaterialTheme.colorScheme.onBackground,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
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
                            },
                            label = "screenTransition"
                        ) { screen ->
                            when (screen) {
                                AppScreen.RootTabs -> {
                                    AnimatedContent(
                                        targetState = activeTab,
                                        transitionSpec = {
                                            (fadeIn(tween(190, easing = FastOutSlowInEasing)) +
                                                scaleIn(
                                                    initialScale = 0.985f,
                                                    animationSpec = tween(200, easing = FastOutSlowInEasing)
                                                )).togetherWith(fadeOut(tween(130, easing = FastOutSlowInEasing)))
                                        },
                                        label = "tabTransition"
                                    ) { tab ->
                                        when (tab) {
                                            MainTab.HOME -> HomeScreen(
                                                state = homeState,
                                                listenHistory = listenHistory,
                                                currentTrackId = playbackState.currentTrack?.id,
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
                                                bottomContentPadding = listBottomPadding
                                            )

                                            MainTab.TRENDS -> TrendsScreen(
                                                state = trendsState,
                                                currentTrackId = playbackState.currentTrack?.id,
                                                likedTrackIds = likedTrackIds,
                                                downloadedTrackIds = downloadedTrackIds,
                                                onSelectGenre = { genre -> viewModel.loadTrendsFeed(genre = genre) },
                                                onSelectTime = { time -> viewModel.loadTrendsFeed(time = time) },
                                                onRetry = { viewModel.loadTrendsFeed() },
                                                onPlayTrackList = viewModel::playTrackList,
                                                onTrackMoreClick = { optionsTrack = it },
                                                onLoadMore = viewModel::loadMoreTrendsTracks,
                                                bottomContentPadding = listBottomPadding
                                            )

                                            MainTab.OWNER -> OwnerScreen(
                                                preferences = prefs,
                                                likedTracks = likedTracks,
                                                listenHistory = listenHistory,
                                                localPlaylistCount = localPlaylists.size,
                                                localAudioCount = localAudioTracks.size,
                                                downloadedCount = downloadedTracks.size,
                                                downloadedTotalBytes = downloadedTotalBytes,
                                                downloadedTrackIds = downloadedTrackIds,
                                                subscribedArtists = subscribedArtists,
                                                currentTrackId = playbackState.currentTrack?.id,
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
                                                bottomContentPadding = listBottomPadding
                                            )

                                            MainTab.LIBRARY -> LibraryScreen(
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
                                                bottomContentPadding = listBottomPadding
                                            )
                                        }
                                    }
                                }

                                AppScreen.Search -> SearchScreen(
                                    state = searchState,
                                    searchHistory = searchHistory,
                                    currentTrackId = playbackState.currentTrack?.id,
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

                                AppScreen.Settings -> SettingsScreen(
                                    preferences = prefs,
                                    cacheSizeBytes = cacheSizeBytes,
                                    downloadedCount = downloadedTracks.size,
                                    downloadedTotalBytes = downloadedTotalBytes,
                                    onBack = ::popScreen,
                                    onThemeModeChange = viewModel::setThemeMode,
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
                                        playlistDetailState.isSpecialLibraryType == "DOWNLOADS" -> downloadedTracks
                                        else -> playlistDetailState.tracks
                                    }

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
                                        currentTrackId = playbackState.currentTrack?.id,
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
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(if (hasMiniPlayer && showFloatingNavDock) 190.dp else 112.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
                                    )
                                )
                            )
                    )
                }

                // Floating Island Stack: MiniPlayer ABOVE Navigation Island (with clean gap & nav bar inset)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedVisibility(
                        visible = hasMiniPlayer,
                        enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(tween(220)),
                        exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(tween(180))
                    ) {
                        MiniPlayerBar(
                            playbackState = playbackState,
                            onExpand = { isFullPlayerExpanded = true },
                            onTogglePlayPause = { viewModel.playbackEngine.togglePlayPause() },
                            onSkipNext = { viewModel.playbackEngine.skipNext() },
                            onSkipPrevious = { viewModel.playbackEngine.skipPrevious() },
                            onClose = { viewModel.playbackEngine.stopAndClear() }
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
            visible = isFullPlayerExpanded && playbackState.currentTrack != null,
            enter = slideInVertically(
                animationSpec = tween(300, easing = FastOutSlowInEasing),
                initialOffsetY = { it }
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                animationSpec = tween(250, easing = FastOutSlowInEasing),
                targetOffsetY = { it }
            ) + fadeOut(tween(180))
        ) {
            val activeTrackId = playbackState.currentTrack?.id
            FullPlayerOverlay(
                playbackState = playbackState,
                currentQuality = prefs.audioQuality,
                isLiked = activeTrackId != null && likedTrackIds.contains(activeTrackId),
                isDownloaded = activeTrackId != null && downloadedTrackIds.contains(activeTrackId),
                downloadProgress = activeTrackId?.let { downloadProgress[it] },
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
                    if (downloadedTrackIds.contains(t.id)) {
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
                onStartSleepTimer = { viewModel.playbackEngine.startSleepTimer(it) },
                onSleepEndOfTrack = { viewModel.playbackEngine.setSleepTimerEndOfTrack() },
                onCancelSleepTimer = { viewModel.playbackEngine.cancelSleepTimer() }
            )
        }
    }

    // Track Options Sheet
    optionsTrack?.let { track ->
        val isTrackDownloaded = downloadedTrackIds.contains(track.id)
        TrackOptionsBottomSheet(
            track = track,
            isLiked = likedTrackIds.contains(track.id),
            isDownloaded = isTrackDownloaded,
            downloadProgress = downloadProgress[track.id],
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

/**
 * Sleek centered floating Capsule navigation bar (`CircleShape`) pairing effortlessly
 * below the floating MiniPlayerBar with cover-adaptive frosted glass styling.
 */
@Composable
private fun FloatingNavigationIsland(
    activeTab: MainTab,
    isDarkTheme: Boolean,
    onSelectTab: (MainTab) -> Unit
) {
    val coverPalette = LocalCoverPalette.current
    val capsuleShape = CircleShape
    val capsuleBg = if (isDarkTheme) {
        lerp(Color(0xFF13151C), coverPalette.deepBackdrop, 0.30f).copy(alpha = 0.95f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    }
    val borderBrush = Brush.verticalGradient(
        colors = if (isDarkTheme) {
            listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.05f))
        } else {
            listOf(
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f),
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )
        }
    )
    val selectedColor = if (isDarkTheme) Color.White else MaterialTheme.colorScheme.primary
    val unselectedColor = if (isDarkTheme) Color.White.copy(alpha = 0.50f) else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 18.dp,
                    shape = capsuleShape,
                    ambientColor = Color.Black.copy(alpha = 0.45f),
                    spotColor = Color.Black.copy(alpha = 0.62f)
                )
                .clip(capsuleShape)
                .border(0.75.dp, borderBrush, capsuleShape),
            color = capsuleBg,
            contentColor = if (isDarkTheme) Color.White else MaterialTheme.colorScheme.onSurface,
            shape = capsuleShape
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val label = stringResource(tab.labelRes)
                    val targetPillBg = if (selected) {
                        if (isDarkTheme) lerp(Color.White.copy(alpha = 0.14f), coverPalette.accent.copy(alpha = 0.28f), 0.45f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    } else {
                        Color.Transparent
                    }
                    val pillBg by animateColorAsState(
                        targetValue = targetPillBg,
                        animationSpec = tween(220),
                        label = "nav_pill_bg"
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (selected) selectedColor else unselectedColor,
                        animationSpec = tween(200),
                        label = "nav_icon_tint"
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 0.96f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                        label = "nav_icon_scale"
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(pillBg)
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
                            modifier = Modifier
                                .size(21.dp)
                                .scale(iconScale)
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

/**
 * Crown emblem + Owner's Vibe wordmark linked by a smooth GPU-animated golden glow line
 * sweeping continuously from the crown edge across the brand title.
 */
@Composable
private fun OwnerBrandTitle(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "crown_brand_glow")
    val beamProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "glow_beam_progress"
    )
    val crownPulse by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "crown_aura_pulse"
    )

    val goldBright = Color(0xFFFFE594)
    val goldMid = Color(0xFFF6B93B)
    val goldDeep = Color(0xFFD98E14)
    val cyanSonic = Color(0xFF00E5FF)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(41.dp)
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                goldBright.copy(alpha = 0.42f * crownPulse),
                                cyanSonic.copy(alpha = 0.16f * crownPulse),
                                Color.Transparent
                            ),
                            center = center,
                            radius = size.maxDimension * 0.74f
                        )
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .shadow(
                        elevation = 9.dp,
                        shape = RoundedCornerShape(13.dp),
                        ambientColor = goldMid.copy(alpha = 0.48f),
                        spotColor = goldDeep.copy(alpha = 0.62f)
                    )
                    .clip(RoundedCornerShape(13.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF171A28),
                                Color(0xFF0F111A),
                                Color(0xFF1E170B)
                            )
                        )
                    )
                    .border(
                        width = 1.25.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                goldBright.copy(alpha = 0.95f),
                                goldMid.copy(alpha = 0.80f),
                                cyanSonic.copy(alpha = 0.55f),
                                goldDeep.copy(alpha = 0.85f)
                            )
                        ),
                        shape = RoundedCornerShape(13.dp)
                    )
                    .testTag("top_left_crown_logo"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_owner_crown),
                    contentDescription = "Owner's Vibe Crown Logo",
                    tint = Color.Unspecified,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .padding(start = 2.dp)
                .width(IntrinsicSize.Max)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.35).sp
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp)
            )

            // Animated glow line flowing from the Crown edge seamlessly underneath "Owner's Vibe"
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
            ) {
                val cy = size.height / 2f
                val w = size.width

                // Subtle persistent gold-to-accent bridge rail starting right next to the crown
                drawLine(
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to goldBright.copy(alpha = 0.65f),
                            0.35f to goldMid.copy(alpha = 0.36f),
                            0.75f to accentColor.copy(alpha = 0.25f),
                            1.0f to Color.Transparent
                        )
                    ),
                    start = Offset(0f, cy),
                    end = Offset(w, cy),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Smooth sweeping glow comet originating at the crown (x = 0) and gliding across Owner's Vibe
                val headX = (beamProgress * (w + 24.dp.toPx())) - 8.dp.toPx()
                val tailSpan = w * 0.42f
                val tailStartX = (headX - tailSpan).coerceAtLeast(0f)
                val clampedEndX = headX.coerceIn(0f, w)

                // Smooth fade in/out envelope so the loop has zero flicker
                val envelope = kotlin.math.sin(beamProgress * Math.PI).toFloat().coerceIn(0f, 1f)

                if (clampedEndX > tailStartX) {
                    // Outer soft bloom
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                goldMid.copy(alpha = 0.42f * envelope),
                                goldBright.copy(alpha = 0.72f * envelope)
                            ),
                            startX = tailStartX,
                            endX = clampedEndX
                        ),
                        start = Offset(tailStartX, cy),
                        end = Offset(clampedEndX, cy),
                        strokeWidth = 4.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    // Bright crisp inner beam
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                goldBright.copy(alpha = 0.85f * envelope),
                                Color.White.copy(alpha = 0.95f * envelope)
                            ),
                            startX = tailStartX,
                            endX = clampedEndX
                        ),
                        start = Offset(tailStartX, cy),
                        end = Offset(clampedEndX, cy),
                        strokeWidth = 1.8.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                // Origin spark anchored at crown right edge
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.85f * crownPulse),
                            goldBright.copy(alpha = 0.48f * crownPulse),
                            Color.Transparent
                        ),
                        center = Offset(1.5.dp.toPx(), cy),
                        radius = 4.dp.toPx()
                    ),
                    radius = 4.dp.toPx(),
                    center = Offset(1.5.dp.toPx(), cy)
                )
            }

            Text(
                text = "HI-RES AUDIO",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.86f),
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

