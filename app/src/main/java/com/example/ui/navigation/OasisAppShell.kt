package com.example.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.domain.model.MotherBrowserState
import com.example.domain.model.MotherSession
import com.example.domain.model.ProjectOperationResult
import com.example.ui.components.OasisEmptyState
import com.example.ui.components.OasisFloatingNavBar
import com.example.ui.components.OasisIconButton
import com.example.ui.components.OasisLoadingIndicator
import com.example.ui.components.OasisNavDestination
import com.example.ui.components.OasisSideNavigationRail
import com.example.ui.components.OasisToastHost
import com.example.ui.components.OasisToastTone
import com.example.ui.components.mcp.MotherActiveSessionBanner
import com.example.ui.components.mcp.MotherControlledBrowserSheet
import com.example.ui.screens.AddProviderWizardScreen
import com.example.ui.screens.CreateTeamsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.McpMothershipScreen
import com.example.ui.screens.ProjectCreationScreen
import com.example.ui.screens.ProjectWorkspaceScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.ProvidersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SkillsScreen
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.McpViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.state.SkillsViewModel
import com.example.ui.state.TeamViewModel
import com.example.ui.theme.OasisMotion
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode

@Composable
fun OasisAppShell(
  appShellViewModel: AppShellViewModel,
  projectsViewModel: ProjectsViewModel,
  projectWorkspaceViewModel: ProjectWorkspaceViewModel,
  providersViewModel: ProvidersViewModel,
  settingsViewModel: SettingsViewModel,
  navController: NavHostController = rememberNavController(),
  initialRouteOverride: String? = null,
  mcpViewModel: McpViewModel? = null,
  teamViewModel: TeamViewModel? = null,
  skillsViewModel: SkillsViewModel? = null,
) {
  val colors = OasisTheme.colors
  val reducedMotion = OasisTheme.reducedMotion
  val context = LocalContext.current

  val shellState by appShellViewModel.uiState.collectAsStateWithLifecycle()
  val activeToast by appShellViewModel.activeToast.collectAsStateWithLifecycle()
  val recoveredFromError by appShellViewModel.uiRecoveredFromError.collectAsStateWithLifecycle()

  val projectsState by projectsViewModel.uiState.collectAsStateWithLifecycle()
  val projectWorkspaceState by projectWorkspaceViewModel.uiState.collectAsStateWithLifecycle()
  val providersState by providersViewModel.uiState.collectAsStateWithLifecycle()
  val showResetConfirmation by settingsViewModel.showResetConfirmation.collectAsStateWithLifecycle()
  val gitAuthorSettings by settingsViewModel.gitAuthorSettings.collectAsStateWithLifecycle()
  val githubSession by settingsViewModel.githubSession.collectAsStateWithLifecycle()
  val activeDevicePrompt by settingsViewModel.activeDevicePrompt.collectAsStateWithLifecycle()
  val isGitAuthBusy by settingsViewModel.isGitAuthBusy.collectAsStateWithLifecycle()
  val permissionGrants by settingsViewModel.permissionGrants.collectAsStateWithLifecycle()
  val securityAuditLogs by settingsViewModel.auditLogs.collectAsStateWithLifecycle()
  val credentialInventory by settingsViewModel.credentialInventory.collectAsStateWithLifecycle()
  val availableProjects by settingsViewModel.availableProjects.collectAsStateWithLifecycle()
  val isSecurityBusy by settingsViewModel.isSecurityBusy.collectAsStateWithLifecycle()

  val motherUiFlow = remember(mcpViewModel) {
    mcpViewModel?.uiState ?: kotlinx.coroutines.flow.MutableStateFlow(com.example.ui.state.McpMothershipUiState())
  }
  val mcpUiState by motherUiFlow.collectAsStateWithLifecycle()
  val motherManager = mcpViewModel?.motherManager
  val lifecycleOwner = LocalLifecycleOwner.current

  LaunchedEffect(colors.canvas, motherManager) {
    val canvasArgb = colors.canvas.toArgb().toLong() and 0xFFFFFFFFL
    motherManager?.updateThemeCanvasArgb(canvasArgb)
  }

  DisposableEffect(lifecycleOwner, motherManager) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_STOP -> motherManager?.onAppBackgrounded()
          Lifecycle.Event.ON_RESUME -> motherManager?.onAppForegrounded()
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  if (recoveredFromError) {
    Box(
      modifier = Modifier.fillMaxSize().background(brush = colors.canvasBrush).padding(OasisSpacing.lg),
      contentAlignment = Alignment.Center,
    ) {
      OasisEmptyState(
        icon = Icons.Outlined.ErrorOutline,
        title = stringResource(R.string.error_boundary_title),
        description = stringResource(R.string.error_boundary_body),
        actionLabel = stringResource(R.string.error_boundary_retry),
        onActionClick = { appShellViewModel.clearRecoveryState() },
        actionTestTag = "error_boundary_retry",
      )
    }
    return
  }

  if (!shellState.isPreferencesLoaded) {
    Box(
      modifier = Modifier.fillMaxSize().background(brush = colors.canvasBrush),
      contentAlignment = Alignment.Center,
    ) {
      OasisLoadingIndicator(message = stringResource(R.string.loading_preferences))
    }
    return
  }

  val startDestination =
    initialRouteOverride?.let { OasisRoutes.resolveOrNull(it) }
      ?: shellState.settings.startupDestination.route

  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = navBackStackEntry?.destination?.route ?: startDestination
  val currentNavDestination = OasisRoutes.navDestinationForRoute(currentRoute)

  LaunchedEffect(initialRouteOverride) {
    if (initialRouteOverride != null && !OasisRoutes.isKnownRoute(initialRouteOverride)) {
      appShellViewModel.showToast(
        context.getString(R.string.error_route_unknown),
        OasisToastTone.INFO,
      )
    }
  }

  LaunchedEffect(currentRoute) {
    if (OasisRoutes.isKnownRoute(currentRoute)) {
      appShellViewModel.recordVisitedRoute(currentRoute)
    }
  }

  fun navigateTopLevel(destination: OasisNavDestination) {
    navController.navigate(destination.route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  fun safeNavigateToRoute(rawRoute: String) {
    val validRoute = OasisRoutes.resolveOrNull(rawRoute)
    if (validRoute == null) {
      appShellViewModel.showToast(
        context.getString(R.string.error_route_unknown),
        OasisToastTone.INFO,
      )
      navigateTopLevel(OasisNavDestination.DASHBOARD)
      return
    }
    navController.navigate(validRoute) { launchSingleTop = true }
  }

  val isWorkspaceRoute =
    currentRoute == OasisRoutes.PROJECT_WORKSPACE || currentRoute.startsWith("projects/workspace/")
  val headerTitleOverride =
    if (isWorkspaceRoute) projectWorkspaceState.project?.name else null
  val density = LocalDensity.current
  val isImeVisible = WindowInsets.ime.getBottom(density) > 0

  BoxWithConstraints(
    modifier = Modifier.fillMaxSize().background(brush = colors.canvasBrush),
  ) {
    val isExpandedLayout = maxWidth >= 600.dp

    Row(modifier = Modifier.fillMaxSize()) {
      if (isExpandedLayout) {
        OasisSideNavigationRail(
          selectedDestination = currentNavDestination,
          onSelectDestination = ::navigateTopLevel,
          modifier = Modifier.testTag("desktop_side_rail"),
        )
      }

      Scaffold(
        containerColor = Color.Transparent,
        topBar = {
          OasisHeader(
            currentRoute = currentRoute,
            titleOverride = headerTitleOverride,
            showBrandSubtitle = !isExpandedLayout,
            themeMode = shellState.settings.themeMode,
            canNavigateBack =
              currentRoute == OasisRoutes.PROJECT_CREATE ||
                currentRoute == OasisRoutes.PROVIDER_CREATE ||
                currentRoute == OasisRoutes.MCP_MOTHERSHIP ||
                currentRoute == OasisRoutes.CREATE_TEAMS ||
                currentRoute == OasisRoutes.CREATE_TEAMS_PROJECT ||
                currentRoute.startsWith("teams/") ||
                currentRoute == OasisRoutes.SKILLS ||
                currentRoute == OasisRoutes.SKILLS_PROJECT ||
                currentRoute.startsWith("skills/") ||
                isWorkspaceRoute,
            onNavigateBack = { navController.popBackStack() },
            onCycleTheme = { appShellViewModel.cycleTheme() },
            onOpenSettings = { navigateTopLevel(OasisNavDestination.SETTINGS) },
          )
        },
        bottomBar = {
          if (!isExpandedLayout && !isImeVisible) {
            OasisFloatingNavBar(
              selectedDestination = currentNavDestination,
              onSelectDestination = ::navigateTopLevel,
              modifier = Modifier.testTag("mobile_floating_nav"),
            )
          }
        },
      ) { innerPadding ->
        Box(
          modifier =
            Modifier
              .fillMaxSize()
              .padding(top = innerPadding.calculateTopPadding())
              .imePadding(),
          contentAlignment = Alignment.TopCenter,
        ) {
          val contentModifier = Modifier.widthIn(max = 920.dp).fillMaxSize()
          val bottomPad =
            if (isImeVisible) 0.dp else innerPadding.calculateBottomPadding()

          Column(modifier = contentModifier) {
            if (mcpViewModel != null) {
              MotherActiveSessionBanner(
                session = mcpUiState.motherSession,
                cursors = mcpUiState.motherCursors,
                activeTargetSummary = mcpUiState.motherActiveTarget,
                onPauseSession = { mcpViewModel.pauseMotherSession() },
                onResumeSession = { mcpViewModel.resumeMotherSession() },
                onStopAll = { mcpViewModel.stopAllMotherInteractions() },
                onOpenMotherDashboard = { safeNavigateToRoute(OasisRoutes.MCP_MOTHERSHIP) },
              )
            }

          NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            enterTransition = {
              if (reducedMotion) EnterTransition.None
              else fadeIn(animationSpec = tween(OasisMotion.FastDurationMs))
            },
            exitTransition = {
              if (reducedMotion) ExitTransition.None
              else fadeOut(animationSpec = tween(OasisMotion.FastDurationMs))
            },
          ) {
            composable(OasisRoutes.DASHBOARD) {
              DashboardScreen(
                shellState = shellState,
                projects = projectsState.allProjects,
                bottomContentPadding = bottomPad,
                onNavigateToDestination = ::navigateTopLevel,
                onCreateProjectClick = { safeNavigateToRoute(OasisRoutes.PROJECT_CREATE) },
                onOpenProject = { projectId ->
                  safeNavigateToRoute(OasisRoutes.projectWorkspaceRoute(projectId))
                },
                onOpenMcpMothership = { safeNavigateToRoute(OasisRoutes.MCP_MOTHERSHIP) },
                onOpenCreateTeams = { safeNavigateToRoute(OasisRoutes.CREATE_TEAMS) },
                onOpenSkills = { safeNavigateToRoute(OasisRoutes.SKILLS) },
              )
            }
            composable(OasisRoutes.PROJECTS) {
              ProjectsScreen(
                uiState = projectsState,
                projectsViewModel = projectsViewModel,
                compactDensity = shellState.settings.compactDensity,
                confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                bottomContentPadding = bottomPad,
                onCreateProjectClick = { safeNavigateToRoute(OasisRoutes.PROJECT_CREATE) },
                onOpenProject = { projectId ->
                  projectWorkspaceViewModel.bindProject(projectId)
                  safeNavigateToRoute(OasisRoutes.projectWorkspaceRoute(projectId))
                },
                onShowToast = appShellViewModel::showToast,
                onOpenProjectBuild = { projectId ->
                  projectWorkspaceViewModel.bindProject(
                    projectId = projectId,
                    initialTab = com.example.ui.state.WorkspaceTab.BUILD,
                  )
                  safeNavigateToRoute(OasisRoutes.projectWorkspaceRoute(projectId))
                },
              )
            }
            composable(OasisRoutes.PROJECT_CREATE) {
              ProjectCreationScreen(
                isBusy = projectsState.isBusy,
                bottomContentPadding = bottomPad,
                onCreateProject = projectsViewModel::createProject,
                onProjectCreated = { created ->
                  appShellViewModel.showToast(
                    "Created project \"${created.name}\"",
                    OasisToastTone.SUCCESS,
                  )
                  navController.navigate(OasisRoutes.projectWorkspaceRoute(created.id)) {
                    popUpTo(OasisRoutes.PROJECT_CREATE) { inclusive = true }
                    launchSingleTop = true
                  }
                },
                onShowToast = appShellViewModel::showToast,
                onNavigateBack = { navController.popBackStack() },
              )
            }
            composable(
              route = OasisRoutes.PROJECT_WORKSPACE,
              arguments = listOf(navArgument(OasisRoutes.ARG_PROJECT_ID) { type = NavType.StringType }),
            ) { backStackEntry ->
              val projectId =
                backStackEntry.arguments?.getString(OasisRoutes.ARG_PROJECT_ID).orEmpty()
              ProjectWorkspaceScreen(
                projectId = projectId,
                workspaceViewModel = projectWorkspaceViewModel,
                confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                bottomContentPadding = bottomPad,
                onDuplicateProject = projectsViewModel::duplicateProject,
                onArchiveProject = projectsViewModel::archiveProject,
                onRestoreProject = projectsViewModel::restoreProject,
                onDeleteProject = projectsViewModel::deleteProject,
                onOpenDuplicatedProject = { newId ->
                  navController.navigate(OasisRoutes.projectWorkspaceRoute(newId)) {
                    launchSingleTop = true
                  }
                },
                onOpenProviders = { navigateTopLevel(OasisNavDestination.PROVIDERS) },
                onProjectDeleted = { navController.popBackStack() },
                onShowToast = appShellViewModel::showToast,
                onNavigateBack = { navController.popBackStack() },
                onOpenMcpMothership = { safeNavigateToRoute(OasisRoutes.MCP_MOTHERSHIP) },
                onOpenCreateTeams = { pid -> safeNavigateToRoute(OasisRoutes.createTeamsRoute(pid)) },
                teamViewModel = teamViewModel,
                onOpenSkills = { safeNavigateToRoute(OasisRoutes.skillsRoute(projectId)) },
              )
            }
            composable(OasisRoutes.PROVIDERS) {
              ProvidersScreen(
                uiState = providersState,
                providersViewModel = providersViewModel,
                compactDensity = shellState.settings.compactDensity,
                confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                bottomContentPadding = bottomPad,
                onAddProviderClick = { safeNavigateToRoute(OasisRoutes.PROVIDER_CREATE) },
                onShowToast = appShellViewModel::showToast,
                onOpenMcpMothership = { safeNavigateToRoute(OasisRoutes.MCP_MOTHERSHIP) },
              )
            }
            composable(OasisRoutes.PROVIDER_CREATE) {
              AddProviderWizardScreen(
                isBusy = providersState.isBusy,
                bottomContentPadding = bottomPad,
                onTestDraftConnection = providersViewModel::testDraftConnection,
                onDiscoverDraftModels = providersViewModel::discoverModelsForDraft,
                onSaveProvider = providersViewModel::createProvider,
                onProviderCreated = { created ->
                  appShellViewModel.showToast(
                    "Added provider \"${created.name}\"",
                    OasisToastTone.SUCCESS,
                  )
                  navController.popBackStack()
                },
                onShowToast = appShellViewModel::showToast,
                onNavigateBack = { navController.popBackStack() },
              )
            }
            composable(OasisRoutes.MCP_MOTHERSHIP) {
              if (mcpViewModel != null) {
                McpMothershipScreen(
                  mcpViewModel = mcpViewModel,
                  compactDensity = shellState.settings.compactDensity,
                  confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                  bottomContentPadding = bottomPad,
                  onShowToast = appShellViewModel::showToast,
                )
              } else {
                Box(
                  modifier = Modifier.fillMaxSize().padding(OasisSpacing.md),
                  contentAlignment = Alignment.Center,
                ) {
                  OasisEmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = "MCP Mothership Unavailable",
                    description = "MCP engine is not initialized in this shell instance.",
                  )
                }
              }
            }
            composable(OasisRoutes.CREATE_TEAMS) {
              if (teamViewModel != null) {
                CreateTeamsScreen(
                  teamViewModel = teamViewModel,
                  confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                  bottomContentPadding = bottomPad,
                  onOpenProjectWorkspace = { pid ->
                    safeNavigateToRoute(OasisRoutes.projectWorkspaceRoute(pid))
                  },
                  onOpenProviders = { navigateTopLevel(OasisNavDestination.PROVIDERS) },
                  onShowToast = appShellViewModel::showToast,
                  onNavigateBack = { navController.popBackStack() },
                  onOpenSkills = { safeNavigateToRoute(OasisRoutes.SKILLS) },
                )
              } else {
                Box(
                  modifier = Modifier.fillMaxSize().padding(OasisSpacing.md),
                  contentAlignment = Alignment.Center,
                ) {
                  OasisEmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = "Create Teams Unavailable",
                    description = "Multi-model team orchestration engine is not initialized in this shell instance.",
                  )
                }
              }
            }
            composable(
              route = OasisRoutes.CREATE_TEAMS_PROJECT,
              arguments = listOf(navArgument(OasisRoutes.ARG_PROJECT_ID) { type = NavType.StringType }),
            ) { backStackEntry ->
              val targetPid =
                backStackEntry.arguments?.getString(OasisRoutes.ARG_PROJECT_ID)
              if (teamViewModel != null) {
                CreateTeamsScreen(
                  teamViewModel = teamViewModel,
                  projectIdOverride = targetPid,
                  confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                  bottomContentPadding = bottomPad,
                  onOpenProjectWorkspace = { pid ->
                    safeNavigateToRoute(OasisRoutes.projectWorkspaceRoute(pid))
                  },
                  onOpenProviders = { navigateTopLevel(OasisNavDestination.PROVIDERS) },
                  onShowToast = appShellViewModel::showToast,
                  onNavigateBack = { navController.popBackStack() },
                  onOpenSkills = { safeNavigateToRoute(OasisRoutes.skillsRoute(targetPid)) },
                )
              } else {
                Box(
                  modifier = Modifier.fillMaxSize().padding(OasisSpacing.md),
                  contentAlignment = Alignment.Center,
                ) {
                  OasisEmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = "Create Teams Unavailable",
                    description = "Multi-model team orchestration engine is not initialized in this shell instance.",
                  )
                }
              }
            }
            composable(OasisRoutes.SKILLS) {
              if (skillsViewModel != null) {
                SkillsScreen(
                  skillsViewModel = skillsViewModel,
                  confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                  bottomContentPadding = bottomPad,
                  onShowToast = appShellViewModel::showToast,
                  onNavigateBack = { navController.popBackStack() },
                )
              } else {
                Box(
                  modifier = Modifier.fillMaxSize().padding(OasisSpacing.md),
                  contentAlignment = Alignment.Center,
                ) {
                  OasisEmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = "Universal Skills Unavailable",
                    description = "Skills engine is not initialized in this shell instance.",
                  )
                }
              }
            }
            composable(
              route = OasisRoutes.SKILLS_PROJECT,
              arguments = listOf(navArgument(OasisRoutes.ARG_PROJECT_ID) { type = NavType.StringType }),
            ) { backStackEntry ->
              val targetPid =
                backStackEntry.arguments?.getString(OasisRoutes.ARG_PROJECT_ID)
              if (skillsViewModel != null) {
                SkillsScreen(
                  skillsViewModel = skillsViewModel,
                  projectIdOverride = targetPid,
                  confirmDestructiveActions = shellState.settings.confirmDestructiveActions,
                  bottomContentPadding = bottomPad,
                  onShowToast = appShellViewModel::showToast,
                  onNavigateBack = { navController.popBackStack() },
                )
              } else {
                Box(
                  modifier = Modifier.fillMaxSize().padding(OasisSpacing.md),
                  contentAlignment = Alignment.Center,
                ) {
                  OasisEmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = "Universal Skills Unavailable",
                    description = "Skills engine is not initialized in this shell instance.",
                  )
                }
              }
            }
            composable(OasisRoutes.SETTINGS) {
              SettingsScreen(
                settings = shellState.settings,
                versionInfo = shellState.versionInfo,
                readiness = shellState.readiness,
                showResetConfirmation = showResetConfirmation,
                bottomContentPadding = bottomPad,
                onSelectTheme = { mode ->
                  settingsViewModel.setThemeMode(mode)
                  val label = context.getString(mode.labelRes)
                  appShellViewModel.showToast(
                    context.getString(R.string.settings_theme_saved, label),
                    OasisToastTone.SUCCESS,
                  )
                },
                onToggleCompactDensity = settingsViewModel::setCompactDensity,
                onToggleConfirmDestructive = settingsViewModel::setConfirmDestructiveActions,
                onSelectStartupDestination = settingsViewModel::setStartupDestination,
                onToggleMasterLooping = settingsViewModel::setMasterLoopingEnabled,
                onRequestReset = {
                  settingsViewModel.requestResetPreferences(
                    onDirectResetComplete = {
                      appShellViewModel.showToast(
                        context.getString(R.string.settings_reset_done),
                        OasisToastTone.SUCCESS,
                      )
                    },
                  )
                },
                onDismissReset = settingsViewModel::dismissResetConfirmation,
                onConfirmReset = {
                  settingsViewModel.confirmResetPreferences {
                    appShellViewModel.showToast(
                      context.getString(R.string.settings_reset_done),
                      OasisToastTone.SUCCESS,
                    )
                  }
                },
                gitAuthorSettings = gitAuthorSettings,
                githubSession = githubSession,
                activeDevicePrompt = activeDevicePrompt,
                isGitAuthBusy = isGitAuthBusy,
                onSaveGitAuthor = { name, email, clientId ->
                  settingsViewModel.saveGitAuthorSettings(name, email, clientId) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        appShellViewModel.showToast("Saved Git author identity", OasisToastTone.SUCCESS)
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onConnectGitHubToken = { token, apiBase ->
                  settingsViewModel.connectGitHubWithToken(token, apiBase) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        appShellViewModel.showToast(
                          "Connected GitHub as @${res.data.username}",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onStartGitHubDeviceFlow = { clientId ->
                  settingsViewModel.startGitHubDeviceFlow(clientId) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        appShellViewModel.showToast(
                          "Code ${res.data.userCode} ready. Approve in browser.",
                          OasisToastTone.INFO,
                        )
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onPollGitHubDeviceFlow = {
                  settingsViewModel.pollGitHubDeviceFlow { res ->
                    when (res) {
                      is ProjectOperationResult.Success -> {
                        val session = res.data
                        if (session == null) {
                          appShellViewModel.showToast(
                            "Still waiting for GitHub browser approval…",
                            OasisToastTone.INFO,
                          )
                        } else {
                          appShellViewModel.showToast(
                            "Connected GitHub as @${session.username}",
                            OasisToastTone.SUCCESS,
                          )
                        }
                      }
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onDismissGitHubDevicePrompt = settingsViewModel::clearGitHubDevicePrompt,
                onDisconnectGitHub = {
                  settingsViewModel.disconnectGitHub { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        appShellViewModel.showToast("Disconnected GitHub", OasisToastTone.INFO)
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                permissionGrants = permissionGrants,
                credentialInventory = credentialInventory,
                securityAuditLogs = securityAuditLogs,
                availableProjects = availableProjects,
                vaultBackingLabel = settingsViewModel.vaultBackingLabel,
                isSecurityBusy = isSecurityBusy,
                onGrantOrUpdatePermission = { pType, pId, cap, projId, level, note ->
                  settingsViewModel.grantOrUpdateScopedPermission(
                    principalType = pType,
                    principalId = pId,
                    capability = cap,
                    scopeProjectId = projId,
                    level = level,
                    note = note,
                  ) {
                    appShellViewModel.showToast(
                      "Saved ${cap.label} policy (${level.label})",
                      OasisToastTone.SUCCESS,
                    )
                  }
                },
                onRevokePermission = { grantId ->
                  settingsViewModel.revokeScopedPermission(grantId) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        appShellViewModel.showToast("Revoked permission grant", OasisToastTone.INFO)
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onRefreshCredentials = settingsViewModel::refreshCredentialInventory,
                onRotateCredential = { summary, newSecret ->
                  settingsViewModel.rotateVaultCredential(summary, newSecret) { res ->
                    when (res) {
                      is ProjectOperationResult.Success ->
                        appShellViewModel.showToast(
                          "Rotated credential (${res.data})",
                          OasisToastTone.SUCCESS,
                        )
                      is ProjectOperationResult.Error ->
                        appShellViewModel.showToast(res.message, OasisToastTone.ERROR)
                    }
                  }
                },
                onDeleteCredential = { summary ->
                  settingsViewModel.deleteVaultCredential(summary) {
                    appShellViewModel.showToast(
                      "Removed \"${summary.label}\" from vault",
                      OasisToastTone.INFO,
                    )
                  }
                },
                onClearSecurityAuditLogs = {
                  settingsViewModel.clearSecurityAuditLogs {
                    appShellViewModel.showToast("Cleared security audit log", OasisToastTone.INFO)
                  }
                },
                onShowToast = appShellViewModel::showToast,
                onOpenMcpMothership = { safeNavigateToRoute(OasisRoutes.MCP_MOTHERSHIP) },
              )
            }
          }
          }
        }
      }
    }

    if (mcpViewModel != null && motherManager != null) {
      MotherControlledBrowserSheet(
        browserState = mcpUiState.motherBrowserState,
        cursors = mcpUiState.motherCursors,
        webBridge = motherManager.webBridge,
        onNavigateUrl = { url ->
          mcpViewModel.navigateMotherBrowser(url) { res ->
            res.onFailure { err ->
              appShellViewModel.showToast(
                err.message ?: "Blocked unsafe URL",
                OasisToastTone.ERROR,
              )
            }
          }
        },
        onPauseAll = { mcpViewModel.pauseMotherSession() },
        onStopAll = { mcpViewModel.stopAllMotherInteractions() },
        onClose = { mcpViewModel.setMotherControlledBrowserOpen(false) },
      )
    }

    OasisToastHost(
      toast = activeToast,
      onDismiss = { appShellViewModel.dismissToast() },
      modifier =
        Modifier
          .align(Alignment.TopCenter)
          .statusBarsPadding()
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.xs),
    )
  }
}

@Composable
private fun OasisHeader(
  currentRoute: String,
  titleOverride: String?,
  showBrandSubtitle: Boolean,
  themeMode: OasisThemeMode,
  canNavigateBack: Boolean,
  onNavigateBack: () -> Unit,
  onCycleTheme: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val colors = OasisTheme.colors
  val pageTitle =
    titleOverride?.takeIf { it.isNotBlank() }
      ?: stringResource(OasisRoutes.titleResForRoute(currentRoute))

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .testTag("oasis_app_header"),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = OasisSpacing.md, vertical = OasisSpacing.sm),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (canNavigateBack) {
          OasisIconButton(
            onClick = onNavigateBack,
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            contentDescription = stringResource(R.string.action_back),
            modifier = Modifier.testTag("header_back_button"),
          )
          Spacer(Modifier.width(OasisSpacing.sm))
        }
        Column(modifier = Modifier.weight(1f)) {
          if (showBrandSubtitle) {
            Text(
              text = stringResource(R.string.app_name),
              style = MaterialTheme.typography.labelSmall,
              color = colors.textMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            text = pageTitle,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("header_page_title"),
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs)) {
        OasisIconButton(
          onClick = onCycleTheme,
          icon =
            if (themeMode == OasisThemeMode.WHITE) Icons.Outlined.LightMode
            else Icons.Outlined.DarkMode,
          contentDescription = stringResource(R.string.action_cycle_theme),
          modifier = Modifier.testTag("cycle_theme_button"),
        )
        if (currentRoute != OasisRoutes.SETTINGS) {
          OasisIconButton(
            onClick = onOpenSettings,
            icon = Icons.Outlined.Settings,
            contentDescription = stringResource(R.string.nav_settings),
            modifier = Modifier.testTag("header_settings_button"),
          )
        }
      }
    }
    HorizontalDivider(color = colors.divider)
  }
}
