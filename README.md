# Oasis Corp

**Package ID:** `com.aistudio.oasiscorp.xvdqkp` · **Version:** `1.0` (`versionCode = 1`) · **Min SDK:** 24 · **Target/Compile SDK:** 36

Oasis Corp is an Android software development workspace and multi-agent AI orchestration environment built with Kotlin, Jetpack Compose (Material 3), Room, DataStore, OkHttp, and JGit.

---

## Architecture Overview

- **UI & Theme (`com.example.ui.*`)**: Jetpack Compose screens with Navigation Compose (`OasisAppShell`, `OasisRoutes`), responsive compact navigation bar / wide-screen rail layout, and three persistent themes (**Black**, **White**, **AMOLED**) with compact-density and destructive-confirmation preferences.
- **Persistence (`com.example.data.local`, `com.example.data.storage`)**:
  - **Room (`OasisDatabase` v21)** with deterministic schema migrations (`1 -> 21`) storing projects, files, workspace change sets, AI conversations/messages, build/publishing/Git bindings, providers/models/routing/usage history, scoped permissions, audit logs, MCP servers/tools/presets, Mother sessions/actions, teams/sessions/tasks, and installed skills/versions/assignments/execution history.
  - **DataStore (`DataStorePreferencesStorage`)** storing UI theme, density, startup screen, confirmation toggles, and the Create Teams **Master Looping** default toggle.
- **Security & Secret Isolation (`com.example.data.security`)**:
  - **`AndroidKeystoreCredentialVault`** encrypts secrets with AES-256-GCM in `filesDir/oasis_vault/*.enc` using Android Keystore (`allowBackup="false"`, excluded in `backup_rules.xml` and `data_extraction_rules.xml`).
  - **`PermissionAuthorizationEngine` & `ToolExecutionGateway`** enforce allow/prompt/deny policies across workspaces, MCP tools, skills, Mother actions, and teams, logging events to `SecurityAuditLogger` with secret redaction (`SensitiveDataRedactor`).

---

## Core Subsystems

### 1. External AI Providers & Model Routing
- Supports OpenAI-compatible gateways, Anthropic, Google Gemini, custom HTTP gateways, and self-hosted endpoints (`http://127.0.0.1` / `localhost` allowed in `network_security_config.xml`; HTTPS required elsewhere unless explicitly configured).
- Multi-key credential rotation, live connection checks, model discovery, token/cost tracking (`UsageTrackingService`), context budgeting (`ContextBudgetManager`), and `ModelRoutingEngine` (Manual, Automatic, Priority, and Task-Based routing with bounded failover).

### 2. Project Workspace, Code Editor, Diagnostics & Live Preview
- Multi-project sandbox filesystem (`ProjectFileService`) with file explorer, multi-tab code editor, undo/redo, diffable AI change sets (`WorkspaceChangeReviewService`), diagnostics/test runner (`ProjectDiagnosticsEngine`, `ProjectTestRunnerService`), and local loopback web preview (`LocalWebPreviewServer`).

### 3. Git & GitHub Integration
- Local Git commits, diffs, branches, merge/restore conflict workflows via JGit (`GitRepositoryService`).
- Remote sync (`GitRemoteSyncService`) and GitHub authentication (`GitHubAuthService`) supporting Personal Access Tokens and OAuth Device Flow.

### 4. Create Teams & Master Looping
- **`TeamOrchestrationEngine`**: Coordinates multi-model teams (Head, Specialists, Verifiers) with file-level locks (`TeamFileCoordinator`), independent verification (`TeamVerificationCoordinator`), conflict resolution, and per-run budgets.
- **Master Looping** (enabled by default in **Settings**, scoped strictly to Create Teams): routes the initial prompt exclusively to the **Head** agent to draft a structured feature roadmap for user review before dispatching tailored briefs across continuous verification cycles. Individual teams can opt in/out (`FOLLOW_GLOBAL`, `MASTER_LOOPING`, `ONE_SHOT`).

### 5. Universal Skills Engine
- Implements the open [Agent Skills](https://agentskills.io/) directory standard (`SKILL.md` YAML frontmatter + Markdown instructions + optional `scripts/`, `references/`, `assets/`).
- Supports Git repo, ZIP archive, local directory, and registry catalog inspection (`PreInstallSecurityInspectorDialog`), Skill Studio authoring/forking/version rollback, project/team/member scope precedence (`SkillActivationEngine`), and cross-model compatibility checks.

### 6. MCP Mothership & Mother Visible AI
- **`McpMothershipManager`**: Connects external HTTP/SSE MCP servers, discovers schemas, and registers tools into `ToolExecutionGateway`.
- **Presets (`McpPresetManager`)**: Google Workspace, YouTube, Instagram (OAuth 2.0 via custom scheme `com.aistudio.oasiscorp.xvdqkp:/oauth2redirect`), Higgsfield Creative AI, and **Mother Visible AI**.
- **Mother Visible AI**: Explicit user opt-in Accessibility Service (`MotherAccessibilityService`) + foreground pointer controls (`MotherForegroundService`, runtime `POST_NOTIFICATIONS`) + controlled in-app browser with persistent pause/stop controls and per-package allowlisting.

### 7. Android Build Runner & Publishing
- Inspects workspace compatibility (`ProjectBuildCompatibilityChecker`), manages Gradle/signing/build metadata (`BuildConfigurationManager`), dispatches builds to a user-configured remote Gradle runner (`RemoteGradleBuildExecutor`), verifies APK binary structure (`BuildArtifactStorage.verifyApkFile`), and exports verified APKs or ZIP/web releases (`ProjectPublishingService`).

---

## Setup & Build Instructions

### Prerequisites
- Android Studio / JDK 11+ / Android SDK Platform 36 (`compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`)
- Gradle (`gradle` CLI or Android Studio Gradle sync; **do not** commit `local.properties` or keystores)

### Local Build & Tests
```bash
# Compile debug APK (uses debugConfig in app/build.gradle.kts)
gradle :app:assembleDebug

# Run unit and Robolectric verification tests
gradle :app:testDebugUnitTest
```

### Secrets & Environment Variables
- Build-time config secrets are read via the Secrets Gradle Plugin from `.env` (gitignored; see `.env.example` for template placeholders). Never commit `.env` or hardcode API keys.
- Runtime provider keys, GitHub tokens, OAuth secrets, and hosting tokens are entered in-app and stored inside `AndroidKeystoreCredentialVault`.

---

## Release Signing & Distribution Checklist

`app/build.gradle.kts` reads release signing credentials exclusively from environment variables so private keys are never committed to source control:

| Environment Variable | Purpose |
| :--- | :--- |
| `KEYSTORE_PATH` | Path to release upload keystore (defaults to `${rootDir}/my-upload-key.jks`) |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password for key alias `upload` |

1. Generate or provide your release keystore outside version control (`*.jks`, `*.keystore`, `*.p12`, `*.apk`, `*.aab` are excluded in `.gitignore`).
2. Export `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` in your CI or release shell.
3. Build and sign the release APK:
   ```bash
   gradle :app:assembleRelease
   ```
4. Verify the signed APK signature and manifest metadata before distributing:
   ```bash
   $ANDROID_SDK_ROOT/build-tools/36.0.0/apksigner verify --verbose app/build/outputs/apk/release/app-release.apk
   $ANDROID_SDK_ROOT/build-tools/36.0.0/aapt2 dump badging app/build/outputs/apk/release/app-release.apk
   ```
5. Rename and upload **only** the verified binary (`Oasis.apk`) to your distribution release (for example, a dedicated binary release repository/tag without exposing private keys or source credentials).

---

## Implemented Capabilities vs. External Requirements & Limitations

- **Implemented On-Device**: All UI screens/themes, Room DB (v21) & migrations, DataStore preferences, AES-256-GCM vault (`AndroidKeystoreCredentialVault`), scoped permission engine & audit logs, Git local commit/diff/branching, code editor, change-set review, local loopback web preview, diagnostics, Master Looping state machine, Universal Skills parser/inspector/storage, and local verification suites.
- **Requires External Configuration / Endpoints**:
  - AI model calls require user-supplied provider API keys and network access (or reachable local server).
  - Android APK compilation from inside user projects requires a reachable external Gradle build runner (`RemoteGradleBuildExecutor` endpoint) — full Gradle toolchain execution does not run locally on the phone.
  - Web hosting deployment, GitHub remote push/Device Flow, Google/YouTube/Instagram OAuth, and Higgsfield require valid external credentials/client IDs and internet access.
- **Known Limitations**:
  - Hardware-backed Android Keystore encryption applies on physical/emulated Android devices; pure JVM unit-test environments fall back to an app-private AES wrapping key.
  - Device-level Accessibility actions by Mother require the user to manually enable **Oasis Mother AI Control** in Android System Accessibility Settings and grant notification permission on Android 13+.
