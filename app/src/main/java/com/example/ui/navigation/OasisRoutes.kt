package com.example.ui.navigation

import com.example.R
import com.example.ui.components.OasisNavDestination

object OasisRoutes {
  const val DASHBOARD = "dashboard"
  const val PROJECTS = "projects"
  const val PROJECT_CREATE = "projects/create"
  const val ARG_PROJECT_ID = "projectId"
  const val PROJECT_WORKSPACE = "projects/workspace/{$ARG_PROJECT_ID}"
  const val PROVIDERS = "providers"
  const val PROVIDER_CREATE = "providers/create"
  const val MCP_MOTHERSHIP = "mcp"
  const val CREATE_TEAMS = "teams"
  const val CREATE_TEAMS_PROJECT = "teams/{$ARG_PROJECT_ID}"
  const val SKILLS = "skills"
  const val SKILLS_PROJECT = "skills/{$ARG_PROJECT_ID}"
  const val SETTINGS = "settings"

  fun projectWorkspaceRoute(projectId: String): String = "projects/workspace/$projectId"

  fun createTeamsRoute(projectId: String? = null): String =
    if (projectId.isNullOrBlank()) CREATE_TEAMS else "teams/$projectId"

  fun skillsRoute(projectId: String? = null): String =
    if (projectId.isNullOrBlank()) SKILLS else "skills/$projectId"

  private val allKnownRoutes =
    setOf(
      DASHBOARD,
      PROJECTS,
      PROJECT_CREATE,
      PROJECT_WORKSPACE,
      PROVIDERS,
      PROVIDER_CREATE,
      MCP_MOTHERSHIP,
      CREATE_TEAMS,
      CREATE_TEAMS_PROJECT,
      SKILLS,
      SKILLS_PROJECT,
      SETTINGS,
    )

  fun isKnownRoute(route: String?): Boolean =
    route != null &&
      (route in allKnownRoutes ||
        route.startsWith("projects/workspace/") ||
        route.startsWith("teams/") ||
        route.startsWith("skills/"))

  fun resolveOrNull(route: String?): String? = if (isKnownRoute(route)) route else null

  fun titleResForRoute(route: String?): Int =
    when {
      route == DASHBOARD -> R.string.nav_dashboard
      route == PROJECTS -> R.string.nav_projects
      route == PROJECT_CREATE -> R.string.nav_project_create
      route == PROJECT_WORKSPACE || route?.startsWith("projects/workspace/") == true ->
        R.string.nav_project_workspace
      route == PROVIDERS -> R.string.nav_providers
      route == PROVIDER_CREATE -> R.string.nav_provider_create
      route == MCP_MOTHERSHIP -> R.string.nav_mcp_mothership
      route == CREATE_TEAMS || route == CREATE_TEAMS_PROJECT || route?.startsWith("teams/") == true ->
        R.string.nav_create_teams
      route == SKILLS || route == SKILLS_PROJECT || route?.startsWith("skills/") == true ->
        R.string.nav_skills
      route == SETTINGS -> R.string.nav_settings
      else -> R.string.nav_dashboard
    }

  fun navDestinationForRoute(route: String?): OasisNavDestination? =
    when {
      route == DASHBOARD -> OasisNavDestination.DASHBOARD
      route == PROJECTS ||
        route == PROJECT_CREATE ||
        route == PROJECT_WORKSPACE ||
        route?.startsWith("projects/workspace/") == true -> OasisNavDestination.PROJECTS
      route == PROVIDERS || route == PROVIDER_CREATE -> OasisNavDestination.PROVIDERS
      route == SETTINGS -> OasisNavDestination.SETTINGS
      else -> null
    }
}
