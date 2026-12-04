package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.RoomProjectRepository
import com.example.domain.model.AppSettings
import com.example.domain.model.ProjectDisplayMode
import com.example.domain.model.StartupDestination
import com.example.ui.navigation.OasisAppShell
import com.example.ui.state.AppShellViewModel
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.state.ProjectsViewModel
import com.example.ui.state.ProvidersViewModel
import com.example.ui.state.SettingsViewModel
import com.example.ui.theme.OasisTheme
import com.example.ui.theme.OasisThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal class FakePreferencesStorage(
  initialSettings: AppSettings = AppSettings(),
) : PreferencesStorage {
  private val _settings = MutableStateFlow(initialSettings)
  override val settings: Flow<AppSettings> = _settings.asStateFlow()

  private val _lastVisitedRoute = MutableStateFlow<String?>(null)
  override val lastVisitedRoute: Flow<String?> = _lastVisitedRoute.asStateFlow()

  private val _storageReady = MutableStateFlow(true)
  override val storageReady: StateFlow<Boolean> = _storageReady.asStateFlow()

  private val _storageError = MutableStateFlow<String?>(null)
  override val storageError: StateFlow<String?> = _storageError.asStateFlow()

  override suspend fun setThemeMode(mode: OasisThemeMode) {
    _settings.value = _settings.value.copy(themeMode = mode)
  }

  override suspend fun setCompactDensity(enabled: Boolean) {
    _settings.value = _settings.value.copy(compactDensity = enabled)
  }

  override suspend fun setConfirmDestructiveActions(enabled: Boolean) {
    _settings.value = _settings.value.copy(confirmDestructiveActions = enabled)
  }

  override suspend fun setStartupDestination(destination: StartupDestination) {
    _settings.value = _settings.value.copy(startupDestination = destination)
  }

  override suspend fun setProjectDisplayMode(mode: ProjectDisplayMode) {
    _settings.value = _settings.value.copy(projectDisplayMode = mode)
  }

  override suspend fun setLastVisitedRoute(route: String) {
    _lastVisitedRoute.value = route
  }

  override suspend fun resetToDefaults() {
    _settings.value = AppSettings()
  }

  fun currentSettings(): AppSettings = _settings.value
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class OasisShellRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var openDb: OasisDatabase? = null

  @After
  fun tearDown() {
    openDb?.close()
    openDb = null
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
  }

  private fun launchShell(
    storage: FakePreferencesStorage = FakePreferencesStorage(),
    initialRouteOverride: String? = null,
  ) {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    openDb = db

    val projectRepo = RoomProjectRepository(db.projectDao())
    val fileService = ProjectFileService(context, db.projectDao())
    val projectService = ProjectService(projectRepo, fileService)
    val credentialVault = com.example.data.security.InMemoryCredentialVault()
    val providerRepo = com.example.data.storage.RoomProviderRepository(db.providerDao(), credentialVault)
    val providerService = com.example.data.providers.ProviderService(providerRepo, credentialVault)

    val appShellVm = AppShellViewModel(storage, projectRepo, providerRepo)
    val projectsVm = ProjectsViewModel(projectService, storage)
    val projectWorkspaceVm = ProjectWorkspaceViewModel(projectService, providerService)
    val providersVm = ProvidersViewModel(providerService)
    val settingsVm = SettingsViewModel(storage)

    composeTestRule.setContent {
      OasisTheme(themeMode = storage.currentSettings().themeMode) {
        OasisAppShell(
          appShellViewModel = appShellVm,
          projectsViewModel = projectsVm,
          projectWorkspaceViewModel = projectWorkspaceVm,
          providersViewModel = providersVm,
          settingsViewModel = settingsVm,
          initialRouteOverride = initialRouteOverride,
        )
      }
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000L) {
      composeTestRule.onAllNodesWithTag("screen_dashboard").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()
  }

  @Test
  fun `startup opens dashboard and navigates across all four primary destinations`() {
    launchShell()

    composeTestRule.onNodeWithTag("screen_dashboard").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mobile_floating_nav").assertIsDisplayed()
    assertEquals(0, composeTestRule.onAllNodesWithTag("nav_workspace").fetchSemanticsNodes().size)

    composeTestRule.onNodeWithTag("nav_projects").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_projects").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_providers").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_providers").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_settings").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_settings").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_dashboard").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dashboard_open_projects_button").assertIsDisplayed()
  }

  @Test
  fun `project creation entry routes cleanly and returns back`() {
    launchShell()

    composeTestRule.onNodeWithTag("dashboard_create_project_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_project_create").assertIsDisplayed()

    composeTestRule.onNodeWithTag("header_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("screen_dashboard").assertIsDisplayed()
  }

  @Test
  fun `unknown route redirects to dashboard with notification`() {
    launchShell(initialRouteOverride = "invalid/unknown/path")

    composeTestRule.onNodeWithTag("screen_dashboard").assertIsDisplayed()
    composeTestRule.onNodeWithTag("oasis_toast_banner").assertIsDisplayed()
  }

  @Test
  fun `settings theme switching updates storage and confirmation dialog resets defaults`() {
    val storage = FakePreferencesStorage()
    launchShell(storage = storage)

    composeTestRule.onNodeWithTag("nav_settings").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("theme_chip_white").performClick()
    composeTestRule.waitForIdle()
    assertEquals(OasisThemeMode.WHITE, storage.currentSettings().themeMode)

    composeTestRule.onNodeWithTag("theme_chip_amoled").performClick()
    composeTestRule.waitForIdle()
    assertEquals(OasisThemeMode.AMOLED, storage.currentSettings().themeMode)

    composeTestRule.onNodeWithTag("switch_compact_density").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertEquals(true, storage.currentSettings().compactDensity)

    composeTestRule.onNodeWithTag("settings_reset_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("oasis_confirmation_dialog").assertIsDisplayed()

    composeTestRule.onNodeWithTag("confirm_dialog_accept").performClick()
    composeTestRule.waitForIdle()
    assertEquals(OasisThemeMode.BLACK, storage.currentSettings().themeMode)
    assertEquals(false, storage.currentSettings().compactDensity)
  }

  @Test
  fun `projects search input accepts text and updates empty search state`() {
    launchShell()

    composeTestRule.onNodeWithTag("nav_projects").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("projects_search_input").performTextInput("oasis-engine")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("No projects match \"oasis-engine\".").assertIsDisplayed()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w840dp-h1000dp")
  fun `expanded width switches to side navigation rail`() {
    launchShell()

    composeTestRule.onNodeWithTag("desktop_side_rail").assertIsDisplayed()
    composeTestRule.onNodeWithTag("screen_dashboard").assertIsDisplayed()
  }
}
