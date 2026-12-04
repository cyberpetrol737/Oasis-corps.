package com.example

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.build.AndroidBuildManager
import com.example.data.git.GitHubAuthService
import com.example.data.git.GitRemoteSyncService
import com.example.data.git.GitRepositoryService
import com.example.data.local.OasisDatabase
import com.example.data.mcp.McpMothershipManager
import com.example.data.mcp.McpProtocolClient
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.mcp.presets.OAuthRedirectBus
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.runtime.ProjectPreviewManager
import com.example.data.security.AndroidKeystoreCredentialVault
import com.example.data.security.CredentialInventoryService
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.skills.SkillActivationEngine
import com.example.data.skills.SkillArtifactStorage
import com.example.data.skills.SkillLifecycleManager
import com.example.data.skills.SkillToolRegistrar
import com.example.data.storage.DataStorePreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.storage.RoomSkillRepository
import com.example.data.teams.TeamOrchestrationEngine
import com.example.data.workspace.ToolExecutionGateway
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.AppShellViewModelFactory
import com.example.ui.state.McpViewModel
import com.example.ui.state.McpViewModelFactory
import com.example.ui.state.OasisFeatureViewModelFactory
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectWorkspaceViewModelFactory
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.state.SkillsViewModel
import com.example.ui.state.SkillsViewModelFactory
import com.example.ui.state.TeamViewModel
import com.example.ui.state.TeamViewModelFactory
import com.example.ui.theme.OasisTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    OAuthRedirectBus.emitRedirectUri(intent?.dataString)

    val appContext = applicationContext

    setContent {
      val database = remember { OasisDatabase.getInstance(appContext) }
      val preferencesStorage = remember { DataStorePreferencesStorage(appContext) }
      val projectRepository = remember { RoomProjectRepository(database.projectDao()) }
      val projectFileService = remember { ProjectFileService(appContext, database.projectDao()) }

      val securityAuditLogger = remember { SecurityAuditLogger(projectRepository) }
      val permissionEngine = remember {
        PermissionAuthorizationEngine(projectRepository, securityAuditLogger)
      }
      val toolGateway = remember { ToolExecutionGateway(permissionEngine, securityAuditLogger) }

      val projectService = remember {
        ProjectService(
          repository = projectRepository,
          fileService = projectFileService,
          permissionEngine = permissionEngine,
          auditLogger = securityAuditLogger,
          toolGateway = toolGateway,
        )
      }

      val credentialVault = remember { AndroidKeystoreCredentialVault(appContext) }
      val providerRepository = remember {
        RoomProviderRepository(database.providerDao(), credentialVault)
      }
      val adapterRegistry = remember { ProviderAdapterRegistry() }
      val providerService = remember {
        ProviderService(
          repository = providerRepository,
          credentialVault = credentialVault,
          adapterRegistry = adapterRegistry,
          auditLogger = securityAuditLogger,
        )
      }

      val credentialInventoryService = remember {
        CredentialInventoryService(
          credentialVault = credentialVault,
          providerRepository = providerRepository,
          projectRepository = projectRepository,
          auditLogger = securityAuditLogger,
        )
      }

      val gitRepositoryService = remember {
        GitRepositoryService(projectRepository, projectFileService, auditLogger = securityAuditLogger)
      }
      val gitHubAuthService = remember {
        GitHubAuthService(projectRepository, credentialVault, auditLogger = securityAuditLogger)
      }
      val gitRemoteSyncService = remember {
        GitRemoteSyncService(
          projectRepository = projectRepository,
          fileService = projectFileService,
          gitService = gitRepositoryService,
          authService = gitHubAuthService,
        )
      }

      val shellFactory = remember {
        AppShellViewModelFactory(preferencesStorage, projectRepository, providerRepository)
      }
      val featureFactory = remember {
        OasisFeatureViewModelFactory(
          preferencesStorage = preferencesStorage,
          projectService = projectService,
          providerService = providerService,
          credentialVault = credentialVault,
          permissionEngine = permissionEngine,
          auditLogger = securityAuditLogger,
          credentialInventoryService = credentialInventoryService,
          gitHubAuthService = gitHubAuthService,
          gitRemoteSyncService = gitRemoteSyncService,
        )
      }
      val previewManager = remember { ProjectPreviewManager(projectService) }
      val androidBuildManager = remember {
        AndroidBuildManager(
          context = appContext,
          projectService = projectService,
          credentialVault = credentialVault,
        )
      }
      val mcpProtocolClient = remember { McpProtocolClient() }
      val mcpMothershipManager = remember {
        McpMothershipManager(
          projectRepository = projectRepository,
          preferencesStorage = preferencesStorage,
          credentialVault = credentialVault,
          permissionEngine = permissionEngine,
          auditLogger = securityAuditLogger,
          toolGateway = toolGateway,
          protocolClient = mcpProtocolClient,
        )
      }
      val mcpPresetManager = remember {
        McpPresetManager(
          projectRepository = projectRepository,
          preferencesStorage = preferencesStorage,
          credentialVault = credentialVault,
          permissionEngine = permissionEngine,
          auditLogger = securityAuditLogger,
          toolGateway = toolGateway,
          appContext = appContext,
          fileService = projectFileService,
        )
      }
      LaunchedEffect(mcpPresetManager) {
        OAuthRedirectBus.redirects.collect { rawUri ->
          val res = mcpPresetManager.handleIncomingRedirectUri(rawUri)
          res?.onSuccess { conn ->
            val label = conn.accountEmail ?: conn.youtubeChannelTitle ?: conn.presetId.displayName
            Toast.makeText(
              appContext,
              "${conn.presetId.displayName} connected ($label)",
              Toast.LENGTH_SHORT,
            ).show()
          }?.onFailure { err ->
            Toast.makeText(
              appContext,
              err.message ?: "OAuth callback failed",
              Toast.LENGTH_LONG,
            ).show()
          }
        }
      }
      val mcpViewModelFactory = remember {
        McpViewModelFactory(
          mcpManager = mcpMothershipManager,
          projectRepository = projectRepository,
          auditLogger = securityAuditLogger,
          presetManager = mcpPresetManager,
        )
      }
      val skillRepository = remember { RoomSkillRepository(database.skillDao()) }
      val skillStorage = remember { SkillArtifactStorage(appContext) }
      val skillLifecycleManager = remember {
        SkillLifecycleManager(
          appContext = appContext,
          repository = skillRepository,
          auditLogger = securityAuditLogger,
        )
      }
      val skillActivationEngine = remember {
        SkillActivationEngine(
          repository = skillRepository,
          storage = skillStorage,
        )
      }
      LaunchedEffect(toolGateway, skillRepository, skillStorage) {
        SkillToolRegistrar.registerOnGateway(
          gateway = toolGateway,
          repository = skillRepository,
          storage = skillStorage,
          auditLogger = securityAuditLogger,
        )
      }
      val skillsViewModelFactory = remember {
        SkillsViewModelFactory(
          lifecycleManager = skillLifecycleManager,
          projectRepository = projectRepository,
          providerService = providerService,
          toolGateway = toolGateway,
          mcpMothershipManager = mcpMothershipManager,
          mcpPresetManager = mcpPresetManager,
        )
      }
      val projectWorkspaceFactory = remember {
        ProjectWorkspaceViewModelFactory(
          projectService = projectService,
          providerService = providerService,
          previewManager = previewManager,
          buildManager = androidBuildManager,
          credentialVault = credentialVault,
          gitService = gitRepositoryService,
          gitHubAuthService = gitHubAuthService,
          gitRemoteSyncService = gitRemoteSyncService,
          permissionEngine = permissionEngine,
          auditLogger = securityAuditLogger,
          toolGateway = toolGateway,
          mcpMothershipManager = mcpMothershipManager,
          mcpPresetManager = mcpPresetManager,
          skillRepository = skillRepository,
          skillActivationEngine = skillActivationEngine,
        )
      }

      val teamEngine = remember {
        TeamOrchestrationEngine(
          projectRepository = projectRepository,
          fileService = projectFileService,
          changeReviewService = projectService.changeReviewService,
          providerService = providerService,
          permissionEngine = permissionEngine,
          toolGateway = toolGateway,
          motherManager = mcpPresetManager.motherManager,
          auditLogger = securityAuditLogger,
          collectExtraSecrets = { mcpPresetManager.collectSecretsForRedaction() },
          skillActivationEngine = skillActivationEngine,
          preferencesStorage = preferencesStorage,
        )
      }
      val teamViewModelFactory = remember {
        TeamViewModelFactory(
          teamEngine = teamEngine,
          projectRepository = projectRepository,
          providerService = providerService,
          mcpMothershipManager = mcpMothershipManager,
          mcpPresetManager = mcpPresetManager,
          skillRepository = skillRepository,
          preferencesStorage = preferencesStorage,
        )
      }

      val appShellViewModel: AppShellViewModel = viewModel(factory = shellFactory)
      val projectsViewModel: ProjectsViewModel = viewModel(factory = featureFactory)
      val projectWorkspaceViewModel: ProjectWorkspaceViewModel =
        viewModel(factory = projectWorkspaceFactory)
      val providersViewModel: ProvidersViewModel = viewModel(factory = featureFactory)
      val settingsViewModel: SettingsViewModel = viewModel(factory = featureFactory)
      val mcpViewModel: McpViewModel = viewModel(factory = mcpViewModelFactory)
      val teamViewModel: TeamViewModel = viewModel(factory = teamViewModelFactory)
      val skillsViewModel: SkillsViewModel = viewModel(factory = skillsViewModelFactory)

      val shellState by appShellViewModel.uiState.collectAsStateWithLifecycle()

      OasisTheme(themeMode = shellState.settings.themeMode) {
        OasisAppShell(
          appShellViewModel = appShellViewModel,
          projectsViewModel = projectsViewModel,
          projectWorkspaceViewModel = projectWorkspaceViewModel,
          providersViewModel = providersViewModel,
          settingsViewModel = settingsViewModel,
          mcpViewModel = mcpViewModel,
          teamViewModel = teamViewModel,
          skillsViewModel = skillsViewModel,
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    OAuthRedirectBus.emitRedirectUri(intent.dataString)
  }
}
