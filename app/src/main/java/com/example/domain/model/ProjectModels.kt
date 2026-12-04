package com.example.domain.model

enum class ProjectType(
  val displayName: String,
  val description: String,
  val defaultIconKey: String,
) {
  ANDROID_APP(
    displayName = "Android Application",
    description = "Native Android app project structured for Kotlin and Jetpack Compose.",
    defaultIconKey = "android",
  ),
  WEB_APP(
    displayName = "Web Application",
    description = "Interactive web application project built with modular UI and scripts.",
    defaultIconKey = "web",
  ),
  WEBSITE(
    displayName = "Website",
    description = "Static multi-file website with HTML, stylesheets, scripts, and assets.",
    defaultIconKey = "globe",
  ),
  GAME(
    displayName = "Game",
    description = "Game project structure for HTML5 Canvas, Godot, or custom engine assets.",
    defaultIconKey = "gamepad",
  ),
  PYTHON(
    displayName = "Python Project",
    description = "Python source package or script project with structured modules.",
    defaultIconKey = "terminal",
  ),
  CPP(
    displayName = "C/C++ Project",
    description = "Native C/C++ source project with CMake or standalone build layout.",
    defaultIconKey = "memory",
  ),
  JS_TS(
    displayName = "JS / TypeScript",
    description = "Modular JavaScript or TypeScript package and utility library.",
    defaultIconKey = "code",
  ),
  BLANK(
    displayName = "Blank Project",
    description = "Clean empty project workspace with metadata and README.",
    defaultIconKey = "folder",
  ),
}

enum class ProjectFramework(
  val displayName: String,
  val supportedTypes: Set<ProjectType>,
  val runtimeName: String,
  val buildCompatibility: BuildCompatibility,
  val templateId: String,
  val description: String,
) {
  KOTLIN_COMPOSE(
    displayName = "Kotlin + Jetpack Compose",
    supportedTypes = setOf(ProjectType.ANDROID_APP),
    runtimeName = "Android Runtime (ART)",
    buildCompatibility = BuildCompatibility.NATIVE_ANDROID_APK,
    templateId = "android_kotlin_compose",
    description = "Standard Gradle Kotlin DSL project with MainActivity and Compose entry point.",
  ),
  REACT_TS(
    displayName = "React + TypeScript",
    supportedTypes = setOf(ProjectType.WEB_APP),
    runtimeName = "Browser / Android WebView",
    buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
    templateId = "web_react_ts",
    description = "Component-driven TypeScript web app ready for browser preview and wrapper packaging.",
  ),
  VANILLA_WEB(
    displayName = "Vanilla HTML / CSS / JS",
    supportedTypes = setOf(ProjectType.WEB_APP),
    runtimeName = "Browser / Android WebView",
    buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
    templateId = "web_vanilla",
    description = "Lightweight web app without external bundler overhead.",
  ),
  STATIC_SITE(
    displayName = "Static HTML / CSS / JS",
    supportedTypes = setOf(ProjectType.WEBSITE),
    runtimeName = "Browser / Android WebView",
    buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
    templateId = "website_static",
    description = "Classic website layout with index.html, styles.css, script.js, and assets/.",
  ),
  WEB_GAME(
    displayName = "Web-Based Canvas Game",
    supportedTypes = setOf(ProjectType.GAME),
    runtimeName = "HTML5 Canvas / WebView",
    buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
    templateId = "game_web_canvas",
    description = "2D browser game loop ready for mobile WebView preview and wrapper APK export.",
  ),
  GODOT_PROJECT(
    displayName = "Godot Project Structure",
    supportedTypes = setOf(ProjectType.GAME),
    runtimeName = "Godot 4 Engine",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "game_godot",
    description = "Godot project.godot, scenes, and GDScript structure (requires Godot export templates to build APK).",
  ),
  BLANK_GAME(
    displayName = "Blank Game Workspace",
    supportedTypes = setOf(ProjectType.GAME),
    runtimeName = "Custom Engine",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "game_blank",
    description = "Empty src/ and assets/ hierarchy for custom game development.",
  ),
  PYTHON_STANDARD(
    displayName = "Standard Python Project",
    supportedTypes = setOf(ProjectType.PYTHON),
    runtimeName = "Python 3",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "python_standard",
    description = "Structured Python package with src/, main.py, and requirements.txt.",
  ),
  PYTHON_SCRIPT(
    displayName = "Script-Based Python",
    supportedTypes = setOf(ProjectType.PYTHON),
    runtimeName = "Python 3",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "python_script",
    description = "Lightweight single-entry Python script workspace.",
  ),
  CPP_CMAKE(
    displayName = "CMake C++ Project",
    supportedTypes = setOf(ProjectType.CPP),
    runtimeName = "Native C++17",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "cpp_cmake",
    description = "CMakeLists.txt project with include/ and src/ directories.",
  ),
  CPP_STANDARD(
    displayName = "Standard C/C++ Source",
    supportedTypes = setOf(ProjectType.CPP),
    runtimeName = "Native C++17",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "cpp_standard",
    description = "Direct C++ source layout with main.cpp.",
  ),
  TS_MODULE(
    displayName = "TypeScript Project",
    supportedTypes = setOf(ProjectType.JS_TS),
    runtimeName = "ES2022 / TypeScript",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "ts_module",
    description = "Typed module workspace with tsconfig.json and src/index.ts.",
  ),
  JS_MODULE(
    displayName = "JavaScript Project",
    supportedTypes = setOf(ProjectType.JS_TS),
    runtimeName = "ECMAScript Module",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "js_module",
    description = "Standard JavaScript workspace with package.json and src/index.js.",
  ),
  NONE(
    displayName = "Minimal Blank",
    supportedTypes = setOf(ProjectType.BLANK),
    runtimeName = "Workspace Files",
    buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
    templateId = "blank_project",
    description = "Clean empty directory with README.md and oasis.project.json.",
  );

  companion object {
    fun forProjectType(type: ProjectType): List<ProjectFramework> =
      entries.filter { type in it.supportedTypes }
  }
}

enum class TargetPlatform {
  ANDROID_APK,
  SOURCE_WORKSPACE,
}

enum class BuildCompatibility(
  val badgeLabel: String,
  val explanation: String,
) {
  NATIVE_ANDROID_APK(
    badgeLabel = "APK (Gradle)",
    explanation = "Configured for native Android APK compilation once the remote/cloud Gradle build runner is enabled.",
  ),
  WEB_WRAPPER_CANDIDATE(
    badgeLabel = "APK (WebView)",
    explanation = "Web/Canvas source project that can run in preview and be wrapped into an Android APK in the build stage.",
  ),
  SOURCE_ONLY_REQUIRES_TOOLCHAIN(
    badgeLabel = "Source Only",
    explanation = "Source workspace only; does not convert directly into an Android APK without a dedicated native runtime bridge.",
  ),
}

enum class ProjectStatus {
  ACTIVE,
  ARCHIVED,
  BUILDING,
  ERROR,
}

enum class ProjectSortOrder(val label: String) {
  RECENTLY_OPENED("Recently opened"),
  RECENTLY_MODIFIED("Recently modified"),
  RECENTLY_CREATED("Recently created"),
  ALPHABETICAL("Alphabetical"),
}

enum class ProjectFilter(val label: String) {
  ALL("All"),
  ANDROID("Android"),
  WEB("Web"),
  GAMES("Games"),
  PYTHON("Python"),
  CPP("C/C++"),
  ARCHIVED("Archived"),
}

enum class ProjectDisplayMode(val storageKey: String) {
  LIST("list"),
  GRID("grid");

  companion object {
    fun fromStorageKey(key: String?): ProjectDisplayMode =
      entries.firstOrNull { it.storageKey == key } ?: LIST
  }
}

data class Project(
  val id: String,
  val name: String,
  val description: String,
  val type: ProjectType,
  val framework: ProjectFramework,
  val runtime: String,
  val buildTarget: TargetPlatform = TargetPlatform.ANDROID_APK,
  val buildCompatibility: BuildCompatibility,
  val iconKey: String,
  val category: String = "",
  val templateId: String,
  val rootPath: String,
  val status: ProjectStatus = ProjectStatus.ACTIVE,
  val archived: Boolean = false,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
  val lastOpenedAtEpochMs: Long? = null,
  val version: Int = 1,
  val activeBranch: String? = null,
)

data class ProjectFile(
  val id: String,
  val projectId: String,
  val path: String,
  val name: String,
  val extension: String,
  val isDirectory: Boolean,
  val content: String?,
  val mimeType: String,
  val sizeBytes: Long,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

enum class ProjectActivityType(val label: String) {
  CREATED("Project created"),
  RENAMED("Project renamed"),
  METADATA_UPDATED("Metadata updated"),
  DUPLICATED("Project duplicated"),
  ARCHIVED("Project archived"),
  RESTORED("Project restored"),
  EXPORTED("Exported ZIP"),
  IMPORTED("Imported from ZIP"),
  FILE_CREATED("File created"),
  DIRECTORY_CREATED("Directory created"),
  FILE_UPDATED("File updated"),
  FILE_RENAMED("File renamed"),
  FILE_DELETED("File deleted"),
  AI_ASSIST_APPLIED("AI edit applied"),
  CHANGE_SET_PREPARED("Change set prepared"),
  CHANGE_SET_APPLIED("Change set applied"),
  CHANGE_SET_REJECTED("Change set rejected"),
  BUILD_APK_SUCCEEDED("Built Android APK"),
  BUILD_APK_FAILED("APK build failed"),
  EXPORTED_APK("Exported APK"),
  GIT_INITIALIZED("Initialized Git repository"),
  GIT_COMMITTED("Created Git commit"),
  GIT_BRANCH_CREATED("Created Git branch"),
  GIT_BRANCH_SWITCHED("Switched Git branch"),
  GIT_BRANCH_DELETED("Deleted Git branch"),
  GIT_MERGED("Merged Git branch"),
  GIT_RESTORED("Restored version from Git"),
  GIT_CONFLICT_RESOLVED("Resolved merge conflict"),
  GITHUB_REPO_LINKED("Linked GitHub remote"),
  GITHUB_CLONED("Cloned Git repository"),
  GITHUB_PUSHED("Pushed commits to remote"),
  GITHUB_PULLED("Pulled updates from remote"),
  DIAGNOSTICS_RUN("Ran project diagnostics"),
  TESTS_RUN("Ran automated checks & tests"),
  WEB_DEPLOYED("Deployed web project"),
  WEB_DEPLOY_FAILED("Web deployment failed"),
  RELEASE_CREATED("Created release"),
  RELEASE_EXPORTED("Exported release artifact"),
}

data class ProjectActivityEvent(
  val id: String,
  val projectId: String,
  val type: ProjectActivityType,
  val summary: String,
  val timestampEpochMs: Long,
)

enum class ProjectAiRole {
  USER,
  ASSISTANT,
  SYSTEM,
}

data class ProposedFileChange(
  val path: String,
  val content: String,
)

data class ProjectAiConversation(
  val id: String,
  val projectId: String,
  val title: String,
  val selectedProviderId: String? = null,
  val selectedConfigId: String? = null,
  val selectedModelId: String? = null,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

enum class ToolExecutionOutcome(val label: String) {
  READ("Read"),
  LISTED("Listed"),
  INSPECTED("Inspected"),
  EXECUTED("Executed"),
  STAGED_CHANGE("Staged for review"),
  CREATED_DIRECTORY("Created folder"),
  FAILED("Failed"),
  REJECTED("Blocked"),
}

data class WorkspaceToolTrace(
  val id: String,
  val toolName: String,
  val argumentsSummary: String,
  val outcome: ToolExecutionOutcome,
  val summary: String,
  val timestampEpochMs: Long,
)

data class ProjectAiMessage(
  val id: String,
  val projectId: String,
  val conversationId: String? = null,
  val role: ProjectAiRole,
  val content: String,
  val providerName: String? = null,
  val modelId: String? = null,
  val proposedFiles: List<ProposedFileChange> = emptyList(),
  val appliedPaths: Set<String> = emptySet(),
  val changeSetId: String? = null,
  val toolTraces: List<WorkspaceToolTrace> = emptyList(),
  val capabilityNotice: String? = null,
  val isError: Boolean = false,
  val createdAtEpochMs: Long,
)

enum class ChangeOperationType(val label: String) {
  CREATE("New file"),
  MODIFY("Modified"),
  DELETE("Delete"),
}

enum class FileChangeDecision(val label: String) {
  PENDING("Pending review"),
  APPLIED("Applied"),
  REJECTED("Rejected"),
  CONFLICT("Conflict detected"),
}

enum class ChangeSetStatus(val label: String) {
  PENDING("Pending review"),
  PARTIALLY_APPLIED("Partially applied"),
  APPLIED("Applied"),
  REJECTED("Rejected"),
  CONFLICT("Conflict"),
}

enum class DiffLineType {
  CONTEXT,
  ADDED,
  REMOVED,
}

data class DiffLine(
  val type: DiffLineType,
  val content: String,
  val oldLineNumber: Int? = null,
  val newLineNumber: Int? = null,
)

data class WorkspaceFileChangeEntry(
  val path: String,
  val operation: ChangeOperationType,
  val originalContent: String?,
  val proposedContent: String?,
  val baseContentHash: String,
  val proposedContentHash: String,
  val decision: FileChangeDecision = FileChangeDecision.PENDING,
  val conflictReason: String? = null,
  val diffLines: List<DiffLine> = emptyList(),
  val addedLines: Int = 0,
  val removedLines: Int = 0,
)

data class WorkspaceChangeSet(
  val id: String,
  val projectId: String,
  val conversationId: String? = null,
  val messageId: String? = null,
  val providerName: String? = null,
  val modelId: String? = null,
  val summary: String,
  val status: ChangeSetStatus = ChangeSetStatus.PENDING,
  val entries: List<WorkspaceFileChangeEntry>,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
)

data class PreparedFileChangeInput(
  val path: String,
  val operation: ChangeOperationType = ChangeOperationType.MODIFY,
  val proposedContent: String? = null,
)

data class ChangeSetApplyReport(
  val changeSet: WorkspaceChangeSet,
  val appliedPaths: List<String>,
  val skippedConflicts: List<String>,
  val errors: List<String>,
)

sealed interface ProjectOperationResult<out T> {
  data class Success<T>(val data: T) : ProjectOperationResult<T>
  data class Error(val message: String) : ProjectOperationResult<Nothing>
}
