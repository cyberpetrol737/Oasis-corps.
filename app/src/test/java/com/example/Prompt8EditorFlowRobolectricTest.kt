package com.example

import android.content.Context
import android.os.Looper
import android.view.View
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ApiConfigDraft
import com.example.data.providers.CreateProviderRequest
import com.example.data.providers.DraftModelInput
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.domain.model.ProviderAdapterType
import com.example.domain.model.ProviderPreset
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class Prompt8EditorFlowRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var openDb: OasisDatabase? = null

  @After
  fun tearDown() {
    openDb?.close()
    openDb = null
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
  }

  private fun setupEnvironment(): Triple<ProjectService, ProjectFileService, Pair<RoomProjectRepository, ProviderService>> {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db
    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val vault = InMemoryCredentialVault()
    val providerRepo = RoomProviderRepository(db.providerDao(), vault)
    val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())
    return Triple(projectService, fileService, projectRepo to providerService)
  }

  @Test
  fun `multi tab editor, 450 line gutter, find replace, folding, accessory keys, hardware shortcuts, and file move work end to end`() {
    val (projectService, fileService, extras) = setupEnvironment()
    val projectRepo = extras.first
    val providerService = extras.second
    val db = openDb!!
    val storage = FakePreferencesStorage()

    val largeSource =
      buildString {
        appendLine("function renderScene() {")
        appendLine("  const title = 'oasis';")
        appendLine("  return title;")
        appendLine("}")
        for (lineNum in 5..450) {
          appendLine("const entry_$lineNum = $lineNum;")
        }
      }.trimEnd()

    val project =
      runBlocking {
        val created =
          (projectService.createProject(
            CreateProjectRequest(
              name = "Code Pro IDE",
              type = ProjectType.WEB_APP,
              framework = ProjectFramework.VANILLA_WEB,
            )
          ) as ProjectOperationResult.Success)
            .data
        fileService.createFile(created.id, "src/large.js", largeSource)
        created
      }

    val workspaceVm = ProjectWorkspaceViewModel(projectService, providerService, autosaveDelayMs = 2_000L)

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
        OasisAppShell(
          appShellViewModel = AppShellViewModel(storage, projectRepo, RoomProviderRepository(db.providerDao(), InMemoryCredentialVault())),
          projectsViewModel = ProjectsViewModel(projectService, storage),
          projectWorkspaceViewModel = workspaceVm,
          providersViewModel = ProvidersViewModel(providerService),
          settingsViewModel = SettingsViewModel(storage),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithText("Code Pro IDE").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Code Pro IDE").performScrollTo().performClick()

    // Open index.html and src/large.js into multi-tab bar
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_index.html").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("file_node_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("editor_tab_index.html").fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onNodeWithTag("file_node_src").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("file_node_src/large.js").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("file_node_src/large.js").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("editor_tab_src/large.js").fetchSemanticsNodes().isNotEmpty()
    }

    // Verify 450-line file renders gutter up to line 450 cleanly (not capped at 400!)
    composeTestRule.onNodeWithContentDescription("Line numbers 1 to 450").assertExists()

    // Test Mobile Explorer collapse/expand toggle for spacious editor canvas
    composeTestRule.onNodeWithTag("explorer_toggle_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertEquals(0, composeTestRule.onAllNodesWithTag("file_node_index.html").fetchSemanticsNodes().size)
    composeTestRule.onNodeWithTag("explorer_toggle_button").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("file_node_index.html").fetchSemanticsNodes().isNotEmpty()
    }

    // Test Hardware keyboard shortcut Ctrl+F opens Find & Replace bar
    composeTestRule.onNodeWithTag("workspace_editor_canvas_container").performScrollTo()
    composeTestRule.onNodeWithTag("workspace_file_editor_input").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_file_editor_input").assertIsFocused()
    composeTestRule.onNodeWithTag("workspace_file_editor_input").performKeyInput {
      withKeyDown(Key.CtrlLeft) { pressKey(Key.F) }
    }
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("editor_find_panel").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("editor_find_input").performScrollTo().performTextInput("entry_450")
    composeTestRule.onNodeWithTag("editor_replace_input").performScrollTo().performTextInput("finalEntry")
    composeTestRule.onNodeWithTag("editor_replace_all_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(workspaceVm.uiState.value.editorContent.contains("finalEntry"))

    // Test Undo & Redo toolbar buttons
    composeTestRule.onNodeWithTag("workspace_editor_status_label").performScrollTo()
    composeTestRule.onNodeWithTag("editor_undo_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(workspaceVm.uiState.value.editorContent.contains("entry_450"))
    composeTestRule.onNodeWithTag("editor_redo_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(workspaceVm.uiState.value.editorContent.contains("finalEntry"))

    // Close find panel & test Code Folding block toggle
    composeTestRule.onNodeWithTag("editor_find_close_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("workspace_editor_status_label").performScrollTo()
    composeTestRule.onNodeWithTag("editor_fold_button").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("editor_fold_block_1").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("editor_fold_block_1").performClick()
    composeTestRule.waitForIdle()
    assertTrue(1 in workspaceVm.uiState.value.activeEditorTab!!.foldedStartLines)
    // Expand all folds again
    composeTestRule.onNodeWithTag("editor_fold_button").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("editor_expand_all_folds_button").performClick()
    composeTestRule.waitForIdle()
    assertTrue(workspaceVm.uiState.value.activeEditorTab!!.foldedStartLines.isEmpty())

    // Test Accessory Bar inserts "{}" cleanly
    composeTestRule.onNodeWithTag("editor_accessory_container").performScrollTo()
    composeTestRule.onNodeWithTag("accessory_key_braces").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(workspaceVm.uiState.value.editorContent.contains("{}"))

    // Hardware Ctrl+S saves immediately -> "Saved"
    composeTestRule.onNodeWithTag("workspace_editor_canvas_container").performScrollTo()
    composeTestRule.onNodeWithTag("workspace_file_editor_input").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_file_editor_input").assertIsFocused()
    composeTestRule.onNodeWithTag("workspace_file_editor_input").performKeyInput {
      withKeyDown(Key.CtrlLeft) { pressKey(Key.S) }
    }
    composeTestRule.waitUntil(3_000L) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      !workspaceVm.uiState.value.hasUnsavedChanges
    }
    composeTestRule.onNodeWithTag("workspace_editor_status_label").performScrollTo().assertTextContains("Saved")

    // Edit index.html tab so it's dirty, then attempt close -> Unsaved Changes confirmation dialog -> Save & Close
    composeTestRule.onNodeWithTag("editor_recent_files_button").performScrollTo()
    composeTestRule.onNodeWithTag("editor_tab_index.html").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("workspace_file_editor_input")
      .performScrollTo()
      .performTextReplacement("<!doctype html><html><body>Updated Tab</body></html>")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("editor_recent_files_button").performScrollTo()
    composeTestRule.onNodeWithTag("close_tab_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("unsaved_tab_close_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("unsaved_close_save").performClick()
    composeTestRule.waitUntil(3_000L) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("editor_tab_index.html").fetchSemanticsNodes().isEmpty()
    }

    // Reopen closed index.html from Recent Files dropdown
    composeTestRule.onNodeWithTag("editor_recent_files_button").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("recent_file_index.html").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("recent_file_index.html").performClick()
    composeTestRule.waitUntil(3_000L) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("editor_tab_index.html").fetchSemanticsNodes().isNotEmpty()
    }

    // Move index.html -> src/index.html via File Explorer Move action
    composeTestRule.onNodeWithTag("move_file_index.html").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("move_workspace_entry_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("move_folder_chip_src").performClick()
    composeTestRule.onNodeWithTag("move_entry_confirm_button").performClick()
    composeTestRule.waitUntil(3_000L) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      composeTestRule.onAllNodesWithTag("file_node_src/index.html").fetchSemanticsNodes().isNotEmpty()
    }
    val projectDir = fileService.projectDirectory(project.id)
    assertTrue(projectDir.resolve("src/index.html").exists())
    assertFalse(projectDir.resolve("index.html").exists())
  }

  @Test
  fun `ime insets hide bottom floating nav bar, preserve focus and input, and keep dialog and ai composer accessible`() {
    val (projectService, _, extras) = setupEnvironment()
    val projectRepo = extras.first
    val providerService = extras.second
    val db = openDb!!
    val storage = FakePreferencesStorage()

    runBlocking {
      providerService.createProvider(
        CreateProviderRequest(
          name = "Studio Model",
          preset = ProviderPreset.OPENAI_COMPATIBLE,
          configDraft =
            ApiConfigDraft(
              label = "Primary",
              baseUrl = "https://api.example.com/v1",
              adapterType = ProviderAdapterType.OPENAI_CHAT_COMPLETIONS,
            ),
          rawApiKey = "sk-test-ime",
          models = listOf(DraftModelInput("gpt-test", "GPT Test", isDefault = true)),
        )
      )
      projectService.createProject(
        CreateProjectRequest(
          name = "IME Layout Check",
          type = ProjectType.WEB_APP,
          framework = ProjectFramework.VANILLA_WEB,
        )
      )
    }

    var rootHostView: View? = null

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
        rootHostView = LocalView.current
        OasisAppShell(
          appShellViewModel = AppShellViewModel(storage, projectRepo, RoomProviderRepository(db.providerDao(), InMemoryCredentialVault())),
          projectsViewModel = ProjectsViewModel(projectService, storage),
          projectWorkspaceViewModel = ProjectWorkspaceViewModel(projectService, providerService),
          providersViewModel = ProvidersViewModel(providerService),
          settingsViewModel = SettingsViewModel(storage),
        )
      }
    }

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("mobile_floating_nav").fetchSemanticsNodes().isNotEmpty()
    }

    // Initially, floating bottom nav is visible and no IME is requested unprompted
    composeTestRule.onNodeWithTag("mobile_floating_nav").assertIsDisplayed()

    // Navigate into workspace -> AI mode -> focus AI prompt input
    composeTestRule.onNodeWithText("IME Layout Check").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_mode_ai").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("workspace_mode_ai").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("workspace_ai_prompt_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule
      .onNodeWithTag("workspace_ai_prompt_input")
      .performScrollTo()
      .performTextInput("Draft header layout")

    // Simulate soft keyboard (IME) opening with a realistic 280dp height on the Android root view
    composeTestRule.runOnUiThread {
      val host = rootHostView!!
      val imePx = (280f * host.resources.displayMetrics.density).toInt().coerceAtLeast(280)
      val insetsWithIme =
        WindowInsetsCompat.Builder()
          .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
          .build()
      ViewCompat.dispatchApplyWindowInsets(host, insetsWithIme)
    }
    composeTestRule.waitForIdle()

    // Bottom floating nav bar hides when IME opens; typed text & send button stay accessible
    assertEquals(0, composeTestRule.onAllNodesWithTag("mobile_floating_nav").fetchSemanticsNodes().size)
    composeTestRule.onNodeWithTag("workspace_ai_prompt_input").assertTextContains("Draft header layout")
    composeTestRule.onNodeWithTag("workspace_ai_send_button").assertIsDisplayed()

    // Switch back to Manual mode -> open New File Modal Dialog while IME insets remain active -> confirm button stays visible!
    composeTestRule.onNodeWithTag("workspace_mode_manual").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("workspace_new_file_button").performScrollTo().performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("new_file_dialog").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("new_file_path_input").performTextInput("src/ime_safe.ts")
    composeTestRule.onNodeWithTag("new_file_confirm_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("new_file_confirm_button").performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("file_node_src/ime_safe.ts").fetchSemanticsNodes().isNotEmpty()
    }

    // Dismiss IME & go back to Projects screen -> mobile floating nav bar returns!
    composeTestRule.runOnUiThread {
      val host = rootHostView!!
      val insetsNoIme =
        WindowInsetsCompat.Builder()
          .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 0))
          .build()
      ViewCompat.dispatchApplyWindowInsets(host, insetsNoIme)
    }
    composeTestRule.onNodeWithTag("header_back_button").performClick()
    composeTestRule.waitUntil(3_000L) {
      composeTestRule.onAllNodesWithTag("mobile_floating_nav").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("mobile_floating_nav").assertIsDisplayed()
  }
}
