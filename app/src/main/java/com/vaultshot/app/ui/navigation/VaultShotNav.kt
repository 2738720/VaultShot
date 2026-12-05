package com.vaultshot.app.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.vaultshot.app.AppContainer
import com.vaultshot.app.domain.cleanup.SmartCleanupResult
import com.vaultshot.app.ui.screens.CleanupScreen
import com.vaultshot.app.ui.screens.CompareScreen
import com.vaultshot.app.ui.screens.DetailScreen
import com.vaultshot.app.ui.screens.LockboxScreen
import com.vaultshot.app.ui.screens.RedactionEditorScreen
import com.vaultshot.app.ui.screens.SettingsScreen
import com.vaultshot.app.ui.screens.SmartCropScreen
import com.vaultshot.app.ui.screens.SmartTranslateScreen
import com.vaultshot.app.ui.screens.TranslationLanguagesScreen
import com.vaultshot.app.ui.screens.VaultScreen
import com.vaultshot.app.ui.viewmodel.CleanupSectionTab
import com.vaultshot.app.ui.viewmodel.CleanupViewModel
import com.vaultshot.app.ui.viewmodel.CompareViewModel
import com.vaultshot.app.ui.viewmodel.DetailViewModel
import com.vaultshot.app.ui.viewmodel.LockboxViewModel
import com.vaultshot.app.ui.viewmodel.RedactionViewModel
import com.vaultshot.app.ui.viewmodel.SettingsViewModel
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.intents.IncomingSystemIntent
import com.vaultshot.app.domain.media.MediaClipboardHelper
import com.vaultshot.app.ui.components.AppUpdateDialogHost
import com.vaultshot.app.ui.components.SaveSharedMediaSheet
import com.vaultshot.app.ui.screens.ArchivedScreen
import com.vaultshot.app.ui.screens.CloudBackupScreen
import com.vaultshot.app.ui.screens.MediaPickerScreen
import com.vaultshot.app.ui.screens.MonitoredFoldersScreen
import com.vaultshot.app.ui.screens.PersonClusterDetailScreen
import com.vaultshot.app.ui.screens.PhotoStudioScreen
import com.vaultshot.app.ui.screens.SpaceSaverScreen
import com.vaultshot.app.ui.screens.TrashScreen
import com.vaultshot.app.ui.screens.VideoStudioScreen
import com.vaultshot.app.ui.viewmodel.ArchivedViewModel
import com.vaultshot.app.ui.viewmodel.CloudBackupViewModel
import com.vaultshot.app.ui.viewmodel.MonitoredFoldersViewModel
import com.vaultshot.app.ui.viewmodel.PersonClusterDetailViewModel
import com.vaultshot.app.ui.viewmodel.PhotoStudioViewModel
import com.vaultshot.app.ui.viewmodel.SmartCropViewModel
import com.vaultshot.app.ui.viewmodel.SmartTranslateViewModel
import com.vaultshot.app.ui.viewmodel.SpaceSaverViewModel
import com.vaultshot.app.ui.viewmodel.TranslationLanguagesViewModel
import com.vaultshot.app.ui.viewmodel.TrashViewModel
import com.vaultshot.app.ui.viewmodel.VaultViewModel
import com.vaultshot.app.ui.viewmodel.VideoStudioViewModel
import com.vaultshot.app.widget.WidgetDeepLinkRequest
import com.vaultshot.app.widget.WidgetDeepLinkTarget
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * Extra bottom content padding provided to top-level screens when the floating
 * bottom navigation pill overlays the scrolling gallery/lists.
 */
val LocalBottomNavContentPadding = compositionLocalOf<Dp> { 0.dp }

@Serializable
data object VaultRoute

@Serializable
data object CleanupRoute

@Serializable
data object LockboxRoute

@Serializable
data object SettingsRoute

@Serializable
data object TranslationLanguagesRoute

@Serializable
data object MonitoredFoldersRoute

@Serializable
data class DetailRoute(
    val screenshotId: Long,
    val swipeLockedIdsCsv: String = "",
    val initialTimestampMs: Long = -1L
)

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
data object SmartCleanupRoute

@Serializable
data object ArchivedRoute

@Serializable
data object TrashRoute

@Serializable
data object SpaceSaverRoute

@Serializable
data object CloudBackupRoute

@Serializable
data class CompareRoute(val idsCsv: String)

@Serializable
data class PersonClusterDetailRoute(val clusterId: Long)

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
        label = "Cleanup",
        route = CleanupRoute,
        selectedIcon = Icons.Rounded.CleaningServices,
        unselectedIcon = Icons.Outlined.CleaningServices,
        testTag = "nav_tab_cleanup"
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
    onCancelPicker: () -> Unit = {},
    vaultViewModel: VaultViewModel? = null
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

    val smartCleanupResult by container.repository.smartCleanupResult
        .collectAsStateWithLifecycle(initialValue = SmartCleanupResult())
    val cleanupBadgeCount = smartCleanupResult.totalCount

    val shareCustomCollections by container.repository.customCollections
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val shareActiveItems by container.repository.activeScreenshots
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val shareDynamicCategories = remember(shareActiveItems) {
        shareActiveItems
            .mapNotNull { it.dynamicCategoryLabel }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key }
    }

    val showChrome = currentDestination == null ||
        currentDestination.hasRoute<VaultRoute>() ||
        currentDestination.hasRoute<CleanupRoute>() ||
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
            is IncomingSystemIntent.OAuthRedirect -> {
                val authResult = container.googleDriveOAuthManager.handleAuthRedirect(sysIntent.uri)
                authResult.onSuccess { msg ->
                    container.repository.rescheduleCloudBackupWork()
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(
                        context,
                        err.message ?: "Google Drive sign-in failed",
                        Toast.LENGTH_LONG
                    ).show()
                }
                onConsumeSystemIntent()
            }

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

    val settings by container.preferences.settingsFlow
        .collectAsStateWithLifecycle(initialValue = com.vaultshot.app.data.preferences.VaultSettingsState())
    val floatingBottomBar = settings.floatingBottomBarEnabled

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp
        val showFloatingBar = !useRail && showChrome && floatingBottomBar
        val showDockedBar = !useRail && showChrome && !floatingBottomBar
        val navBarSystemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val overlayBottomPadding = if (showFloatingBar) navBarSystemBottom + 86.dp else 0.dp

        CompositionLocalProvider(LocalBottomNavContentPadding provides overlayBottomPadding) {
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
                                        badgeCount = cleanupBadgeCount
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            if (showDockedBar) {
                                CompactVaultBottomBar(
                                    destinations = TOP_LEVEL_DESTINATIONS,
                                    currentDestination = currentDestination,
                                    badgeCount = cleanupBadgeCount,
                                    floating = false,
                                    onNavigate = { navigateTopLevel(it) }
                                )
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
                        val vm: VaultViewModel = vaultViewModel ?: viewModel(
                            factory = VaultViewModel.Factory(
                                repository = container.repository,
                                shareLinkManager = container.shareLinkManager
                            )
                        )
                        VaultScreen(
                            viewModel = vm,
                            onScreenshotClick = { id, initialTimestampMs ->
                                container.repository.setDetailBrowseIds(
                                    vm.uiState.value.screenshots.map { it.id }
                                )
                                navController.navigate(
                                    DetailRoute(
                                        screenshotId = id,
                                        initialTimestampMs = initialTimestampMs ?: -1L
                                    )
                                )
                            },
                            onCompareItems = { ids ->
                                if (ids.size >= 2) {
                                    navController.navigate(CompareRoute(ids.joinToString(",")))
                                }
                            },
                            onSwipeLockItems = { ids ->
                                val orderedIds = ids.distinct()
                                if (orderedIds.isNotEmpty()) {
                                    container.repository.setDetailBrowseIds(
                                        vm.uiState.value.screenshots.map { it.id }
                                    )
                                    navController.navigate(
                                        DetailRoute(
                                            screenshotId = orderedIds.first(),
                                            swipeLockedIdsCsv = orderedIds.joinToString(",")
                                        )
                                    )
                                }
                            },
                            onOpenArchived = {
                                navController.navigate(ArchivedRoute)
                            },
                            onOpenTrash = {
                                navController.navigate(TrashRoute)
                            },
                            onOpenSmartCleanup = {
                                navController.navigate(SmartCleanupRoute)
                            },
                            onPersonClusterClick = { clusterId ->
                                navController.navigate(PersonClusterDetailRoute(clusterId))
                            },
                            searchFocusNonce = searchFocusNonce
                        )
                    }

                    composable<PersonClusterDetailRoute> { entry ->
                        val route = entry.toRoute<PersonClusterDetailRoute>()
                        val vm: PersonClusterDetailViewModel = viewModel(
                            key = "person_cluster_${route.clusterId}",
                            factory = PersonClusterDetailViewModel.Factory(
                                clusterId = route.clusterId,
                                repository = container.repository
                            )
                        )
                        PersonClusterDetailScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onPhotoClick = { photoId ->
                                container.repository.setDetailBrowseIds(
                                    vm.uiState.value.photos.map { it.id }
                                )
                                navController.navigate(DetailRoute(photoId))
                            }
                        )
                    }

                    composable<CleanupRoute> {
                        val vm: CleanupViewModel = viewModel(
                            factory = CleanupViewModel.Factory(
                                repository = container.repository,
                                initialTab = CleanupSectionTab.SMART_JUNK
                            )
                        )
                        CleanupScreen(
                            viewModel = vm,
                            onNavigateBack = null,
                            onOpenTrash = {
                                navController.navigate(TrashRoute)
                            },
                            onItemClick = { itemId, orderedIds ->
                                container.repository.setDetailBrowseIds(orderedIds)
                                navController.navigate(DetailRoute(itemId))
                            }
                        )
                    }

                    composable<CleanupQueueRoute> {
                        val vm: CleanupViewModel = viewModel(
                            key = "cleanup_queue_subroute",
                            factory = CleanupViewModel.Factory(
                                repository = container.repository,
                                initialTab = CleanupSectionTab.SWIPE_CLEAN
                            )
                        )
                        CleanupScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenTrash = {
                                navController.navigate(TrashRoute)
                            },
                            onItemClick = { itemId, orderedIds ->
                                container.repository.setDetailBrowseIds(orderedIds)
                                navController.navigate(DetailRoute(itemId))
                            }
                        )
                    }

                    composable<DuplicatesRoute> {
                        val vm: CleanupViewModel = viewModel(
                            key = "cleanup_duplicates_subroute",
                            factory = CleanupViewModel.Factory(
                                repository = container.repository,
                                initialTab = CleanupSectionTab.DUPLICATES
                            )
                        )
                        CleanupScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenTrash = {
                                navController.navigate(TrashRoute)
                            },
                            onItemClick = { itemId, orderedIds ->
                                container.repository.setDetailBrowseIds(orderedIds)
                                navController.navigate(DetailRoute(itemId))
                            }
                        )
                    }

                    composable<SmartCleanupRoute> {
                        val vm: CleanupViewModel = viewModel(
                            key = "cleanup_smart_subroute",
                            factory = CleanupViewModel.Factory(
                                repository = container.repository,
                                initialTab = CleanupSectionTab.SMART_JUNK
                            )
                        )
                        CleanupScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenTrash = {
                                navController.navigate(TrashRoute)
                            },
                            onItemClick = { itemId, orderedIds ->
                                container.repository.setDetailBrowseIds(orderedIds)
                                navController.navigate(DetailRoute(itemId))
                            }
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
                            onOpenTranslationLanguages = {
                                navController.navigate(TranslationLanguagesRoute)
                            },
                            onOpenMonitoredFolders = {
                                navController.navigate(MonitoredFoldersRoute)
                            },
                            onOpenArchived = {
                                navController.navigate(ArchivedRoute)
                            },
                            onOpenTrash = {
                                navController.navigate(TrashRoute)
                            },
                            onOpenSpaceSaver = {
                                navController.navigate(SpaceSaverRoute)
                            },
                            onOpenCloudBackup = {
                                navController.navigate(CloudBackupRoute)
                            },
                            onOpenSmartCleanup = {
                                navController.navigate(SmartCleanupRoute)
                            }
                        )
                    }

                    composable<CloudBackupRoute> {
                        val appContext = LocalContext.current.applicationContext
                        val vm: CloudBackupViewModel = viewModel(
                            factory = CloudBackupViewModel.Factory(
                                appContext = appContext,
                                repository = container.repository,
                                credentialStore = container.cloudBackupCredentialStore,
                                googleDriveOAuthManager = container.googleDriveOAuthManager
                            )
                        )
                        CloudBackupScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<SpaceSaverRoute> {
                        val appContext = LocalContext.current.applicationContext
                        val vm: SpaceSaverViewModel = viewModel(
                            factory = SpaceSaverViewModel.Factory(
                                appContext = appContext,
                                repository = container.repository
                            )
                        )
                        SpaceSaverScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable<ArchivedRoute> {
                        val vm: ArchivedViewModel = viewModel(
                            factory = ArchivedViewModel.Factory(container.repository)
                        )
                        ArchivedScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onItemClick = { id ->
                                container.repository.setDetailBrowseIds(
                                    vm.uiState.value.archivedItems.map { it.id }
                                )
                                navController.navigate(DetailRoute(id))
                            }
                        )
                    }

                    composable<TrashRoute> {
                        val vm: TrashViewModel = viewModel(
                            factory = TrashViewModel.Factory(container.repository)
                        )
                        TrashScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onItemClick = { id ->
                                container.repository.setDetailBrowseIds(
                                    vm.uiState.value.trashedItems.map { it.id }
                                )
                                navController.navigate(DetailRoute(id))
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

                    composable<DetailRoute> { entry ->
                        val route = entry.toRoute<DetailRoute>()
                        val appContext = LocalContext.current.applicationContext
                        val swipeLockedIds = route.swipeLockedIdsCsv
                            .split(",")
                            .mapNotNull { it.trim().toLongOrNull() }
                            .distinct()
                        val vm: DetailViewModel = viewModel(
                            key = "detail_${route.screenshotId}_${route.swipeLockedIdsCsv}_${route.initialTimestampMs}",
                            factory = DetailViewModel.Factory(
                                appContext = appContext,
                                screenshotId = route.screenshotId,
                                repository = container.repository,
                                initialSwipeLockedIds = swipeLockedIds,
                                initialTimestampMs = route.initialTimestampMs,
                                shareLinkManager = container.shareLinkManager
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
                            onOpenPersonCluster = { clusterId ->
                                navController.navigate(PersonClusterDetailRoute(clusterId))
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
                                repository = container.repository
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

                    if (showFloatingBar) {
                        CompactVaultBottomBar(
                            destinations = TOP_LEVEL_DESTINATIONS,
                            currentDestination = currentDestination,
                            badgeCount = cleanupBadgeCount,
                            floating = true,
                            onNavigate = { navigateTopLevel(it) },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 10.dp)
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
                customCollections = shareCustomCollections,
                availableDynamicCategories = shareDynamicCategories,
                onSave = { categoryLabel, collectionIds, note ->
                    if (!isSavingSharedMedia) {
                        isSavingSharedMedia = true
                        coroutineScope.launch {
                            try {
                                val savedIds = container.repository.saveSharedMediaToVault(
                                    uris = shareRequest.uris,
                                    customNote = note,
                                    categoryLabel = categoryLabel,
                                    collectionIds = collectionIds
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
private fun CompactVaultBottomBar(
    destinations: List<TopLevelDestination>,
    currentDestination: NavDestination?,
    badgeCount: Int,
    floating: Boolean,
    onNavigate: (Any) -> Unit,
    modifier: Modifier = Modifier
) {
    val barShape = if (floating) {
        RoundedCornerShape(999.dp)
    } else {
        RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    }

    val containerColor = if (floating) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Surface(
        shape = barShape,
        color = containerColor,
        shadowElevation = if (floating) 8.dp else 0.dp,
        tonalElevation = if (floating) 3.dp else 2.dp,
        modifier = modifier
            .then(
                if (floating) {
                    Modifier.widthIn(max = 420.dp).fillMaxWidth()
                } else {
                    Modifier.fillMaxWidth()
                }
            )
            .testTag(if (floating) "floating_bottom_nav_bar" else "docked_bottom_nav_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!floating) Modifier.navigationBarsPadding() else Modifier)
                .padding(horizontal = if (floating) 8.dp else 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            destinations.forEach { dest ->
                val selected = currentDestination?.hasRoute(dest.route::class) == true
                val pillColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    label = "nav_pill_color"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    label = "nav_icon_tint"
                )
                val labelColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    label = "nav_label_color"
                )

                val interactionSource = remember { MutableInteractionSource() }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true),
                            onClick = { onNavigate(dest.route) }
                        )
                        .padding(vertical = 3.dp)
                        .testTag(dest.testTag)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(pillColor)
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            NavItemIcon(
                                dest = dest,
                                selected = selected,
                                badgeCount = badgeCount,
                                tint = iconTint
                            )
                        }
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = labelColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavItemIcon(
    dest: TopLevelDestination,
    selected: Boolean,
    badgeCount: Int,
    tint: Color = Color.Unspecified
) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    val iconModifier = Modifier.size(20.dp)
    if (dest.route == CleanupRoute && badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ) {
                    Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                }
            }
        ) {
            if (tint != Color.Unspecified) {
                Icon(imageVector = icon, contentDescription = dest.label, tint = tint, modifier = iconModifier)
            } else {
                Icon(imageVector = icon, contentDescription = dest.label, modifier = iconModifier)
            }
        }
    } else {
        if (tint != Color.Unspecified) {
            Icon(imageVector = icon, contentDescription = dest.label, tint = tint, modifier = iconModifier)
        } else {
            Icon(imageVector = icon, contentDescription = dest.label, modifier = iconModifier)
        }
    }
}
