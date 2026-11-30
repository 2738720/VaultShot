package com.example.ui.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.AppContainer
import com.example.ui.screens.CleanupQueueScreen
import com.example.ui.screens.CompareScreen
import com.example.ui.screens.DetailScreen
import com.example.ui.screens.DuplicatesScreen
import com.example.ui.screens.ExpiringScreen
import com.example.ui.screens.LockboxScreen
import com.example.ui.screens.ModelManagerScreen
import com.example.ui.screens.RedactionEditorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SmartCropScreen
import com.example.ui.screens.SmartTranslateScreen
import com.example.ui.screens.TranslationLanguagesScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.viewmodel.CleanupQueueViewModel
import com.example.ui.viewmodel.CompareViewModel
import com.example.ui.viewmodel.DetailViewModel
import com.example.ui.viewmodel.DuplicatesViewModel
import com.example.ui.viewmodel.ExpiringViewModel
import com.example.ui.viewmodel.LockboxViewModel
import com.example.ui.viewmodel.ModelManagerViewModel
import com.example.ui.viewmodel.RedactionViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.data.repository.ScreenshotRepository
import com.example.domain.intents.IncomingSystemIntent
import com.example.domain.media.MediaClipboardHelper
import com.example.ui.components.AppUpdateDialogHost
import com.example.ui.components.SaveSharedMediaSheet
import com.example.ui.screens.MediaPickerScreen
import com.example.ui.screens.MonitoredFoldersScreen
import com.example.ui.screens.PhotoStudioScreen
import com.example.ui.screens.VideoStudioScreen
import com.example.ui.viewmodel.MonitoredFoldersViewModel
import com.example.ui.viewmodel.PhotoStudioViewModel
import com.example.ui.viewmodel.SmartCropViewModel
import com.example.ui.viewmodel.SmartTranslateViewModel
import com.example.ui.viewmodel.TranslationLanguagesViewModel
import com.example.ui.viewmodel.VaultViewModel
import com.example.ui.viewmodel.VideoStudioViewModel
import com.example.widget.WidgetDeepLinkRequest
import com.example.widget.WidgetDeepLinkTarget
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object VaultRoute

@Serializable
data object ExpiringRoute

@Serializable
data object LockboxRoute

@Serializable
data object SettingsRoute

@Serializable
data object ModelsRoute

@Serializable
data object TranslationLanguagesRoute

@Serializable
data object MonitoredFoldersRoute

@Serializable
data class DetailRoute(val screenshotId: Long)

@Serializable
data class RedactionRoute(val screenshotId: Long)

@Serializable
data class SmartCropRoute(val screenshotId: Long)

@Serializable
data class SmartTranslateRoute(val screenshotId: Long)

@Serializable
data class PhotoStudioRoute(val screenshotId: Long)

@Serializable
data class VideoStudioRoute(val screenshotId: Long)

@Serializable
data object CleanupQueueRoute

@Serializable
data object DuplicatesRoute

@Serializable
data class CompareRoute(val idsCsv: String)

private data class TopLevelDestination(
    val label: String,
    val route: Any,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_LEVEL_DESTINATIONS = listOf(
    TopLevelDestination(
        label = "Vault",
        route = VaultRoute,
        selectedIcon = Icons.Rounded.PhotoLibrary,
        unselectedIcon = Icons.Outlined.PhotoLibrary,
        testTag = "nav_tab_vault"
    ),
    TopLevelDestination(
        label = "Expiring",
        route = ExpiringRoute,
        selectedIcon = Icons.Rounded.Schedule,
        unselectedIcon = Icons.Outlined.Schedule,
        testTag = "nav_tab_expiring"
    ),
    TopLevelDestination(
        label = "Lockbox",
        route = LockboxRoute,
        selectedIcon = Icons.Rounded.Lock,
        unselectedIcon = Icons.Outlined.Lock,
        testTag = "nav_tab_lockbox"
    ),
    TopLevelDestination(
        label = "Settings",
        route = SettingsRoute,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings"
    )
)

@Composable
fun VaultShotApp(
    container: AppContainer,
    deepLinkRequest: WidgetDeepLinkRequest? = null,
    onConsumeDeepLink: () -> Unit = {},
    incomingSystemIntent: IncomingSystemIntent? = null,
    onConsumeSystemIntent: () -> Unit = {},
    onReturnPickedMedia: (List<Uri>) -> Unit = {},
    onCancelPicker: () -> Unit = {}
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    var searchFocusNonce by remember { mutableIntStateOf(0) }

    var activePickerRequest by remember { mutableStateOf<IncomingSystemIntent.PickMedia?>(null) }
    var activeShareRequest by remember { mutableStateOf<IncomingSystemIntent.ShareToVault?>(null) }
    var isSavingSharedMedia by remember { mutableStateOf(false) }

    val expiringItems by container.repository.expiringScreenshots
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val cleanupItems by container.repository.cleanupCandidates
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val nowMillis = System.currentTimeMillis()
    val upcomingCount = expiringItems.count { (it.expirationDateMillis ?: 0L) >= nowMillis } +
        cleanupItems.count { it.isReadyForCleanup(nowMillis) }

    val showChrome = currentDestination == null ||
        currentDestination.hasRoute<VaultRoute>() ||
        currentDestination.hasRoute<ExpiringRoute>() ||
        currentDestination.hasRoute<LockboxRoute>() ||
        currentDestination.hasRoute<SettingsRoute>()

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val rootUpdateSnackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        container.updateManager.checkForUpdateOnStartupIfEnabled()
    }

    LaunchedEffect(container.updateManager) {
        container.updateManager.statusMessages.collect { msg ->
            val onSettings = navController.currentBackStackEntry?.destination?.hasRoute<SettingsRoute>() == true
            if (!onSettings) {
                rootUpdateSnackbarHostState.showSnackbar(msg)
            }
        }
    }

    LaunchedEffect(deepLinkRequest?.nonce) {
        val request = deepLinkRequest ?: return@LaunchedEffect
        when (request.target) {
            WidgetDeepLinkTarget.OPEN_SEARCH -> {
                navigateTopLevel(VaultRoute)
                searchFocusNonce += 1
            }

            WidgetDeepLinkTarget.OPEN_LOCKBOX -> {
                navigateTopLevel(LockboxRoute)
            }

            WidgetDeepLinkTarget.OPEN_EXPIRING -> {
                navigateTopLevel(ExpiringRoute)
            }

            WidgetDeepLinkTarget.OPEN_DETAIL -> {
                val id = request.screenshotId
                if (id != null && id > 0L) {
                    container.repository.setDetailBrowseIds(emptyList())
                    navController.navigate(DetailRoute(id))
                }
            }

            WidgetDeepLinkTarget.OPEN_SHARE_SAFE -> {
                val id = request.screenshotId
                if (id != null && id > 0L) {
                    navController.navigate(RedactionRoute(id))
                }
            }

            WidgetDeepLinkTarget.OPEN_SMART_CROP -> {
                val id = request.screenshotId
                if (id != null && id > 0L) {
                    navController.navigate(SmartCropRoute(id))
                }
            }

            WidgetDeepLinkTarget.COPY_LATEST_MEDIA -> {
                val id = request.screenshotId
                if (id != null && id > 0L) {
                    val items = container.repository.getScreenshotsByIds(listOf(id))
                    val targetItem = items.firstOrNull()
                    if (targetItem != null) {
                        val copied = MediaClipboardHelper.copyMediaToClipboard(
                            context,
                            listOf(targetItem)
                        )
                        val msg = if (copied > 0) {
                            "Copied latest item to clipboard"
                        } else {
                            "Unable to copy latest item"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                    container.repository.setDetailBrowseIds(emptyList())
                    navController.navigate(DetailRoute(id))
                }
            }
        }
        onConsumeDeepLink()
    }

    LaunchedEffect(incomingSystemIntent?.nonce) {
        val sysIntent = incomingSystemIntent ?: return@LaunchedEffect
        when (sysIntent) {
            is IncomingSystemIntent.ViewMedia -> {
                activePickerRequest = null
                val resolved = container.repository.resolveOrCreateExternalViewItem(
                    uri = sysIntent.uri,
                    mimeType = sysIntent.mimeType
                )
                if (resolved.id == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID) {
                    container.repository.setDetailBrowseIds(listOf(resolved.id))
                } else {
                    container.repository.setDetailBrowseIds(emptyList())
                }
                navController.navigate(DetailRoute(resolved.id)) {
                    launchSingleTop = true
                }
                onConsumeSystemIntent()
            }

            is IncomingSystemIntent.PickMedia -> {
                activePickerRequest = sysIntent
                onConsumeSystemIntent()
            }

            is IncomingSystemIntent.ShareToVault -> {
                activePickerRequest = null
                activeShareRequest = sysIntent
                onConsumeSystemIntent()
            }
        }
    }

    // Dedicated clean Picker Mode for ACTION_PICK / ACTION_GET_CONTENT
    val pickerMode = activePickerRequest
    if (pickerMode != null) {
        MediaPickerScreen(
            repository = container.repository,
            allowMultiple = pickerMode.allowMultiple,
            mimeType = pickerMode.mimeType,
            onMediaPicked = { uris ->
                activePickerRequest = null
                onReturnPickedMedia(uris)
            },
            onCancel = {
                activePickerRequest = null
                onCancelPicker()
            }
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail && showChrome) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    TOP_LEVEL_DESTINATIONS.forEach { dest ->
                        val selected = currentDestination?.hasRoute(dest.route::class) == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(dest.route) },
                            icon = {
                                NavItemIcon(
                                    dest = dest,
                                    selected = selected,
                                    upcomingCount = upcomingCount
                                )
                            },
                            label = { Text(dest.label) },
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (!useRail && showChrome) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            tonalElevation = 4.dp
                        ) {
                            TOP_LEVEL_DESTINATIONS.forEach { dest ->
                                val selected = currentDestination?.hasRoute(dest.route::class) == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(dest.route) },
                                    icon = {
                                        NavItemIcon(
                                            dest = dest,
                                            selected = selected,
                                            upcomingCount = upcomingCount
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = dest.label,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = VaultRoute,
                    enterTransition = { fadeIn() },
                    exitTransition = { fadeOut() },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    composable<VaultRoute> {
                        val vm: VaultViewModel = viewModel(
                            factory = VaultViewModel.Factory(container.repository)
                        )
                        VaultScreen(
                            viewModel = vm,
                            onScreenshotClick = { id ->
                                container.repository.setDetailBrowseIds(
                                    vm.uiState.value.screenshots.map { it.id }
                                )
                                navController.navigate(DetailRoute(id))
                            },
                            onOpenModelManager = {
                                navController.navigate(ModelsRoute)
                            },
                            onCompareItems = { ids ->
                                if (ids.size >= 2) {
                                    navController.navigate(CompareRoute(ids.joinToString(",")))
                                }
                            },
                            searchFocusNonce = searchFocusNonce
                        )
                    }

                    composable<ExpiringRoute> {
                        val vm: ExpiringViewModel = viewModel(
                            factory = ExpiringViewModel.Factory(container.repository)
                        )
                        ExpiringScreen(
                            viewModel = vm,
                            onScreenshotClick = { id ->
                                val orderedIds = (vm.uiState.value.upcomingItems + vm.uiState.value.expiredItems)
                                    .map { it.id }
                                container.repository.setDetailBrowseIds(orderedIds)
                                navController.navigate(DetailRoute(id))
                            },
                            onOpenCleanupQueue = {
                                navController.navigate(CleanupQueueRoute)
                            },
                            onOpenDuplicates = {
                                navController.navigate(DuplicatesRoute)
                            }
                        )
                    }

                    composable<CleanupQueueRoute> {
                        val vm: CleanupQueueViewModel = viewModel(
                            factory = CleanupQueueViewModel.Factory(container.repository)
                        )
                        CleanupQueueScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<DuplicatesRoute> {
                        val vm: DuplicatesViewModel = viewModel(
                            factory = DuplicatesViewModel.Factory(container.repository)
                        )
                        DuplicatesScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<LockboxRoute> {
                        val vm: LockboxViewModel = viewModel(
                            factory = LockboxViewModel.Factory(container.repository)
                        )
                        LockboxScreen(
                            viewModel = vm,
                            onItemClick = { id ->
                                container.repository.setDetailBrowseIds(
                                    vm.uiState.value.lockedItems.map { it.id }
                                )
                                navController.navigate(DetailRoute(id))
                            },
                            onShareSafeClick = { id ->
                                navController.navigate(RedactionRoute(id))
                            }
                        )
                    }

                    composable<SettingsRoute> {
                        val vm: SettingsViewModel = viewModel(
                            factory = SettingsViewModel.Factory(
                                repository = container.repository,
                                updateManager = container.updateManager
                            )
                        )
                        SettingsScreen(
                            viewModel = vm,
                            onOpenModelManager = {
                                navController.navigate(ModelsRoute)
                            },
                            onOpenTranslationLanguages = {
                                navController.navigate(TranslationLanguagesRoute)
                            },
                            onOpenMonitoredFolders = {
                                navController.navigate(MonitoredFoldersRoute)
                            }
                        )
                    }

                    composable<MonitoredFoldersRoute> {
                        val vm: MonitoredFoldersViewModel = viewModel(
                            factory = MonitoredFoldersViewModel.Factory(container.repository)
                        )
                        MonitoredFoldersScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<TranslationLanguagesRoute> {
                        val vm: TranslationLanguagesViewModel = viewModel(
                            factory = TranslationLanguagesViewModel.Factory(container.repository)
                        )
                        TranslationLanguagesScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<ModelsRoute> {
                        val appContext = LocalContext.current.applicationContext
                        val vm: ModelManagerViewModel = viewModel(
                            factory = ModelManagerViewModel.Factory(
                                appContext = appContext,
                                repository = container.repository,
                                capabilityDetector = container.deviceCapabilityDetector
                            )
                        )
                        ModelManagerScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onStartIndexingAfterSetup = { navController.popBackStack() }
                        )
                    }

                    composable<DetailRoute> { entry ->
                        val route = entry.toRoute<DetailRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val vm: DetailViewModel = viewModel(
                            key = "detail_${route.screenshotId}",
                            factory = DetailViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository
                            )
                        )
                        DetailScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onEditPhoto = { activeId ->
                                navController.navigate(PhotoStudioRoute(activeId))
                            },
                            onEditVideo = { activeId ->
                                navController.navigate(VideoStudioRoute(activeId))
                            },
                            onShareSafe = { activeId ->
                                navController.navigate(RedactionRoute(activeId))
                            },
                            onSmartCrop = { activeId ->
                                navController.navigate(SmartCropRoute(activeId))
                            },
                            onSmartTranslate = { activeId ->
                                navController.navigate(SmartTranslateRoute(activeId))
                            },
                            onOpenModelManager = {
                                navController.navigate(ModelsRoute)
                            }
                        )
                    }

                    composable<CompareRoute> { entry ->
                        val route = entry.toRoute<CompareRoute>()
                        val ids = route.idsCsv.split(",").mapNotNull { it.trim().toLongOrNull() }
                        val vm: CompareViewModel = viewModel(
                            key = "compare_${route.idsCsv}",
                            factory = CompareViewModel.Factory(
                                itemIds = ids,
                                repository = container.repository
                            )
                        )
                        CompareScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenItem = { id ->
                                container.repository.setDetailBrowseIds(ids)
                                navController.navigate(DetailRoute(id))
                            },
                            onOpenModelManager = {
                                navController.navigate(ModelsRoute)
                            }
                        )
                    }

                    composable<RedactionRoute> { entry ->
                        val route = entry.toRoute<RedactionRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val vm: RedactionViewModel = viewModel(
                            key = "redaction_${route.screenshotId}",
                            factory = RedactionViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository,
                                ocrEngine = container.ocrEngine
                            )
                        )
                        RedactionEditorScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenSmartCrop = {
                                navController.navigate(SmartCropRoute(route.screenshotId))
                            }
                        )
                    }

                    composable<SmartCropRoute> { entry ->
                        val route = entry.toRoute<SmartCropRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val vm: SmartCropViewModel = viewModel(
                            key = "smart_crop_${route.screenshotId}",
                            factory = SmartCropViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository,
                                ocrEngine = container.ocrEngine
                            )
                        )
                        SmartCropScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<SmartTranslateRoute> { entry ->
                        val route = entry.toRoute<SmartTranslateRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val vm: SmartTranslateViewModel = viewModel(
                            key = "smart_translate_${route.screenshotId}",
                            factory = SmartTranslateViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository,
                                ocrEngine = container.ocrEngine
                            )
                        )
                        SmartTranslateScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<PhotoStudioRoute> { entry ->
                        val route = entry.toRoute<PhotoStudioRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val vm: PhotoStudioViewModel = viewModel(
                            key = "photo_studio_${route.screenshotId}",
                            factory = PhotoStudioViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository
                            )
                        )
                        PhotoStudioScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenModelManager = {
                                navController.navigate(ModelsRoute)
                            },
                            onSavedNewCopy = { savedId ->
                                container.repository.setDetailBrowseIds(listOf(savedId))
                                navController.navigate(DetailRoute(savedId)) {
                                    popUpTo<PhotoStudioRoute> { inclusive = true }
                                }
                            }
                        )
                    }

                    composable<VideoStudioRoute> { entry ->
                        val route = entry.toRoute<VideoStudioRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val vm: VideoStudioViewModel = viewModel(
                            key = "video_studio_${route.screenshotId}",
                            factory = VideoStudioViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository
                            )
                        )
                        VideoStudioScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onExportedNewVideo = { savedId ->
                                container.repository.setDetailBrowseIds(listOf(savedId))
                                navController.navigate(DetailRoute(savedId)) {
                                    popUpTo<VideoStudioRoute> { inclusive = true }
                                }
                            }
                        )
                    }
                }
            }
        }

        // Quick "Save to VaultShot" bottom sheet for ACTION_SEND / ACTION_SEND_MULTIPLE
        val shareRequest = activeShareRequest
        if (shareRequest != null) {
            SaveSharedMediaSheet(
                uris = shareRequest.uris,
                initialNote = shareRequest.sharedText.orEmpty(),
                isSaving = isSavingSharedMedia,
                onSave = { category, note, selfDestruct ->
                    if (!isSavingSharedMedia) {
                        isSavingSharedMedia = true
                        coroutineScope.launch {
                            try {
                                val savedIds = container.repository.saveSharedMediaToVault(
                                    uris = shareRequest.uris,
                                    category = category,
                                    customNote = note,
                                    selfDestructPreset = selfDestruct
                                )
                                activeShareRequest = null
                                if (savedIds.isNotEmpty()) {
                                    val msg = if (savedIds.size == 1) {
                                        "Saved & indexed in VaultShot"
                                    } else {
                                        "Saved & indexed ${savedIds.size} items in VaultShot"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    if (savedIds.size == 1) {
                                        container.repository.setDetailBrowseIds(savedIds)
                                        navController.navigate(DetailRoute(savedIds.first()))
                                    } else {
                                        navigateTopLevel(VaultRoute)
                                    }
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Unable to save shared media",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            } finally {
                                isSavingSharedMedia = false
                            }
                        }
                    }
                },
                onDismiss = {
                    if (!isSavingSharedMedia) {
                        activeShareRequest = null
                    }
                }
            )
        }

        // Optional in-app GitHub Releases updater dialogs (update prompt, progress, install permission)
        AppUpdateDialogHost(updateManager = container.updateManager)

        SnackbarHost(
            hostState = rootUpdateSnackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (!useRail && showChrome) 88.dp else 16.dp)
        )
    }
}

@Composable
private fun NavItemIcon(
    dest: TopLevelDestination,
    selected: Boolean,
    upcomingCount: Int
) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    if (dest.route == ExpiringRoute && upcomingCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ) {
                    Text(if (upcomingCount > 9) "9+" else upcomingCount.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = dest.label)
        }
    } else {
        Icon(imageVector = icon, contentDescription = dest.label)
    }
}
