package com.example

import android.content.Context
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.data.storage.DataStorePreferencesStorage
import com.example.domain.model.AppSettings
import com.example.domain.model.StartupDestination
import com.example.ui.navigation.OasisRoutes
import com.example.ui.theme.OasisThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferencesStorageTest {

  @Test
  fun `invalid or corrupted theme keys fall back safely to BLACK`() {
    assertEquals(OasisThemeMode.BLACK, DataStorePreferencesStorage.parseRawThemeKey(null))
    assertEquals(OasisThemeMode.BLACK, DataStorePreferencesStorage.parseRawThemeKey(""))
    assertEquals(OasisThemeMode.BLACK, DataStorePreferencesStorage.parseRawThemeKey("cyberpunk_neon"))
    assertEquals(OasisThemeMode.WHITE, DataStorePreferencesStorage.parseRawThemeKey("white"))
    assertEquals(OasisThemeMode.AMOLED, DataStorePreferencesStorage.parseRawThemeKey("amoled"))
  }

  @Test
  fun `empty preferences yield clean defaults`() {
    val parsed = DataStorePreferencesStorage.parsePreferencesSafely(emptyPreferences())
    assertEquals(AppSettings(), parsed)
    assertEquals(OasisThemeMode.BLACK, parsed.themeMode)
    assertFalse(parsed.compactDensity)
    assertTrue(parsed.confirmDestructiveActions)
    assertEquals(StartupDestination.DASHBOARD, parsed.startupDestination)
  }

  @Test
  fun `datastore persists theme and workspace settings across storage reads`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val storage = DataStorePreferencesStorage(context)

    storage.setThemeMode(OasisThemeMode.AMOLED)
    storage.setCompactDensity(true)
    storage.setConfirmDestructiveActions(false)
    storage.setStartupDestination(StartupDestination.PROJECTS)

    val saved = storage.settings.first()
    assertEquals(OasisThemeMode.AMOLED, saved.themeMode)
    assertTrue(saved.compactDensity)
    assertFalse(saved.confirmDestructiveActions)
    assertEquals(StartupDestination.PROJECTS, saved.startupDestination)

    storage.resetToDefaults()
    val reset = storage.settings.first()
    assertEquals(AppSettings(), reset)
  }

  @Test
  fun `route validation handles known and unknown routes cleanly`() {
    assertTrue(OasisRoutes.isKnownRoute(OasisRoutes.DASHBOARD))
    assertTrue(OasisRoutes.isKnownRoute(OasisRoutes.PROJECTS))
    assertTrue(OasisRoutes.isKnownRoute(OasisRoutes.PROJECT_CREATE))
    assertTrue(OasisRoutes.isKnownRoute(OasisRoutes.PROVIDERS))
    assertTrue(OasisRoutes.isKnownRoute(OasisRoutes.SETTINGS))

    assertFalse(OasisRoutes.isKnownRoute("ai_workspace"))
    assertFalse(OasisRoutes.isKnownRoute("nonexistent/route"))
    assertNull(OasisRoutes.resolveOrNull("nonexistent/route"))
    assertEquals(OasisRoutes.PROJECTS, OasisRoutes.resolveOrNull(OasisRoutes.PROJECTS))

    // Legacy stored startup preference maps cleanly without crashing
    assertEquals(StartupDestination.DASHBOARD, StartupDestination.fromRoute("ai_workspace"))
    assertEquals(StartupDestination.PROVIDERS, StartupDestination.fromRoute(OasisRoutes.PROVIDERS))
  }
}
