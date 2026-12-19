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
import androidx.compose.animation.scaleOut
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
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
            val activeArtworkUrl by viewModel.activeArtworkUrl.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                viewModel.playbackEngine.appCloseEvents.collect {
                    closeActivityCleanly()
                }
            }

            SonoraTheme(
                themeMode = prefs.themeMode,
                amoledBlack = prefs.amoledBlack,
                dynamicColor = prefs.dynamicColor,
                coverAdaptiveTheme = prefs.coverAdaptiveTheme,
                auraModeEnabled = prefs.auraModeEnabled,
                activeArtworkUrl = activeArtworkUrl
            ) {
                SonoraAppRoot(viewModel = viewModel)
            }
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
    val perf = com.example.util.LocalPerformanceProfile.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val activeTrackId by viewModel.activeTrackId.collectAsStateWithLifecycle()
    val activeArtworkUrl by viewModel.activeArtworkUrl.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlayingFlow.collectAsStateWithLifecycle()
    val hasMiniPlayer by viewModel.hasActiveTrack.collectAsStateWithLifecycle()
    val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()

    var activeTab by remember { mutableStateOf(MainTab.HOME) }
    val backStack = remember { mutableStateListOf<AppScreen>(AppScreen.RootTabs) }
    val currentScreen = backStack.lastOrNull() ?: AppScreen.RootTabs

    var isFullPlayerExpanded by remember { mutableStateOf(false) }
    var showOpeningSplash by rememberSaveable { mutableStateOf(true) }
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

    val coverPalette = LocalCoverPalette.current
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

        val listBottomPadding = PaddingValues(
            bottom = navBarBottomInset + when {
                showFloatingNavDock && hasMiniPlayer -> 186.dp
                showFloatingNavDock -> 104.dp
                hasMiniPlayer -> 116.dp
                else -> 28.dp
            }
        )

        // Dynamix-inspired blurred cover-art ambient wash across top of the app.
        // Skip the blurred AsyncImage completely on Android < 12 and low-RAM phones (the lightweight
        // drawBehind radial gradient below already renders the adaptive cover glow at near-zero cost!).
        val activeArtModel = remember(activeArtworkUrl, perf.backdropBlurSourcePx) {
            com.example.util.ArtworkUrlHelper.toCoilModel(activeArtworkUrl, perf.backdropBlurSourcePx)
        }
        if (prefs.coverAdaptiveTheme && activeArtModel != null) {
            // Skip expensive RenderEffect blur on low-RAM phones AND in Aura Mode (which uses fast GPU obsidian aurora gradients)
            if (perf.supportsCheapBlur && !prefs.auraModeEnabled) {
                val bgRequest = remember(activeArtModel, context, perf.backdropBlurSourcePx) {
                    ImageRequest.Builder(context)
                        .data(activeArtModel)
                        .crossfade(350)
                        .size(perf.backdropBlurSourcePx)
                        .build()
                }
                AsyncImage(
                    model = bgRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .blur(72.dp)
                        .alpha(if (isDarkTheme) (if (prefs.amoledBlack) 0.22f else 0.30f) else 0.16f)
                )
            }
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

        // Whole-UI Aura Mode ambient atmospheric mist (subtle blurred aurora wash across top & bottom)
        if (prefs.auraModeEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF38E8FF).copy(alpha = if (isDarkTheme) 0.14f else 0.08f),
                                    Color(0xFF2979FF).copy(alpha = if (isDarkTheme) 0.08f else 0.04f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.16f, size.height * 0.04f),
                                radius = size.width * 0.78f
                            )
                        )
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF8B5CF6).copy(alpha = if (isDarkTheme) 0.11f else 0.06f),
                                    Color(0xFFFF4D6D).copy(alpha = if (isDarkTheme) 0.06f else 0.03f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.86f, size.height * 0.14f),
                                radius = size.width * 0.72f
                            )
                        )
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF2979FF).copy(alpha = if (isDarkTheme) 0.12f else 0.05f),
                                    Color(0xFF2EE6A8).copy(alpha = if (isDarkTheme) 0.06f else 0.02f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.50f, size.height * 0.96f),
                                radius = size.width * 0.85f
                            )
                        )
                    }
            )
        }

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail && currentScreen == AppScreen.RootTabs) {
                NavigationRail(
                    containerColor = if (prefs.auraModeEnabled && isDarkTheme) {
                        Color(0xFF060911)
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
                                    OwnerBrandTitle(
                                        accentColor = coverPalette.accent,
                                        isPlaying = isPlaying,
                                        auraModeEnabled = prefs.auraModeEnabled,
                                        onToggleAuraMode = viewModel::toggleAuraMode
                                    )
                                },
                                actions = {
                                    val actionBorderBrush = if (prefs.auraModeEnabled) {
                                        Brush.linearGradient(
                                            colors = listOf(
                                                Color(0xFF38E8FF).copy(alpha = 0.62f),
                                                Color(0xFF2979FF).copy(alpha = 0.45f),
                                                Color(0xFF8B5CF6).copy(alpha = 0.50f)
                                            )
                                        )
                                    } else {
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.24f),
                                                coverPalette.accent.copy(alpha = 0.16f)
                                            )
                                        )
                                    }
                                    val actionBg = if (prefs.auraModeEnabled && isDarkTheme) {
                                        Color(0xFF0A101E).copy(alpha = 0.90f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
                                    }
                                    val actionIconTint = if (prefs.auraModeEnabled && isDarkTheme) {
                                        Color(0xFFE6F7FF)
                                    } else {
                                        MaterialTheme.colorScheme.onBackground
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("top_search_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Surface(
                                            onClick = { pushScreen(AppScreen.Search) },
                                            shape = CircleShape,
                                            color = actionBg,
                                            contentColor = actionIconTint,
                                            border = if (isDarkTheme || prefs.auraModeEnabled) {
                                                BorderStroke(0.95.dp, actionBorderBrush)
                                            } else null,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Search,
                                                    contentDescription = stringResource(R.string.action_search),
                                                    tint = actionIconTint,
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
                                            color = actionBg,
                                            contentColor = actionIconTint,
                                            border = if (isDarkTheme || prefs.auraModeEnabled) {
                                                BorderStroke(0.95.dp, actionBorderBrush)
                                            } else null,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Settings,
                                                    contentDescription = stringResource(R.string.action_settings),
                                                    tint = actionIconTint,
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
                                            MainTab.HOME -> {
                                                val homeState by viewModel.homeState.collectAsStateWithLifecycle()
                                                val listenHistory by viewModel.listenHistory.collectAsStateWithLifecycle()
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
                                                    bottomContentPadding = listBottomPadding
                                                )
                                            }

                                            MainTab.TRENDS -> {
                                                val trendsState by viewModel.trendsState.collectAsStateWithLifecycle()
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
                                    val likedTracks by viewModel.likedTracks.collectAsStateWithLifecycle()
                                    val listenHistory by viewModel.listenHistory.collectAsStateWithLifecycle()
                                    val localAudioTracks by viewModel.localAudioTracks.collectAsStateWithLifecycle()
                                    val downloadedTracks by viewModel.downloadedTracks.collectAsStateWithLifecycle()
                                    val bookmarkedPlaylistIds by viewModel.bookmarkedPlaylistIds.collectAsStateWithLifecycle()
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(
                        visible = hasMiniPlayer && !isFullPlayerExpanded,
                        enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(tween(220)),
                        exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(tween(180)),
                        modifier = Modifier.zIndex(1f)
                    ) {
                        val miniPlaybackState by viewModel.miniPlayerMetaState.collectAsStateWithLifecycle()
                        MiniPlayerBar(
                            playbackState = miniPlaybackState,
                            onExpand = { isFullPlayerExpanded = true },
                            onTogglePlayPause = { viewModel.playbackEngine.togglePlayPause() },
                            onSkipNext = { viewModel.playbackEngine.skipNext() },
                            onSkipPrevious = { viewModel.playbackEngine.skipPrevious() },
                            onClose = { viewModel.playbackEngine.stopAndClear() },
                            audioSessionId = miniPlaybackState.audioSessionId,
                            auraModeEnabled = prefs.auraModeEnabled,
                            coverAdaptiveTheme = prefs.coverAdaptiveTheme,
                            progressFlow = viewModel.playbackProgressFlow
                        )
                    }

                    if (showFloatingNavDock) {
                        FloatingNavigationIsland(
                            activeTab = activeTab,
                            isDarkTheme = isDarkTheme,
                            activeArtworkUrl = activeArtworkUrl,
                            activeTrackId = activeTrackId.orEmpty(),
                            onSelectTab = { tab -> activeTab = tab }
                        )
                    }
                }
            }
        }

        // Expandable Full-Screen Audio Player Overlay
        AnimatedVisibility(
            visible = isFullPlayerExpanded && hasMiniPlayer,
            enter = slideInVertically(
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                initialOffsetY = { it }
            ) + fadeIn(tween(220, easing = FastOutSlowInEasing)),
            exit = slideOutVertically(
                animationSpec = tween(250, easing = FastOutSlowInEasing),
                targetOffsetY = { it }
            ) + fadeOut(tween(180))
        ) {
            val fullPlaybackState by viewModel.playbackState.collectAsStateWithLifecycle()
            val fullDownloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
            val fullActiveTrackId = fullPlaybackState.currentTrack?.id
            FullPlayerOverlay(
                playbackEngine = viewModel.playbackEngine,
                playbackState = fullPlaybackState,
                currentQuality = prefs.audioQuality,
                currentFormat = prefs.audioFormat,
                radioAutoplayEnabled = prefs.radioAutoplayEnabled,
                isLiked = fullActiveTrackId != null && likedTrackIds.contains(fullActiveTrackId),
                isDownloaded = fullActiveTrackId != null && downloadedTrackIds.contains(fullActiveTrackId),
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
        val isTrackDownloaded = downloadedTrackIds.contains(track.id)
        val sheetDownloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
        TrackOptionsBottomSheet(
            track = track,
            isLiked = likedTrackIds.contains(track.id),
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

/**
 * Sleek centered floating Capsule navigation bar (`CircleShape`) pairing effortlessly
 * below the floating MiniPlayerBar with matching heavy-blurred music-theme frosted glass.
 */
@Composable
private fun FloatingNavigationIsland(
    activeTab: MainTab,
    isDarkTheme: Boolean,
    activeArtworkUrl: String?,
    activeTrackId: String,
    onSelectTab: (MainTab) -> Unit
) {
    val auraModeEnabled = com.example.ui.theme.LocalAuraModeEnabled.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val coverPalette = LocalCoverPalette.current
    val wavePalette = com.example.ui.player.rememberMusicAdaptiveWavePalette(
        coverPalette = coverPalette,
        isDarkTheme = isDarkTheme
    )
    val capsuleShape = CircleShape
    val borderBrush = if (auraModeEnabled) {
        Brush.horizontalGradient(
            colors = listOf(
                Color(0xFF38E8FF).copy(alpha = 0.56f),
                Color(0xFF2979FF).copy(alpha = 0.52f),
                Color(0xFF8B5CF6).copy(alpha = 0.52f),
                Color(0xFFFF4D6D).copy(alpha = 0.44f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.28f),
                wavePalette.wavePrimary.copy(alpha = 0.24f),
                Color.White.copy(alpha = 0.08f)
            )
        )
    }
    val selectedColor = if (auraModeEnabled) Color(0xFF9BF3FF) else Color.White
    val unselectedColor = Color.White.copy(alpha = if (auraModeEnabled) 0.66f else 0.62f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (!perf.isLowRamDevice) {
                        Modifier.shadow(
                            elevation = if (auraModeEnabled) 22.dp else 14.dp,
                            shape = capsuleShape,
                            ambientColor = if (auraModeEnabled) {
                                Color(0xFF2979FF).copy(alpha = 0.55f)
                            } else {
                                wavePalette.outerShadowGlow.copy(alpha = 0.28f)
                            },
                            spotColor = Color.Black.copy(alpha = 0.72f)
                        )
                    } else Modifier
                )
                .clip(capsuleShape)
                .border(1.0.dp, borderBrush, capsuleShape),
            color = if (auraModeEnabled) Color(0xFF060911).copy(alpha = 0.96f) else Color(0xFF0B0F18).copy(alpha = 0.94f),
            contentColor = Color.White,
            shape = capsuleShape
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        if (auraModeEnabled) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color(0xFF38E8FF).copy(alpha = 0.20f),
                                        Color(0xFF2979FF).copy(alpha = 0.14f),
                                        Color.Transparent
                                    ),
                                    center = Offset(size.width * 0.28f, size.height * 0.96f),
                                    radius = size.width * 0.55f
                                )
                            )
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color(0xFF8B5CF6).copy(alpha = 0.18f),
                                        Color(0xFFFF4D6D).copy(alpha = 0.10f),
                                        Color.Transparent
                                    ),
                                    center = Offset(size.width * 0.74f, size.height * 0.96f),
                                    radius = size.width * 0.55f
                                )
                            )
                        } else {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        wavePalette.wavePrimary.copy(alpha = 0.14f),
                                        Color.Transparent
                                    ),
                                    center = Offset(size.width * 0.5f, size.height * 0.9f),
                                    radius = size.width * 0.75f
                                )
                            )
                        }
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.White.copy(alpha = 0.12f),
                                    0.28f to Color.White.copy(alpha = 0.03f),
                                    1.0f to Color.Transparent
                                )
                            )
                        )
                    }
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
                        val targetPillBg = when {
                            selected && auraModeEnabled -> Color(0xFF2979FF).copy(alpha = 0.34f)
                            selected -> wavePalette.wavePrimary.copy(alpha = 0.42f)
                            else -> Color.Transparent
                        }
                        val targetTint = if (selected) selectedColor else unselectedColor
                        val pillBg = if (perf.isLowRamDevice) {
                            targetPillBg
                        } else {
                            animateColorAsState(
                                targetValue = targetPillBg,
                                animationSpec = tween(220),
                                label = "nav_pill_bg"
                            ).value
                        }
                        val iconTint = if (perf.isLowRamDevice) {
                            targetTint
                        } else {
                            animateColorAsState(
                                targetValue = targetTint,
                                animationSpec = tween(200),
                                label = "nav_icon_tint"
                            ).value
                        }
                        val iconScale = if (perf.isLowRamDevice) {
                            if (selected) 1.06f else 1.0f
                        } else {
                            animateFloatAsState(
                                targetValue = if (selected) 1.10f else 0.95f,
                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                label = "nav_icon_scale"
                            ).value
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(CircleShape)
                                .background(pillBg)
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            width = 0.9.dp,
                                            brush = if (auraModeEnabled) {
                                                Brush.horizontalGradient(
                                                    listOf(
                                                        Color(0xFF38E8FF).copy(alpha = 0.75f),
                                                        Color(0xFF2979FF).copy(alpha = 0.62f),
                                                        Color(0xFF8B5CF6).copy(alpha = 0.65f)
                                                    )
                                                )
                                            } else {
                                                Brush.verticalGradient(
                                                    listOf(
                                                        Color.White.copy(alpha = 0.48f),
                                                        wavePalette.crystalRim.copy(alpha = 0.40f)
                                                    )
                                                )
                                            },
                                            shape = CircleShape
                                        )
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
                                modifier = Modifier
                                    .size(21.dp)
                                    .then(if (iconScale != 1f) Modifier.scale(iconScale) else Modifier)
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
}

