package com.example.data.storage

import com.example.data.local.ProjectDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.model.AndroidBuildRecord
import com.example.domain.model.BuildRunnerSettings
import com.example.domain.model.DiagnosticRunRecord
import com.example.domain.model.GitAuthorSettings
import com.example.domain.model.GitHubAccountSession
import com.example.domain.model.HiggsfieldGenerationJob
import com.example.domain.model.McpDiscoveredTool
import com.example.domain.model.McpPresetConnectionState
import com.example.domain.model.McpPresetId
import com.example.domain.model.McpServerConfig
import com.example.domain.model.MotherActionRecord
import com.example.domain.model.MotherSession
import com.example.domain.model.YouTubeQuotaState
import com.example.domain.model.Project
import com.example.domain.model.ProjectActivityEvent
import com.example.domain.model.ProjectAiConversation
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectBuildConfig
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectGitRemoteBinding
import com.example.domain.model.ProjectPreviewConfig
import com.example.domain.model.DeploymentRecord
import com.example.domain.model.HostingAccount
import com.example.domain.model.ProjectEnvVariable
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.ReleaseRecord
import com.example.domain.model.ScopedPermissionGrant
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.TeamDefinition
import com.example.domain.model.TeamSession
import com.example.domain.model.WorkflowRun
import com.example.domain.model.WorkspaceChangeSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Extensible persistence boundary for Oasis Corp projects, scoped files, activity logs,
 * multi-conversation AI history, and workspace change sets.
 */
interface ProjectRepository {
  val projects: Flow<List<Project>>
  fun observeProject(projectId: String): Flow<Project?>
  fun observeProjectFiles(projectId: String): Flow<List<ProjectFile>>
  fun observeProjectActivity(projectId: String): Flow<List<ProjectActivityEvent>>
  fun observeConversations(projectId: String): Flow<List<ProjectAiConversation>>
  suspend fun getConversations(projectId: String): List<ProjectAiConversation>
  suspend fun getConversationById(conversationId: String): ProjectAiConversation?
  suspend fun saveConversation(conversation: ProjectAiConversation)
  suspend fun deleteConversation(conversationId: String)
  fun observeAiMessages(projectId: String): Flow<List<ProjectAiMessage>>
  fun observeAiMessagesForConversation(conversationId: String): Flow<List<ProjectAiMessage>>
  suspend fun getAiMessagesForConversation(conversationId: String): List<ProjectAiMessage>
  suspend fun getAiMessageById(messageId: String): ProjectAiMessage?
  suspend fun saveAiMessage(message: ProjectAiMessage)
  suspend fun clearAiMessages(projectId: String)
  suspend fun clearAiMessagesForConversation(conversationId: String)
  fun observeChangeSets(projectId: String): Flow<List<WorkspaceChangeSet>>
  suspend fun getChangeSetsForProject(projectId: String): List<WorkspaceChangeSet>
  suspend fun getChangeSetById(changeSetId: String): WorkspaceChangeSet?
  suspend fun saveChangeSet(changeSet: WorkspaceChangeSet)
  suspend fun getProjectById(id: String): Project?
  suspend fun getFilesForProject(projectId: String): List<ProjectFile>
  suspend fun insertProjectGraph(
    project: Project,
    files: List<ProjectFile>,
    initialActivity: ProjectActivityEvent,
  )
  suspend fun updateProject(project: Project, activity: ProjectActivityEvent?)
  suspend fun deleteProjectById(projectId: String)
  fun observePreviewConfig(projectId: String): Flow<ProjectPreviewConfig?>
  suspend fun getPreviewConfig(projectId: String): ProjectPreviewConfig?
  suspend fun savePreviewConfig(config: ProjectPreviewConfig)

  fun observeBuildConfig(projectId: String): Flow<ProjectBuildConfig?>
  suspend fun getBuildConfig(projectId: String): ProjectBuildConfig?
  suspend fun saveBuildConfig(config: ProjectBuildConfig)

  fun observeBuildRecords(projectId: String): Flow<List<AndroidBuildRecord>>
  suspend fun getBuildRecords(projectId: String): List<AndroidBuildRecord>
  suspend fun getBuildRecordById(buildId: String): AndroidBuildRecord?
  suspend fun saveBuildRecord(record: AndroidBuildRecord)
  suspend fun deleteBuildRecordById(buildId: String)

  fun observeBuildRunnerSettings(): Flow<BuildRunnerSettings?>
  suspend fun getBuildRunnerSettings(): BuildRunnerSettings?
  suspend fun saveBuildRunnerSettings(settings: BuildRunnerSettings)

  fun observeGitAuthorSettings(): Flow<GitAuthorSettings?>
  suspend fun getGitAuthorSettings(): GitAuthorSettings?
  suspend fun saveGitAuthorSettings(settings: GitAuthorSettings)

  fun observeGitHubAccountSession(): Flow<GitHubAccountSession?>
  suspend fun getGitHubAccountSession(): GitHubAccountSession?
  suspend fun saveGitHubAccountSession(session: GitHubAccountSession)
  suspend fun clearGitHubAccountSession()

  fun observeProjectGitBinding(projectId: String): Flow<ProjectGitRemoteBinding?>
  suspend fun getProjectGitBinding(projectId: String): ProjectGitRemoteBinding?
  suspend fun saveProjectGitBinding(binding: ProjectGitRemoteBinding)
  suspend fun clearProjectGitBinding(projectId: String)

  fun observeDiagnosticRuns(projectId: String): Flow<List<DiagnosticRunRecord>>
  suspend fun getDiagnosticRuns(projectId: String): List<DiagnosticRunRecord>
  suspend fun saveDiagnosticRun(record: DiagnosticRunRecord)
  suspend fun deleteDiagnosticRunById(runId: String)
  suspend fun clearDiagnosticRunsForProject(projectId: String)

  fun observeWorkflowRuns(projectId: String): Flow<List<WorkflowRun>>
  suspend fun getWorkflowRuns(projectId: String): List<WorkflowRun>
  suspend fun getWorkflowRun(workflowId: String): WorkflowRun?
  suspend fun saveWorkflowRun(run: WorkflowRun)
  suspend fun deleteWorkflowRunById(workflowId: String)

  fun observeHostingAccounts(): Flow<List<HostingAccount>>
  suspend fun getHostingAccounts(): List<HostingAccount>
  suspend fun getHostingAccountById(accountId: String): HostingAccount?
  suspend fun saveHostingAccount(account: HostingAccount)
  suspend fun deleteHostingAccountById(accountId: String)

  fun observePublishingConfig(projectId: String): Flow<ProjectPublishingConfig?>
  suspend fun getPublishingConfig(projectId: String): ProjectPublishingConfig?
  suspend fun savePublishingConfig(config: ProjectPublishingConfig)

  fun observeEnvVariables(projectId: String): Flow<List<ProjectEnvVariable>>
  suspend fun getEnvVariables(projectId: String): List<ProjectEnvVariable>
  suspend fun saveEnvVariable(variable: ProjectEnvVariable)
  suspend fun deleteEnvVariableById(variableId: String)

  fun observeDeployments(projectId: String): Flow<List<DeploymentRecord>>
  suspend fun getDeployments(projectId: String): List<DeploymentRecord>
  suspend fun getDeploymentById(deploymentId: String): DeploymentRecord?
  suspend fun saveDeployment(record: DeploymentRecord)
  suspend fun deleteDeploymentById(deploymentId: String)

  fun observeReleases(projectId: String): Flow<List<ReleaseRecord>>
  suspend fun getReleases(projectId: String): List<ReleaseRecord>
  suspend fun getReleaseById(releaseId: String): ReleaseRecord?
  suspend fun saveRelease(record: ReleaseRecord)
  suspend fun deleteReleaseById(releaseId: String)

  fun observePermissionGrants(): Flow<List<ScopedPermissionGrant>>
  suspend fun getPermissionGrants(): List<ScopedPermissionGrant>
  suspend fun savePermissionGrant(grant: ScopedPermissionGrant)
  suspend fun deletePermissionGrantById(grantId: String)

  fun observeSecurityAuditLogs(): Flow<List<SecurityAuditEvent>>
  suspend fun getSecurityAuditLogs(): List<SecurityAuditEvent>
  suspend fun insertSecurityAuditLog(event: SecurityAuditEvent)
  suspend fun clearSecurityAuditLogs()

  fun observeMcpServers(): Flow<List<McpServerConfig>>
  suspend fun getMcpServers(): List<McpServerConfig>
  suspend fun getMcpServerById(serverId: String): McpServerConfig?
  suspend fun saveMcpServer(server: McpServerConfig)
  suspend fun deleteMcpServerById(serverId: String)

  fun observeMcpTools(): Flow<List<McpDiscoveredTool>>
  fun observeMcpToolsForServer(serverId: String): Flow<List<McpDiscoveredTool>>
  suspend fun getMcpTools(): List<McpDiscoveredTool>
  suspend fun getMcpToolsForServer(serverId: String): List<McpDiscoveredTool>
  suspend fun getMcpToolByStableId(stableId: String): McpDiscoveredTool?
  suspend fun saveMcpTool(tool: McpDiscoveredTool)
  suspend fun replaceMcpToolsForServer(serverId: String, tools: List<McpDiscoveredTool>)

  suspend fun replaceFilesForProject(projectId: String, files: List<ProjectFile>)
  suspend fun saveProjectFile(file: ProjectFile) {}

  fun observeMcpPresetConnections(): Flow<List<McpPresetConnectionState>> = flowOf(emptyList())
  suspend fun getMcpPresetConnections(): List<McpPresetConnectionState> = emptyList()
  suspend fun getMcpPresetConnection(presetId: McpPresetId): McpPresetConnectionState? = null
  suspend fun saveMcpPresetConnection(connection: McpPresetConnectionState) {}

  fun observeYouTubeQuotaState(): Flow<YouTubeQuotaState?> = flowOf(null)
  suspend fun getYouTubeQuotaState(): YouTubeQuotaState? = null
  suspend fun saveYouTubeQuotaState(quota: YouTubeQuotaState) {}

  fun observeHiggsfieldJobs(): Flow<List<HiggsfieldGenerationJob>> = flowOf(emptyList())
  suspend fun getHiggsfieldJobs(): List<HiggsfieldGenerationJob> = emptyList()
  suspend fun getHiggsfieldJobsForProject(projectId: String): List<HiggsfieldGenerationJob> = emptyList()
  suspend fun getHiggsfieldJobById(jobId: String): HiggsfieldGenerationJob? = null
  suspend fun getHiggsfieldJobByIdempotencyKey(idempotencyKey: String): HiggsfieldGenerationJob? = null
  suspend fun saveHiggsfieldJob(job: HiggsfieldGenerationJob) {}

  fun observeMotherSession(): Flow<MotherSession?> = flowOf(null)
  suspend fun getMotherSession(): MotherSession? = null
  suspend fun saveMotherSession(session: MotherSession) {}

  fun observeMotherActionHistory(): Flow<List<MotherActionRecord>> = flowOf(emptyList())
  suspend fun getMotherActionHistory(): List<MotherActionRecord> = emptyList()
  suspend fun saveMotherActionRecord(record: MotherActionRecord) {}
  suspend fun clearMotherActionHistory() {}

  fun observeTeamDefinitions(): Flow<List<TeamDefinition>> = flowOf(emptyList())
  suspend fun getTeamDefinitions(): List<TeamDefinition> = emptyList()
  suspend fun getTeamDefinitionById(teamId: String): TeamDefinition? = null
  suspend fun saveTeamDefinition(team: TeamDefinition) {}
  suspend fun deleteTeamDefinitionById(teamId: String) {}

  fun observeAllTeamSessions(): Flow<List<TeamSession>> = flowOf(emptyList())
  fun observeTeamSessionsForProject(projectId: String): Flow<List<TeamSession>> = flowOf(emptyList())
  suspend fun getTeamSessionsForProject(projectId: String): List<TeamSession> = emptyList()
  suspend fun getTeamSession(sessionId: String): TeamSession? = null
  suspend fun saveTeamSession(session: TeamSession) {}
  suspend fun deleteTeamSessionById(sessionId: String) {}
}

class RoomProjectRepository(
  private val projectDao: ProjectDao,
) : ProjectRepository {

  override val projects: Flow<List<Project>> =
    projectDao.observeAllProjects().map { list -> list.map { it.toDomain() } }

  override fun observeProject(projectId: String): Flow<Project?> =
    projectDao.observeProjectById(projectId).map { it?.toDomain() }

  override fun observeProjectFiles(projectId: String): Flow<List<ProjectFile>> =
    projectDao.observeFilesForProject(projectId).map { list -> list.map { it.toDomain() } }

  override fun observeProjectActivity(projectId: String): Flow<List<ProjectActivityEvent>> =
    projectDao.observeActivityForProject(projectId).map { list -> list.map { it.toDomain() } }

  override fun observeConversations(projectId: String): Flow<List<ProjectAiConversation>> =
    projectDao.observeConversationsForProject(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getConversations(projectId: String): List<ProjectAiConversation> =
    projectDao.getConversationsForProject(projectId).map { it.toDomain() }

  override suspend fun getConversationById(conversationId: String): ProjectAiConversation? =
    projectDao.getConversationById(conversationId)?.toDomain()

  override suspend fun saveConversation(conversation: ProjectAiConversation) {
    projectDao.upsertConversation(conversation.toEntity())
  }

  override suspend fun deleteConversation(conversationId: String) {
    projectDao.deleteConversationAndMessages(conversationId)
  }

  override fun observeAiMessages(projectId: String): Flow<List<ProjectAiMessage>> =
    projectDao.observeAiMessagesForProject(projectId).map { list -> list.map { it.toDomain() } }

  override fun observeAiMessagesForConversation(conversationId: String): Flow<List<ProjectAiMessage>> =
    projectDao.observeAiMessagesForConversation(conversationId).map { list -> list.map { it.toDomain() } }

  override suspend fun getAiMessagesForConversation(conversationId: String): List<ProjectAiMessage> =
    projectDao.getAiMessagesForConversation(conversationId).map { it.toDomain() }

  override suspend fun getProjectById(id: String): Project? =
    projectDao.getProjectById(id)?.toDomain()

  override suspend fun getFilesForProject(projectId: String): List<ProjectFile> =
    projectDao.getFilesForProject(projectId).map { it.toDomain() }

  override suspend fun getAiMessageById(messageId: String): ProjectAiMessage? =
    projectDao.getAiMessageById(messageId)?.toDomain()

  override suspend fun saveAiMessage(message: ProjectAiMessage) {
    projectDao.upsertAiMessage(message.toEntity())
  }

  override suspend fun clearAiMessages(projectId: String) {
    projectDao.clearAiMessagesForProject(projectId)
  }

  override suspend fun clearAiMessagesForConversation(conversationId: String) {
    projectDao.deleteAiMessagesForConversation(conversationId)
  }

  override fun observeChangeSets(projectId: String): Flow<List<WorkspaceChangeSet>> =
    projectDao.observeChangeSetsForProject(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getChangeSetsForProject(projectId: String): List<WorkspaceChangeSet> =
    projectDao.getChangeSetsForProject(projectId).map { it.toDomain() }

  override suspend fun getChangeSetById(changeSetId: String): WorkspaceChangeSet? =
    projectDao.getChangeSetById(changeSetId)?.toDomain()

  override suspend fun saveChangeSet(changeSet: WorkspaceChangeSet) {
    projectDao.upsertChangeSet(changeSet.toEntity())
  }

  override suspend fun insertProjectGraph(
    project: Project,
    files: List<ProjectFile>,
    initialActivity: ProjectActivityEvent,
  ) {
    projectDao.insertProjectGraph(
      project = project.toEntity(),
      files = files.map { it.toEntity() },
      initialActivity = initialActivity.toEntity(),
    )
  }

  override suspend fun updateProject(project: Project, activity: ProjectActivityEvent?) {
    projectDao.updateProjectAndRecordActivity(
      project = project.toEntity(),
      activity = activity?.toEntity(),
    )
  }

  override suspend fun deleteProjectById(projectId: String) {
    projectDao.deleteProjectById(projectId)
  }

  override fun observePreviewConfig(projectId: String): Flow<ProjectPreviewConfig?> =
    projectDao.observePreviewConfig(projectId).map { it?.toDomain() }

  override suspend fun getPreviewConfig(projectId: String): ProjectPreviewConfig? =
    projectDao.getPreviewConfig(projectId)?.toDomain()

  override suspend fun savePreviewConfig(config: ProjectPreviewConfig) {
    projectDao.upsertPreviewConfig(config.toEntity())
  }

  override fun observeBuildConfig(projectId: String): Flow<ProjectBuildConfig?> =
    projectDao.observeBuildConfig(projectId).map { it?.toDomain() }

  override suspend fun getBuildConfig(projectId: String): ProjectBuildConfig? =
    projectDao.getBuildConfig(projectId)?.toDomain()

  override suspend fun saveBuildConfig(config: ProjectBuildConfig) {
    projectDao.upsertBuildConfig(config.toEntity())
  }

  override fun observeBuildRecords(projectId: String): Flow<List<AndroidBuildRecord>> =
    projectDao.observeBuildRecords(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getBuildRecords(projectId: String): List<AndroidBuildRecord> =
    projectDao.getBuildRecords(projectId).map { it.toDomain() }

  override suspend fun getBuildRecordById(buildId: String): AndroidBuildRecord? =
    projectDao.getBuildRecordById(buildId)?.toDomain()

  override suspend fun saveBuildRecord(record: AndroidBuildRecord) {
    projectDao.upsertBuildRecord(record.toEntity())
  }

  override suspend fun deleteBuildRecordById(buildId: String) {
    projectDao.deleteBuildRecordById(buildId)
  }

  override fun observeBuildRunnerSettings(): Flow<BuildRunnerSettings?> =
    projectDao.observeBuildRunnerConfig().map { it?.toDomain() }

  override suspend fun getBuildRunnerSettings(): BuildRunnerSettings? =
    projectDao.getBuildRunnerConfig()?.toDomain()

  override suspend fun saveBuildRunnerSettings(settings: BuildRunnerSettings) {
    projectDao.upsertBuildRunnerConfig(settings.toEntity())
  }

  override fun observeGitAuthorSettings(): Flow<GitAuthorSettings?> =
    projectDao.observeGitAuthorSettings().map { it?.toDomain() }

  override suspend fun getGitAuthorSettings(): GitAuthorSettings? =
    projectDao.getGitAuthorSettings()?.toDomain()

  override suspend fun saveGitAuthorSettings(settings: GitAuthorSettings) {
    projectDao.upsertGitAuthorSettings(settings.toEntity())
  }

  override fun observeGitHubAccountSession(): Flow<GitHubAccountSession?> =
    projectDao.observeGitHubAccountSession().map { it?.toDomain() }

  override suspend fun getGitHubAccountSession(): GitHubAccountSession? =
    projectDao.getGitHubAccountSession()?.toDomain()

  override suspend fun saveGitHubAccountSession(session: GitHubAccountSession) {
    projectDao.upsertGitHubAccountSession(session.toEntity())
  }

  override suspend fun clearGitHubAccountSession() {
    projectDao.deleteGitHubAccountSession()
  }

  override fun observeProjectGitBinding(projectId: String): Flow<ProjectGitRemoteBinding?> =
    projectDao.observeProjectGitBinding(projectId).map { it?.toDomain() }

  override suspend fun getProjectGitBinding(projectId: String): ProjectGitRemoteBinding? =
    projectDao.getProjectGitBinding(projectId)?.toDomain()

  override suspend fun saveProjectGitBinding(binding: ProjectGitRemoteBinding) {
    projectDao.upsertProjectGitBinding(binding.toEntity())
  }

  override suspend fun clearProjectGitBinding(projectId: String) {
    projectDao.deleteProjectGitBinding(projectId)
  }

  override fun observeDiagnosticRuns(projectId: String): Flow<List<DiagnosticRunRecord>> =
    projectDao.observeDiagnosticRuns(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getDiagnosticRuns(projectId: String): List<DiagnosticRunRecord> =
    projectDao.getDiagnosticRuns(projectId).map { it.toDomain() }

  override suspend fun saveDiagnosticRun(record: DiagnosticRunRecord) {
    projectDao.insertDiagnosticRun(record.toEntity())
  }

  override suspend fun deleteDiagnosticRunById(runId: String) {
    projectDao.deleteDiagnosticRunById(runId)
  }

  override suspend fun clearDiagnosticRunsForProject(projectId: String) {
    projectDao.deleteDiagnosticRunsForProject(projectId)
  }

  override fun observeWorkflowRuns(projectId: String): Flow<List<WorkflowRun>> =
    projectDao.observeWorkflowRunsForProject(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getWorkflowRuns(projectId: String): List<WorkflowRun> =
    projectDao.getWorkflowRunsForProject(projectId).map { it.toDomain() }

  override suspend fun getWorkflowRun(workflowId: String): WorkflowRun? =
    projectDao.getWorkflowRunWithTasks(workflowId)?.toDomain()

  override suspend fun saveWorkflowRun(run: WorkflowRun) {
    projectDao.upsertWorkflowRunWithTasks(
      run = run.toEntity(),
      tasks = run.tasks.map { it.toEntity() },
    )
  }

  override suspend fun deleteWorkflowRunById(workflowId: String) {
    projectDao.deleteWorkflowRunById(workflowId)
  }

  override fun observeHostingAccounts(): Flow<List<HostingAccount>> =
    projectDao.observeHostingAccounts().map { list -> list.map { it.toDomain() } }

  override suspend fun getHostingAccounts(): List<HostingAccount> =
    projectDao.getHostingAccounts().map { it.toDomain() }

  override suspend fun getHostingAccountById(accountId: String): HostingAccount? =
    projectDao.getHostingAccountById(accountId)?.toDomain()

  override suspend fun saveHostingAccount(account: HostingAccount) {
    projectDao.upsertHostingAccount(account.toEntity())
  }

  override suspend fun deleteHostingAccountById(accountId: String) {
    projectDao.deleteHostingAccountById(accountId)
  }

  override fun observePublishingConfig(projectId: String): Flow<ProjectPublishingConfig?> =
    projectDao.observePublishingConfig(projectId).map { it?.toDomain() }

  override suspend fun getPublishingConfig(projectId: String): ProjectPublishingConfig? =
    projectDao.getPublishingConfig(projectId)?.toDomain()

  override suspend fun savePublishingConfig(config: ProjectPublishingConfig) {
    projectDao.upsertPublishingConfig(config.toEntity())
  }

  override fun observeEnvVariables(projectId: String): Flow<List<ProjectEnvVariable>> =
    projectDao.observeEnvVariables(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getEnvVariables(projectId: String): List<ProjectEnvVariable> =
    projectDao.getEnvVariables(projectId).map { it.toDomain() }

  override suspend fun saveEnvVariable(variable: ProjectEnvVariable) {
    projectDao.upsertEnvVariable(variable.toEntity())
  }

  override suspend fun deleteEnvVariableById(variableId: String) {
    projectDao.deleteEnvVariableById(variableId)
  }

  override fun observeDeployments(projectId: String): Flow<List<DeploymentRecord>> =
    projectDao.observeDeployments(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getDeployments(projectId: String): List<DeploymentRecord> =
    projectDao.getDeployments(projectId).map { it.toDomain() }

  override suspend fun getDeploymentById(deploymentId: String): DeploymentRecord? =
    projectDao.getDeploymentById(deploymentId)?.toDomain()

  override suspend fun saveDeployment(record: DeploymentRecord) {
    projectDao.upsertDeployment(record.toEntity())
  }

  override suspend fun deleteDeploymentById(deploymentId: String) {
    projectDao.deleteDeploymentById(deploymentId)
  }

  override fun observeReleases(projectId: String): Flow<List<ReleaseRecord>> =
    projectDao.observeReleases(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getReleases(projectId: String): List<ReleaseRecord> =
    projectDao.getReleases(projectId).map { it.toDomain() }

  override suspend fun getReleaseById(releaseId: String): ReleaseRecord? =
    projectDao.getReleaseById(releaseId)?.toDomain()

  override suspend fun saveRelease(record: ReleaseRecord) {
    projectDao.upsertRelease(record.toEntity())
  }

  override suspend fun deleteReleaseById(releaseId: String) {
    projectDao.deleteReleaseById(releaseId)
  }

  override fun observePermissionGrants(): Flow<List<ScopedPermissionGrant>> =
    projectDao.observePermissionGrants().map { list -> list.map { it.toDomain() } }

  override suspend fun getPermissionGrants(): List<ScopedPermissionGrant> =
    projectDao.getPermissionGrants().map { it.toDomain() }

  override suspend fun savePermissionGrant(grant: ScopedPermissionGrant) {
    projectDao.upsertPermissionGrant(grant.toEntity())
  }

  override suspend fun deletePermissionGrantById(grantId: String) {
    projectDao.deletePermissionGrantById(grantId)
  }

  override fun observeSecurityAuditLogs(): Flow<List<SecurityAuditEvent>> =
    projectDao.observeSecurityAuditLogs().map { list -> list.map { it.toDomain() } }

  override suspend fun getSecurityAuditLogs(): List<SecurityAuditEvent> =
    projectDao.getSecurityAuditLogs().map { it.toDomain() }

  override suspend fun insertSecurityAuditLog(event: SecurityAuditEvent) {
    projectDao.insertSecurityAuditLog(event.toEntity())
  }

  override suspend fun clearSecurityAuditLogs() {
    projectDao.clearSecurityAuditLogs()
  }

  override fun observeMcpServers(): Flow<List<McpServerConfig>> =
    projectDao.observeMcpServers().map { list -> list.map { it.toDomain() } }

  override suspend fun getMcpServers(): List<McpServerConfig> =
    projectDao.getMcpServers().map { it.toDomain() }

  override suspend fun getMcpServerById(serverId: String): McpServerConfig? =
    projectDao.getMcpServerById(serverId)?.toDomain()

  override suspend fun saveMcpServer(server: McpServerConfig) {
    projectDao.upsertMcpServer(server.toEntity())
  }

  override suspend fun deleteMcpServerById(serverId: String) {
    projectDao.deleteMcpServerById(serverId)
  }

  override fun observeMcpTools(): Flow<List<McpDiscoveredTool>> =
    projectDao.observeMcpTools().map { list -> list.map { it.toDomain() } }

  override fun observeMcpToolsForServer(serverId: String): Flow<List<McpDiscoveredTool>> =
    projectDao.observeMcpToolsForServer(serverId).map { list -> list.map { it.toDomain() } }

  override suspend fun getMcpTools(): List<McpDiscoveredTool> =
    projectDao.getMcpTools().map { it.toDomain() }

  override suspend fun getMcpToolsForServer(serverId: String): List<McpDiscoveredTool> =
    projectDao.getMcpToolsForServer(serverId).map { it.toDomain() }

  override suspend fun getMcpToolByStableId(stableId: String): McpDiscoveredTool? =
    projectDao.getMcpToolByStableId(stableId)?.toDomain()

  override suspend fun saveMcpTool(tool: McpDiscoveredTool) {
    projectDao.upsertMcpTool(tool.toEntity())
  }

  override suspend fun replaceMcpToolsForServer(serverId: String, tools: List<McpDiscoveredTool>) {
    projectDao.replaceMcpToolsForServer(serverId, tools.map { it.toEntity() })
  }

  override suspend fun replaceFilesForProject(projectId: String, files: List<ProjectFile>) {
    projectDao.replaceFilesForProject(projectId, files.map { it.toEntity() })
  }

  override suspend fun saveProjectFile(file: ProjectFile) {
    projectDao.upsertFile(file.toEntity())
  }

  override fun observeMcpPresetConnections(): Flow<List<McpPresetConnectionState>> =
    projectDao.observeMcpPresetConnections().map { list -> list.map { it.toDomain() } }

  override suspend fun getMcpPresetConnections(): List<McpPresetConnectionState> =
    projectDao.getMcpPresetConnections().map { it.toDomain() }

  override suspend fun getMcpPresetConnection(presetId: McpPresetId): McpPresetConnectionState? =
    projectDao.getMcpPresetConnection(presetId.storageKey)?.toDomain()

  override suspend fun saveMcpPresetConnection(connection: McpPresetConnectionState) {
    projectDao.upsertMcpPresetConnection(connection.toEntity())
  }

  override fun observeYouTubeQuotaState(): Flow<YouTubeQuotaState?> =
    projectDao.observeYouTubeQuotaState(YouTubeQuotaState.DEFAULT_ID).map { it?.toDomain() }

  override suspend fun getYouTubeQuotaState(): YouTubeQuotaState? =
    projectDao.getYouTubeQuotaState(YouTubeQuotaState.DEFAULT_ID)?.toDomain()

  override suspend fun saveYouTubeQuotaState(quota: YouTubeQuotaState) {
    projectDao.upsertYouTubeQuotaState(quota.toEntity())
  }

  override fun observeHiggsfieldJobs(): Flow<List<HiggsfieldGenerationJob>> =
    projectDao.observeHiggsfieldJobs().map { list -> list.map { it.toDomain() } }

  override suspend fun getHiggsfieldJobs(): List<HiggsfieldGenerationJob> =
    projectDao.getHiggsfieldJobs().map { it.toDomain() }

  override suspend fun getHiggsfieldJobsForProject(projectId: String): List<HiggsfieldGenerationJob> =
    projectDao.getHiggsfieldJobsForProject(projectId).map { it.toDomain() }

  override suspend fun getHiggsfieldJobById(jobId: String): HiggsfieldGenerationJob? =
    projectDao.getHiggsfieldJobById(jobId)?.toDomain()

  override suspend fun getHiggsfieldJobByIdempotencyKey(idempotencyKey: String): HiggsfieldGenerationJob? =
    projectDao.getHiggsfieldJobByIdempotencyKey(idempotencyKey)?.toDomain()

  override suspend fun saveHiggsfieldJob(job: HiggsfieldGenerationJob) {
    projectDao.upsertHiggsfieldJob(job.toEntity())
  }

  override fun observeMotherSession(): Flow<MotherSession?> =
    projectDao.observeMotherSession().map { it?.toDomain() }

  override suspend fun getMotherSession(): MotherSession? =
    projectDao.getMotherSession()?.toDomain()

  override suspend fun saveMotherSession(session: MotherSession) {
    projectDao.upsertMotherSession(session.toEntity())
  }

  override fun observeMotherActionHistory(): Flow<List<MotherActionRecord>> =
    projectDao.observeMotherActionHistory().map { list -> list.map { it.toDomain() } }

  override suspend fun getMotherActionHistory(): List<MotherActionRecord> =
    projectDao.getMotherActionHistory().map { it.toDomain() }

  override suspend fun saveMotherActionRecord(record: MotherActionRecord) {
    projectDao.insertMotherActionRecord(record.toEntity())
  }

  override suspend fun clearMotherActionHistory() {
    projectDao.clearMotherActionHistory()
  }

  override fun observeTeamDefinitions(): Flow<List<TeamDefinition>> =
    projectDao.observeTeamDefinitions().map { list -> list.map { it.toDomain() } }

  override suspend fun getTeamDefinitions(): List<TeamDefinition> =
    projectDao.getTeamDefinitions().map { it.toDomain() }

  override suspend fun getTeamDefinitionById(teamId: String): TeamDefinition? =
    projectDao.getTeamDefinitionById(teamId)?.toDomain()

  override suspend fun saveTeamDefinition(team: TeamDefinition) {
    projectDao.upsertTeamDefinition(team.toEntity())
  }

  override suspend fun deleteTeamDefinitionById(teamId: String) {
    projectDao.deleteTeamDefinitionById(teamId)
  }

  override fun observeAllTeamSessions(): Flow<List<TeamSession>> =
    projectDao.observeAllTeamSessions().map { list -> list.map { it.toDomain() } }

  override fun observeTeamSessionsForProject(projectId: String): Flow<List<TeamSession>> =
    projectDao.observeTeamSessionsForProject(projectId).map { list -> list.map { it.toDomain() } }

  override suspend fun getTeamSessionsForProject(projectId: String): List<TeamSession> =
    projectDao.getTeamSessionsForProject(projectId).map { it.toDomain() }

  override suspend fun getTeamSession(sessionId: String): TeamSession? =
    projectDao.getTeamSessionWithTasks(sessionId)?.toDomain()

  override suspend fun saveTeamSession(session: TeamSession) {
    projectDao.upsertTeamSessionWithTasks(
      session = session.toEntity(),
      tasks = session.tasks.map { it.toEntity() },
    )
  }

  override suspend fun deleteTeamSessionById(sessionId: String) {
    projectDao.deleteTeamSessionById(sessionId)
  }
}
