package com.example.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.CodebaseExplorerScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.KaldaRoutes
import com.example.ui.screens.MarketplaceScreen
import com.example.ui.screens.OverlaySettingsScreen
import com.example.ui.screens.PermissionsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KALDA_TRANSITION_MS
import com.example.ui.theme.KaldaTheme

private data class TopNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val tag: String,
)

@Composable
fun KaldaApp(
    viewModel: KaldaViewModel,
    requestedRoute: String? = null,
    onConsumedRequestedRoute: () -> Unit = {},
) {
  val prefs by viewModel.userPreferences.collectAsStateWithLifecycle()
  val permissions by viewModel.permissions.collectAsStateWithLifecycle()
  val accSnapshot by viewModel.accessibilitySnapshot.collectAsStateWithLifecycle()
  val overlayRunning by viewModel.overlayRunning.collectAsStateWithLifecycle()
  val overlayStatus by viewModel.overlayStatus.collectAsStateWithLifecycle()
  val providers by viewModel.providers.collectAsStateWithLifecycle()
  val maskedKeys by viewModel.maskedKeys.collectAsStateWithLifecycle()
  val testStatuses by viewModel.providerTestStatus.collectAsStateWithLifecycle()
  val modelLoadStates by viewModel.providerModelLoads.collectAsStateWithLifecycle()
  val messages by viewModel.messages.collectAsStateWithLifecycle()
  val streamingDraft by viewModel.streamingDraft.collectAsStateWithLifecycle()
  val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
  val taskState by viewModel.taskState.collectAsStateWithLifecycle()
  val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
  val taskRuns by viewModel.taskRuns.collectAsStateWithLifecycle()
  val taskSteps by viewModel.taskSteps.collectAsStateWithLifecycle()
  val conversations by viewModel.conversations.collectAsStateWithLifecycle()
  val playgroundState by viewModel.playgroundState.collectAsStateWithLifecycle()
  val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermissions() }

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(statusBanner) {
    val msg = statusBanner
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      viewModel.clearStatusBanner()
    }
  }

  val navController = rememberNavController()
  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = navBackStackEntry?.destination?.route ?: KaldaRoutes.ASSISTANT

  val topItems = remember {
    listOf(
        TopNavItem(KaldaRoutes.ASSISTANT, "Home", Icons.Outlined.AutoAwesome, "nav_assistant"),
        TopNavItem(KaldaRoutes.MARKETPLACE, "API Keys", Icons.Outlined.Key, "nav_marketplace"),
        TopNavItem(KaldaRoutes.HISTORY, "History", Icons.Outlined.History, "nav_history"),
        TopNavItem(KaldaRoutes.SETTINGS, "Settings", Icons.Outlined.Settings, "nav_settings"),
    )
  }

  fun navigateTop(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  LaunchedEffect(requestedRoute) {
    val target = requestedRoute
    if (!target.isNullOrBlank()) {
      when (target) {
        KaldaRoutes.SETTINGS, KaldaRoutes.MARKETPLACE, KaldaRoutes.HISTORY, KaldaRoutes.ASSISTANT ->
            navigateTop(target)
        KaldaRoutes.PERMISSIONS, KaldaRoutes.OVERLAY_SETTINGS -> navController.navigate(target)
      }
      onConsumedRequestedRoute()
    }
  }

  KaldaTheme(darkTheme = prefs.darkTheme) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useRail = maxWidth >= 600.dp

      Scaffold(
          contentWindowInsets = WindowInsets.safeDrawing,
          snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
          bottomBar = {
            if (!useRail) {
              NavigationBar(modifier = Modifier.testTag("bottom_nav_bar")) {
                topItems.forEach { item ->
                  val selected =
                      currentRoute == item.route ||
                          (item.route == KaldaRoutes.SETTINGS &&
                              currentRoute in
                                  listOf(
                                      KaldaRoutes.PERMISSIONS,
                                      KaldaRoutes.OVERLAY_SETTINGS,
                                      KaldaRoutes.CODEBASE_EXPLORER,
                                  ))
                  NavigationBarItem(
                      selected = selected,
                      onClick = { navigateTop(item.route) },
                      icon = { Icon(item.icon, contentDescription = item.label) },
                      label = { Text(item.label, maxLines = 1) },
                      modifier = Modifier.testTag(item.tag),
                  )
                }
              }
            }
          },
      ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          if (useRail) {
            NavigationRail(modifier = Modifier.testTag("desktop_nav_rail")) {
              topItems.forEach { item ->
                val selected =
                    currentRoute == item.route ||
                        (item.route == KaldaRoutes.SETTINGS &&
                            currentRoute in
                                listOf(
                                    KaldaRoutes.PERMISSIONS,
                                    KaldaRoutes.OVERLAY_SETTINGS,
                                    KaldaRoutes.CODEBASE_EXPLORER,
                                ))
                NavigationRailItem(
                    selected = selected,
                    onClick = { navigateTop(item.route) },
                    icon = { Icon(item.icon, contentDescription = item.label) },
                    label = { Text(item.label, maxLines = 1) },
                    modifier = Modifier.testTag("rail_${item.tag}"),
                )
              }
            }
          }

          NavHost(
              navController = navController,
              startDestination = KaldaRoutes.ASSISTANT,
              enterTransition = { fadeIn(animationSpec = tween(KALDA_TRANSITION_MS)) },
              exitTransition = { fadeOut(animationSpec = tween(KALDA_TRANSITION_MS)) },
              popEnterTransition = { fadeIn(animationSpec = tween(KALDA_TRANSITION_MS)) },
              popExitTransition = { fadeOut(animationSpec = tween(KALDA_TRANSITION_MS)) },
              modifier = Modifier.weight(1f).fillMaxSize(),
          ) {
            composable(KaldaRoutes.ASSISTANT) {
              AssistantScreen(
                  messages = messages,
                  streamingDraft = streamingDraft,
                  isBusy = isBusy,
                  taskState = taskState,
                  voiceState = voiceState,
                  providers = providers,
                  leaderProviderId = prefs.leaderProviderId,
                  taskRuns = taskRuns,
                  taskSteps = taskSteps,
                  permissions = permissions,
                  overlayRunning = overlayRunning,
                  onSendCommand = viewModel::sendAssistantCommand,
                  onStopTask = viewModel::stopActiveTask,
                  onStartVoice = viewModel::startVoiceCommand,
                  onStopVoice = viewModel::stopVoiceListening,
                  onNewConversation = viewModel::startNewConversation,
                  onSelectModel = viewModel::selectProviderAndModel,
                  onOpenApiSetup = { navigateTop(KaldaRoutes.MARKETPLACE) },
                  onToggleFloatingOverlay = { viewModel.toggleOverlayService() },
                  onOpenPermissions = { navController.navigate(KaldaRoutes.PERMISSIONS) },
              )
            }

            composable(KaldaRoutes.MARKETPLACE) {
              MarketplaceScreen(
                  providers = providers,
                  leaderProviderId = prefs.leaderProviderId,
                  maskedKeys = maskedKeys,
                  testStatuses = testStatuses,
                  modelLoadStates = modelLoadStates,
                  customSystemPrompt = prefs.customSystemPrompt,
                  onSaveCustomPrompt = viewModel::setCustomSystemPrompt,
                  onLoadModels = viewModel::loadModelsLive,
                  onTestConfig = viewModel::testProviderConfigLive,
                  onSaveProvider = viewModel::saveProviderConfig,
                  onToggleEnabled = viewModel::setProviderEnabled,
                  onSetLeader = viewModel::setLeaderProvider,
                  onSetFallback = viewModel::setFallbackProvider,
                  onDeleteProvider = viewModel::deleteProvider,
              )
            }

            composable(KaldaRoutes.HISTORY) {
              HistoryScreen(
                  taskRuns = taskRuns,
                  taskSteps = taskSteps,
                  conversations = conversations,
                  activeConversationId = prefs.activeConversationId,
                  onDeleteTask = viewModel::deleteTaskRun,
                  onClearAll = viewModel::clearAllHistory,
                  onOpenConversation = { id ->
                    viewModel.switchConversation(id)
                    navigateTop(KaldaRoutes.ASSISTANT)
                  },
              )
            }

            composable(KaldaRoutes.SETTINGS) {
              SettingsScreen(
                  prefs = prefs,
                  permissions = permissions,
                  overlayRunning = overlayRunning,
                  onDarkThemeChange = viewModel::setDarkTheme,
                  onAutoFallbackChange = viewModel::setAutoFallbackEnabled,
                  onSmartSpeedChange = viewModel::setSmartSpeedRouting,
                  onVoiceTtsChange = viewModel::setVoiceTtsEnabled,
                  onOpenPermissions = { navController.navigate(KaldaRoutes.PERMISSIONS) },
                  onOpenOverlaySettings = { navController.navigate(KaldaRoutes.OVERLAY_SETTINGS) },
                  onOpenCodebase = { navController.navigate(KaldaRoutes.CODEBASE_EXPLORER) },
                  accessibilitySnapshot = accSnapshot,
                  playgroundState = playgroundState,
                  onPlaygroundButtonTap = viewModel::onPlaygroundButtonTap,
                  onPlaygroundTextChange = viewModel::onPlaygroundTextChange,
                  onPlaygroundSelectItem = viewModel::onPlaygroundSelectItem,
                  onPlaygroundNavTrigger = viewModel::onPlaygroundNavTrigger,
                  onRunPlaygroundSelfTest = viewModel::runPlaygroundAutomationSelfTest,
              )
            }

            composable(KaldaRoutes.PERMISSIONS) {
              PermissionsScreen(
                  permissions = permissions,
                  onRefresh = viewModel::refreshPermissions,
                  onBack = { navController.popBackStack() },
              )
            }

            composable(KaldaRoutes.OVERLAY_SETTINGS) {
              OverlaySettingsScreen(
                  prefs = prefs,
                  overlayRunning = overlayRunning,
                  overlayStatus = overlayStatus,
                  overlayPermissionGranted = permissions.overlayGranted,
                  onToggleService = { viewModel.toggleOverlayService() },
                  onOpacityChange = viewModel::setOverlayOpacity,
                  onBubbleSizeChange = viewModel::setOverlayBubbleSizeDp,
                  onSnapToEdgeChange = viewModel::setOverlaySnapToEdge,
                  onBack = { navController.popBackStack() },
              )
            }

            composable(KaldaRoutes.CODEBASE_EXPLORER) {
              CodebaseExplorerScreen(onBack = { navController.popBackStack() })
            }
          }
        }
      }
    }
  }
}
