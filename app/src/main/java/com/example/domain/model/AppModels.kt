package com.example.domain.model

import com.example.ui.theme.OasisThemeMode

enum class StartupDestination(val route: String, val label: String) {
  DASHBOARD("dashboard", "Dashboard"),
  PROJECTS("projects", "Projects"),
  PROVIDERS("providers", "Providers");

  companion object {
    fun fromRoute(route: String?): StartupDestination =
      entries.firstOrNull { it.route == route } ?: DASHBOARD
  }
}

data class AppSettings(
  val themeMode: OasisThemeMode = OasisThemeMode.BLACK,
  val compactDensity: Boolean = false,
  val confirmDestructiveActions: Boolean = true,
  val startupDestination: StartupDestination = StartupDestination.DASHBOARD,
  val projectDisplayMode: ProjectDisplayMode = ProjectDisplayMode.LIST,
  val masterLoopingEnabled: Boolean = true,
)

data class NavigationItem(
  val route: String,
  val label: String,
  val shortLabel: String,
)

data class AppVersionInfo(
  val versionName: String,
  val versionCode: Int,
  val applicationId: String,
)

data class SystemReadiness(
  val storageReady: Boolean,
  val configuredProvidersCount: Int = 0,
  val projectCount: Int = 0,
  val lastStorageError: String? = null,
)
