package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.mcp.presets.McpPresetManager
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectArchiveService
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.security.PermissionAuthorizationEngine
import com.example.data.security.SecurityAuditLogger
import com.example.data.skills.SkillLifecycleManager
import com.example.data.skills.SkillToolRegistrar
import com.example.data.storage.DataStorePreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.data.storage.RoomSkillRepository
import com.example.data.teams.TeamOrchestrationEngine
import com.example.data.workspace.ModelGenerationStatus
import com.example.data.workspace.ToolExecutionGateway
import com.example.domain.model.ModelCapability
import com.example.domain.model.Project
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.domain.model.SkillFrontmatter
import com.example.ui.components.projects.ProjectAiAssistPanel
import com.example.ui.screens.CreateTeamsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.SkillsScreen
import com.example.ui.state.AiModelOption
import com.example.ui.state.AiProviderOption
import com.example.ui.state.AppShellUiState
import com.example.ui.state.SkillsUiTab
import com.example.ui.state.SkillsViewModel
import com.example.ui.state.TeamViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI verification for Prompt 23 (Universal Skills Engine):
 * - Skills Library search & filtering across BLACK / WHITE / AMOLED themes
 * - Skill Studio structured authoring + live spec validation
 * - Pre-install Security Inspector, Compatibility Modal, Version History, and Fork Dialogs
 * - Dashboard Quick Access entry + Create Teams Shared Skills + Workspace AI Skills Picker
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class Prompt23SkillsUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var db: OasisDatabase
  private lateinit var projectRepo: RoomProjectRepository
  private lateinit var providerService: ProviderService
  private lateinit var projectService: ProjectService
  private lateinit var skillRepo: RoomSkillRepository
  private lateinit var lifecycleManager: SkillLifecycleManager
  private lateinit var skillsViewModel: SkillsViewModel
  private lateinit var teamViewModel: TeamViewModel
  private lateinit var sampleProject: Project
  private val tempDirs = mutableListOf<File>()

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.filesDir.resolve("oasis_skills").deleteRecursively()
    db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val auditLogger = SecurityAuditLogger(projectRepo)
    val permissionEngine = PermissionAuthorizationEngine(projectRepo, auditLogger)
    val toolGateway = ToolExecutionGateway(permissionEngine, auditLogger)
    projectService =
      ProjectService(
        repository = projectRepo,
        fileService = fileService,
        archiveService = ProjectArchiveService(),
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
      )
    val vault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry(), auditLogger)
    val presetManager =
      McpPresetManager(
        projectRepository = projectRepo,
        preferencesStorage = DataStorePreferencesStorage(context),
        credentialVault = vault,
        permissionEngine = permissionEngine,
        auditLogger = auditLogger,
        toolGateway = toolGateway,
        appContext = context,
        fileService = fileService,
      )
    val teamEngine =
      TeamOrchestrationEngine(
        projectRepository = projectRepo,
        fileService = fileService,
        changeReviewService = projectService.changeReviewService,
        providerService = providerService,
        permissionEngine = permissionEngine,
        toolGateway = toolGateway,
        motherManager = presetManager.motherManager,
        auditLogger = auditLogger,
      )

    skillRepo = RoomSkillRepository(db.skillDao())
    val skillStorage = com.example.data.skills.SkillArtifactStorage(context)
    SkillToolRegistrar.registerOnGateway(toolGateway, skillRepo, skillStorage, auditLogger)
    lifecycleManager = SkillLifecycleManager(context, skillRepo, auditLogger)

    runBlocking {
      providerService.createProvider(
        CreateProviderRequest(
          name = "TestAI",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Primary",
              baseUrl = "https://api.example.com/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
              enabled = true,
            ),
          rawApiKey = "sk-ui-skills-test",
          models =
            listOf(
              DraftModelInput(
                modelId = "hydrogen-4",
                displayName = "Hydrogen 4",
                isDefault = true,
                capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
              )
            ),
        )
      )
      sampleProject =
        (projectService.createProject(
          CreateProjectRequest(
            name = "SkillsUiProj",
            description = "Skill UI demo",
            type = ProjectType.ANDROID_APP,
            framework = ProjectFramework.KOTLIN_COMPOSE,
          )
        ) as ProjectOperationResult.Success).data
    }

    skillsViewModel =
      SkillsViewModel(
        lifecycleManager = lifecycleManager,
        projectRepository = projectRepo,
        providerService = providerService,
        toolGateway = toolGateway,
        mcpMothershipManager = null,
        mcpPresetManager = presetManager,
      )

    runBlocking {
      teamEngine.ensureDefaultTeam()
      teamEngine.reconcileInterruptedSessionsOnStartup()
    }

    teamViewModel =
      TeamViewModel(
        teamEngine = teamEngine,
        projectRepository = projectRepo,
        providerService = providerService,
        mcpMothershipManager = null,
        mcpPresetManager = presetManager,
        skillRepository = skillRepo,
      )
  }

  @After
  fun tearDown() {
    runBlocking { kotlinx.coroutines.delay(150L) }
    tempDirs.forEach { runCatching { it.deleteRecursively() } }
    tempDirs.clear()
    db.close()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
    context.filesDir.resolve("oasis_skills").deleteRecursively()
  }

  @Test
  fun skillsScreen_studioValidationCreateAndModalsWorkCleanly() {
    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        SkillsScreen(
          skillsViewModel = skillsViewModel,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_skills").assertIsDisplayed()
    composeTestRule.onNodeWithTag("skills_library_empty_cta").assertIsDisplayed()

    // Open Skill Studio tab -> verify spec validation banner + save new skill
    composeTestRule.onNodeWithTag(SkillsUiTab.STUDIO.testTag).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("skills_studio_panel").assertIsDisplayed()
    composeTestRule.onNodeWithTag("studio_validation_banner").assertIsDisplayed()

    composeTestRule.onNodeWithTag("studio_slug_input").performTextInput("compose-accessibility")
    composeTestRule.onNodeWithTag("studio_description_input").performTextInput("Audits 48dp touch targets and contrast.")
    composeTestRule.onNodeWithTag("studio_instructions_input").performScrollTo().performTextInput("# Accessibility\nAlways verify 48dp touch targets.")
    composeTestRule.onNodeWithTag("studio_save_skill_button").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("skill_card_compose-accessibility").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()

    // Returns to Library with installed skill card visible
    composeTestRule.onNodeWithTag("skill_card_compose-accessibility").assertIsDisplayed()

    // Search filter narrows results cleanly
    composeTestRule.onNodeWithTag("skills_search_input").performTextInput("nonexistent-query")
    composeTestRule.waitForIdle()
    assertTrue(composeTestRule.onAllNodesWithTag("skill_card_compose-accessibility").fetchSemanticsNodes().isEmpty())
    composeTestRule.onNodeWithTag("skills_search_input").performTextClearance()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("skill_card_compose-accessibility").assertIsDisplayed()

    // Card is auto-selected/expanded after saving in Studio; expand only if collapsed
    if (composeTestRule.onAllNodesWithTag("skill_compat_compose-accessibility").fetchSemanticsNodes().isEmpty()) {
      composeTestRule.onNodeWithTag("skill_card_compose-accessibility").performClick()
      composeTestRule.waitForIdle()
    }

    composeTestRule.onNodeWithTag("skill_compat_compose-accessibility").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("skills_compatibility_dialog").assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithText("Oasis-Managed Progressive Disclosure", substring = true).fetchSemanticsNodes().isNotEmpty())
    composeTestRule.onNodeWithText("Done").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("skill_history_compose-accessibility").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("skills_version_history_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithText("Close").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("skill_fork_compose-accessibility").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("skills_fork_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("skills_confirm_fork_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("skill_card_compose-accessibility-custom").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("skill_card_compose-accessibility-custom").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun discoverLocalDirectory_opensPreInstallSecurityInspector() {
    val dir = File(context.cacheDir, "ui_local_skill_${System.nanoTime()}").apply {
      mkdirs()
      tempDirs += this
    }
    val sub = File(dir, "local-ui-skill").apply { mkdirs() }
    File(sub, "SKILL.md").writeText("---\nname: local-ui-skill\ndescription: Imported from local folder\n---\n# Guide\nBe safe.")

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        SkillsScreen(
          skillsViewModel = skillsViewModel,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(SkillsUiTab.DISCOVER.testTag).performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("skills_local_dir_input").performScrollTo().performTextInput(sub.absolutePath)
    composeTestRule.onNodeWithTag("skills_inspect_local_dir_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("skills_inspector_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("skills_confirm_install_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("skill_card_local-ui-skill").assertIsDisplayed()
  }

  @Test
  fun dashboard_quickAccessOpensSkillsCleanly() {
    var openedSkills = false
    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.AMOLED) {
        DashboardScreen(
          shellState = AppShellUiState(),
          projects = listOf(sampleProject),
          bottomContentPadding = 0.dp,
          onNavigateToDestination = {},
          onCreateProjectClick = {},
          onOpenProject = {},
          onOpenSkills = { openedSkills = true },
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("quick_access_skills").performScrollTo().assertIsDisplayed().performClick()
    assertTrue(openedSkills)
  }

  @Test
  fun createTeamsScreen_surfacesTeamSharedSkillsCleanly() {
    val seeded = runBlocking {
      (lifecycleManager.createOrUpdateStudioSkill(
        slugInput = "team-shared-skill",
        frontmatter = SkillFrontmatter(name = "team-shared-skill", description = "Shared team review checklist"),
        instructionsMarkdown = "Review diffs carefully.",
      ) as ProjectOperationResult.Success).data
    }

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.BLACK) {
        CreateTeamsScreen(
          teamViewModel = teamViewModel,
          confirmDestructiveActions = true,
          bottomContentPadding = 0.dp,
          onOpenProjectWorkspace = {},
          onOpenProviders = {},
          onShowToast = { _, _ -> },
          onNavigateBack = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("teams_skills_panel").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("team_skill_chip_${seeded.slug}").performScrollTo().assertIsDisplayed().performClick()
  }

  @Test
  fun workspaceAiPanel_surfacesSkillsPickerAndDialogCleanly() {
    val seeded = runBlocking {
      (lifecycleManager.createOrUpdateStudioSkill(
        slugInput = "workspace-shared-skill",
        frontmatter = SkillFrontmatter(name = "workspace-shared-skill", description = "Workspace AI checklist"),
        instructionsMarkdown = "Follow Kotlin conventions.",
      ) as ProjectOperationResult.Success).data
    }

    val providerOpt =
      AiProviderOption(
        providerId = "p1",
        providerName = "TestAI",
        primaryAdapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
        isSupportedForWorkspaceChat = true,
        isConnected = true,
        modelCount = 1,
      )
    val modelOpt =
      AiModelOption(
        providerId = "p1",
        providerName = "TestAI",
        configId = "c1",
        configLabel = "Primary",
        adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
        modelId = "hydrogen-4",
        modelDisplayName = "Hydrogen 4",
        isConnected = true,
        capabilities = listOf(ModelCapability.CHAT, ModelCapability.TOOLS),
        contextWindowTokens = 1_000_000,
      )

    composeTestRule.setContent {
      OasisTheme(themeMode = OasisThemeMode.WHITE) {
        ProjectAiAssistPanel(
          project = sampleProject,
          files = emptyList(),
          selectedFile = null,
          aiProviders = listOf(providerOpt),
          selectedAiProvider = providerOpt,
          aiModelsForProvider = listOf(modelOpt),
          selectedAiModel = modelOpt,
          conversations = emptyList(),
          activeConversation = null,
          aiMessages = emptyList(),
          changeSets = emptyList(),
          promptInput = "",
          includeActiveFileInContext = true,
          attachedContextPaths = emptySet(),
          isSending = false,
          generationStatus = ModelGenerationStatus(),
          onSelectAiProvider = {},
          onSelectAiModel = {},
          onCreateConversation = {},
          onSelectConversation = {},
          onRenameConversation = { _, _ -> },
          onDeleteConversation = {},
          onCloseConversation = {},
          onPromptChange = {},
          onToggleIncludeActiveFile = {},
          onToggleAttachedPath = {},
          onSendPrompt = {},
          onStopGeneration = {},
          onApplyChangeSet = { _, _ -> },
          onRejectChangeSet = {},
          onApplySingleFileChange = { _, _, _ -> },
          onRejectSingleFileChange = { _, _ -> },
          onOpenFileInManual = {},
          onClearChat = {},
          onOpenProviders = {},
          installedSkills = listOf(seeded),
          lastActiveSkillSlugs = listOf(seeded.slug),
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_ai_active_skills_summary").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_ai_skills_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_ai_skills_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("workspace_skill_toggle_${seeded.slug}").assertIsDisplayed()
  }
}
