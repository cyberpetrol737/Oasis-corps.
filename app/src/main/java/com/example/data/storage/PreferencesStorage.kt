package com.example.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppSettings
import com.example.domain.model.McpGlobalSettings
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.ProjectDisplayMode
import com.example.domain.model.StartupDestination
import com.example.ui.theme.OasisThemeMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.oasisPreferencesDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "oasis_appearance_prefs")

interface PreferencesStorage {
  val settings: Flow<AppSettings>
  val lastVisitedRoute: Flow<String?>
  val storageReady: StateFlow<Boolean>
  val storageError: StateFlow<String?>

  val mcpSettings: Flow<McpGlobalSettings>
    get() = flowOf(McpGlobalSettings())

  suspend fun setThemeMode(mode: OasisThemeMode)
  suspend fun setCompactDensity(enabled: Boolean)
  suspend fun setConfirmDestructiveActions(enabled: Boolean)
  suspend fun setStartupDestination(destination: StartupDestination)
  suspend fun setProjectDisplayMode(mode: ProjectDisplayMode)
  suspend fun setMasterLoopingEnabled(enabled: Boolean) {}
  suspend fun setLastVisitedRoute(route: String)
  suspend fun saveMcpGlobalSettings(settings: McpGlobalSettings) {}
  suspend fun resetToDefaults()
}

class DataStorePreferencesStorage(private val context: Context) : PreferencesStorage {

  private object Keys {
    val THEME_MODE = stringPreferencesKey("selected_theme_mode")
    val COMPACT_DENSITY = booleanPreferencesKey("compact_density")
    val CONFIRM_DESTRUCTIVE = booleanPreferencesKey("confirm_destructive_actions")
    val STARTUP_ROUTE = stringPreferencesKey("startup_route")
    val PROJECT_DISPLAY_MODE = stringPreferencesKey("project_display_mode")
    val MASTER_LOOPING_ENABLED = booleanPreferencesKey("master_looping_enabled")
    val LAST_VISITED_ROUTE = stringPreferencesKey("last_visited_route")
    val MCP_SETTINGS_JSON = stringPreferencesKey("mcp_global_settings_json")
  }

  private val _storageReady = MutableStateFlow(true)
  override val storageReady: StateFlow<Boolean> = _storageReady.asStateFlow()

  private val _storageError = MutableStateFlow<String?>(null)
  override val storageError: StateFlow<String?> = _storageError.asStateFlow()

  private val safeDataFlow: Flow<Preferences> =
    context.oasisPreferencesDataStore.data.catch { exception ->
      if (exception is IOException || exception is IllegalStateException) {
        _storageReady.value = false
        _storageError.value = "Unable to read saved preferences; using defaults."
        emit(emptyPreferences())
      } else {
        throw exception
      }
    }

  override val settings: Flow<AppSettings> =
    safeDataFlow.map { prefs -> parsePreferencesSafely(prefs) }

  override val lastVisitedRoute: Flow<String?> =
    safeDataFlow.map { prefs -> prefs[Keys.LAST_VISITED_ROUTE] }

  override suspend fun setThemeMode(mode: OasisThemeMode) {
    safeEdit { prefs -> prefs[Keys.THEME_MODE] = mode.storageKey }
  }

  override suspend fun setCompactDensity(enabled: Boolean) {
    safeEdit { prefs -> prefs[Keys.COMPACT_DENSITY] = enabled }
  }

  override suspend fun setConfirmDestructiveActions(enabled: Boolean) {
    safeEdit { prefs -> prefs[Keys.CONFIRM_DESTRUCTIVE] = enabled }
  }

  override suspend fun setStartupDestination(destination: StartupDestination) {
    safeEdit { prefs -> prefs[Keys.STARTUP_ROUTE] = destination.route }
  }

  override suspend fun setProjectDisplayMode(mode: ProjectDisplayMode) {
    safeEdit { prefs -> prefs[Keys.PROJECT_DISPLAY_MODE] = mode.storageKey }
  }

  override suspend fun setMasterLoopingEnabled(enabled: Boolean) {
    safeEdit { prefs -> prefs[Keys.MASTER_LOOPING_ENABLED] = enabled }
  }

  override val mcpSettings: Flow<McpGlobalSettings> =
    safeDataFlow.map { prefs -> parseMcpSettingsSafely(prefs[Keys.MCP_SETTINGS_JSON]) }

  override suspend fun setLastVisitedRoute(route: String) {
    safeEdit { prefs -> prefs[Keys.LAST_VISITED_ROUTE] = route }
  }

  override suspend fun saveMcpGlobalSettings(settings: McpGlobalSettings) {
    val json =
      JSONObject()
        .put("defaultPermissionPolicy", settings.defaultPermissionPolicy.name)
        .put("defaultTimeoutMs", settings.defaultTimeoutMs.coerceIn(2_000L, 120_000L))
        .put("maxResultCharsForContext", settings.maxResultCharsForContext.coerceIn(1_000, 40_000))
        .put("maxExposedToolsInContext", settings.maxExposedToolsInContext.coerceIn(1, 64))
        .put("allowInsecureLocalDevHttp", settings.allowInsecureLocalDevHttp)
        .put("diagnosticVerboseLogging", settings.diagnosticVerboseLogging)
        .toString()
    safeEdit { prefs -> prefs[Keys.MCP_SETTINGS_JSON] = json }
  }

  override suspend fun resetToDefaults() {
    safeEdit { prefs ->
      prefs[Keys.THEME_MODE] = OasisThemeMode.BLACK.storageKey
      prefs[Keys.COMPACT_DENSITY] = false
      prefs[Keys.CONFIRM_DESTRUCTIVE] = true
      prefs[Keys.STARTUP_ROUTE] = StartupDestination.DASHBOARD.route
      prefs[Keys.PROJECT_DISPLAY_MODE] = ProjectDisplayMode.LIST.storageKey
      prefs[Keys.MASTER_LOOPING_ENABLED] = true
    }
  }

  private suspend fun safeEdit(
    block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit,
  ) {
    try {
      context.oasisPreferencesDataStore.edit(block)
      _storageReady.value = true
      _storageError.value = null
    } catch (e: IOException) {
      _storageReady.value = false
      _storageError.value = "Could not persist settings changes."
    } catch (e: Exception) {
      _storageReady.value = false
      _storageError.value = "Unexpected storage error while saving preferences."
    }
  }

  companion object {
    internal fun parsePreferencesSafely(prefs: Preferences): AppSettings =
      AppSettings(
        themeMode = OasisThemeMode.fromStorageKey(prefs[Keys.THEME_MODE]),
        compactDensity = prefs[Keys.COMPACT_DENSITY] ?: false,
        confirmDestructiveActions = prefs[Keys.CONFIRM_DESTRUCTIVE] ?: true,
        startupDestination = StartupDestination.fromRoute(prefs[Keys.STARTUP_ROUTE]),
        projectDisplayMode = ProjectDisplayMode.fromStorageKey(prefs[Keys.PROJECT_DISPLAY_MODE]),
        masterLoopingEnabled = prefs[Keys.MASTER_LOOPING_ENABLED] ?: true,
      )

    internal fun parseRawThemeKey(rawKey: String?): OasisThemeMode =
      OasisThemeMode.fromStorageKey(rawKey)

    internal fun parseMcpSettingsSafely(rawJson: String?): McpGlobalSettings {
      if (rawJson.isNullOrBlank()) return McpGlobalSettings()
      val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return McpGlobalSettings()
      return McpGlobalSettings(
        defaultPermissionPolicy =
          McpToolPermissionPolicy.fromStorageKey(obj.optString("defaultPermissionPolicy"))
            .let { if (it == McpToolPermissionPolicy.INHERIT_SERVER) McpToolPermissionPolicy.DENY else it },
        defaultTimeoutMs = obj.optLong("defaultTimeoutMs", 20_000L).coerceIn(2_000L, 120_000L),
        maxResultCharsForContext = obj.optInt("maxResultCharsForContext", 12_000).coerceIn(1_000, 40_000),
        maxExposedToolsInContext = obj.optInt("maxExposedToolsInContext", 24).coerceIn(1, 64),
        allowInsecureLocalDevHttp = obj.optBoolean("allowInsecureLocalDevHttp", false),
        diagnosticVerboseLogging = obj.optBoolean("diagnosticVerboseLogging", false),
      )
    }
  }
}
