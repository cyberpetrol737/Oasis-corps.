package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {

  @Query("SELECT * FROM projects ORDER BY updatedAtEpochMs DESC")
  fun observeAllProjects(): Flow<List<ProjectEntity>>

  @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
  fun observeProjectById(projectId: String): Flow<ProjectEntity?>

  @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
  suspend fun getProjectById(projectId: String): ProjectEntity?

  @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY isDirectory DESC, path ASC")
  fun observeFilesForProject(projectId: String): Flow<List<ProjectFileEntity>>

  @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY isDirectory DESC, path ASC")
  suspend fun getFilesForProject(projectId: String): List<ProjectFileEntity>

  @Query("SELECT * FROM project_files WHERE projectId = :projectId AND path = :path LIMIT 1")
  suspend fun getFileByPath(projectId: String, path: String): ProjectFileEntity?

  @Query("SELECT * FROM project_activity WHERE projectId = :projectId ORDER BY timestampEpochMs DESC")
  fun observeActivityForProject(projectId: String): Flow<List<ProjectActivityEntity>>

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertProject(project: ProjectEntity)

  @Update
  suspend fun updateProject(project: ProjectEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertFiles(files: List<ProjectFileEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertFile(file: ProjectFileEntity)

  @Query("DELETE FROM project_files WHERE projectId = :projectId AND (path = :path OR path LIKE :prefixPattern)")
  suspend fun deleteFileOrDirectoryPrefix(projectId: String, path: String, prefixPattern: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertActivity(event: ProjectActivityEntity)

  @Query("SELECT * FROM project_ai_conversations WHERE projectId = :projectId ORDER BY updatedAtEpochMs DESC")
  fun observeConversationsForProject(projectId: String): Flow<List<ProjectAiConversationEntity>>

  @Query("SELECT * FROM project_ai_conversations WHERE projectId = :projectId ORDER BY updatedAtEpochMs DESC")
  suspend fun getConversationsForProject(projectId: String): List<ProjectAiConversationEntity>

  @Query("SELECT * FROM project_ai_conversations WHERE id = :conversationId LIMIT 1")
  suspend fun getConversationById(conversationId: String): ProjectAiConversationEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConversation(conversation: ProjectAiConversationEntity)

  @Query("DELETE FROM project_ai_conversations WHERE id = :conversationId")
  suspend fun deleteConversationById(conversationId: String)

  @Query("DELETE FROM project_ai_messages WHERE conversationId = :conversationId")
  suspend fun deleteAiMessagesForConversation(conversationId: String)

  @Transaction
  suspend fun deleteConversationAndMessages(conversationId: String) {
    deleteAiMessagesForConversation(conversationId)
    deleteConversationById(conversationId)
  }

  @Query("SELECT * FROM project_ai_messages WHERE projectId = :projectId ORDER BY createdAtEpochMs ASC")
  fun observeAiMessagesForProject(projectId: String): Flow<List<ProjectAiMessageEntity>>

  @Query("SELECT * FROM project_ai_messages WHERE conversationId = :conversationId ORDER BY createdAtEpochMs ASC")
  fun observeAiMessagesForConversation(conversationId: String): Flow<List<ProjectAiMessageEntity>>

  @Query("SELECT * FROM project_ai_messages WHERE conversationId = :conversationId ORDER BY createdAtEpochMs ASC")
  suspend fun getAiMessagesForConversation(conversationId: String): List<ProjectAiMessageEntity>

  @Query("SELECT * FROM project_ai_messages WHERE id = :messageId LIMIT 1")
  suspend fun getAiMessageById(messageId: String): ProjectAiMessageEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAiMessage(message: ProjectAiMessageEntity)

  @Query("DELETE FROM project_ai_messages WHERE projectId = :projectId")
  suspend fun clearAiMessagesForProject(projectId: String)

  @Query("SELECT * FROM project_change_sets WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC")
  fun observeChangeSetsForProject(projectId: String): Flow<List<WorkspaceChangeSetEntity>>

  @Query("SELECT * FROM project_change_sets WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC")
  suspend fun getChangeSetsForProject(projectId: String): List<WorkspaceChangeSetEntity>

  @Query("SELECT * FROM project_change_sets WHERE id = :changeSetId LIMIT 1")
  suspend fun getChangeSetById(changeSetId: String): WorkspaceChangeSetEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertChangeSet(changeSet: WorkspaceChangeSetEntity)

  @Query("DELETE FROM projects WHERE id = :projectId")
  suspend fun deleteProjectById(projectId: String)

  @Query("SELECT * FROM project_preview_configs WHERE projectId = :projectId LIMIT 1")
  fun observePreviewConfig(projectId: String): Flow<ProjectPreviewConfigEntity?>

  @Query("SELECT * FROM project_preview_configs WHERE projectId = :projectId LIMIT 1")
  suspend fun getPreviewConfig(projectId: String): ProjectPreviewConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPreviewConfig(config: ProjectPreviewConfigEntity)

  @Query("SELECT * FROM project_build_configs WHERE projectId = :projectId LIMIT 1")
  fun observeBuildConfig(projectId: String): Flow<ProjectBuildConfigEntity?>

  @Query("SELECT * FROM project_build_configs WHERE projectId = :projectId LIMIT 1")
  suspend fun getBuildConfig(projectId: String): ProjectBuildConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBuildConfig(config: ProjectBuildConfigEntity)

  @Query("SELECT * FROM project_build_records WHERE projectId = :projectId ORDER BY startedAtEpochMs DESC")
  fun observeBuildRecords(projectId: String): Flow<List<AndroidBuildRecordEntity>>

  @Query("SELECT * FROM project_build_records WHERE projectId = :projectId ORDER BY startedAtEpochMs DESC")
  suspend fun getBuildRecords(projectId: String): List<AndroidBuildRecordEntity>

  @Query("SELECT * FROM project_build_records WHERE id = :buildId LIMIT 1")
  suspend fun getBuildRecordById(buildId: String): AndroidBuildRecordEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBuildRecord(record: AndroidBuildRecordEntity)

  @Query("DELETE FROM project_build_records WHERE id = :buildId")
  suspend fun deleteBuildRecordById(buildId: String)

  @Query("SELECT * FROM project_build_runner_config WHERE id = :id LIMIT 1")
  fun observeBuildRunnerConfig(id: String = "default"): Flow<BuildRunnerConfigEntity?>

  @Query("SELECT * FROM project_build_runner_config WHERE id = :id LIMIT 1")
  suspend fun getBuildRunnerConfig(id: String = "default"): BuildRunnerConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBuildRunnerConfig(config: BuildRunnerConfigEntity)

  @Query("SELECT * FROM git_author_settings WHERE id = :id LIMIT 1")
  fun observeGitAuthorSettings(id: String = "default"): Flow<GitAuthorSettingsEntity?>

  @Query("SELECT * FROM git_author_settings WHERE id = :id LIMIT 1")
  suspend fun getGitAuthorSettings(id: String = "default"): GitAuthorSettingsEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertGitAuthorSettings(settings: GitAuthorSettingsEntity)

  @Query("SELECT * FROM github_account_sessions WHERE id = :id LIMIT 1")
  fun observeGitHubAccountSession(id: String = "default"): Flow<GitHubAccountSessionEntity?>

  @Query("SELECT * FROM github_account_sessions WHERE id = :id LIMIT 1")
  suspend fun getGitHubAccountSession(id: String = "default"): GitHubAccountSessionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertGitHubAccountSession(session: GitHubAccountSessionEntity)

  @Query("DELETE FROM github_account_sessions WHERE id = :id")
  suspend fun deleteGitHubAccountSession(id: String = "default")

  @Query("SELECT * FROM project_git_bindings WHERE projectId = :projectId LIMIT 1")
  fun observeProjectGitBinding(projectId: String): Flow<ProjectGitRemoteBindingEntity?>

  @Query("SELECT * FROM project_git_bindings WHERE projectId = :projectId LIMIT 1")
  suspend fun getProjectGitBinding(projectId: String): ProjectGitRemoteBindingEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertProjectGitBinding(binding: ProjectGitRemoteBindingEntity)

  @Query("DELETE FROM project_git_bindings WHERE projectId = :projectId")
  suspend fun deleteProjectGitBinding(projectId: String)

  @Query("SELECT * FROM project_diagnostic_runs WHERE projectId = :projectId ORDER BY timestampEpochMs DESC LIMIT 30")
  fun observeDiagnosticRuns(projectId: String): Flow<List<ProjectDiagnosticRunEntity>>

  @Query("SELECT * FROM project_diagnostic_runs WHERE projectId = :projectId ORDER BY timestampEpochMs DESC LIMIT 30")
  suspend fun getDiagnosticRuns(projectId: String): List<ProjectDiagnosticRunEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertDiagnosticRun(run: ProjectDiagnosticRunEntity)

  @Query("DELETE FROM project_diagnostic_runs WHERE id = :runId")
  suspend fun deleteDiagnosticRunById(runId: String)

  @Query("DELETE FROM project_diagnostic_runs WHERE projectId = :projectId")
  suspend fun deleteDiagnosticRunsForProject(projectId: String)

  @Query("DELETE FROM project_files WHERE projectId = :projectId")
  suspend fun deleteAllFilesForProject(projectId: String)

  @Transaction
  suspend fun replaceFilesForProject(
    projectId: String,
    files: List<ProjectFileEntity>,
  ) {
    deleteAllFilesForProject(projectId)
    if (files.isNotEmpty()) {
      insertFiles(files)
    }
  }

  @Transaction
  suspend fun insertProjectGraph(
    project: ProjectEntity,
    files: List<ProjectFileEntity>,
    initialActivity: ProjectActivityEntity,
  ) {
    insertProject(project)
    if (files.isNotEmpty()) {
      insertFiles(files)
    }
    insertActivity(initialActivity)
  }

  @Transaction
  suspend fun updateProjectAndRecordActivity(
    project: ProjectEntity,
    activity: ProjectActivityEntity?,
  ) {
    updateProject(project)
    if (activity != null) {
      insertActivity(activity)
    }
  }

  @Transaction
  @Query("SELECT * FROM workflow_runs WHERE projectId = :projectId ORDER BY updatedAtEpochMs DESC LIMIT 25")
  fun observeWorkflowRunsForProject(projectId: String): Flow<List<WorkflowRunWithTasks>>

  @Transaction
  @Query("SELECT * FROM workflow_runs WHERE projectId = :projectId ORDER BY updatedAtEpochMs DESC LIMIT 25")
  suspend fun getWorkflowRunsForProject(projectId: String): List<WorkflowRunWithTasks>

  @Transaction
  @Query("SELECT * FROM workflow_runs WHERE id = :workflowId LIMIT 1")
  suspend fun getWorkflowRunWithTasks(workflowId: String): WorkflowRunWithTasks?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertWorkflowRun(run: WorkflowRunEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertWorkflowTasks(tasks: List<WorkflowTaskEntity>)

  @Query("DELETE FROM workflow_tasks WHERE workflowId = :workflowId")
  suspend fun deleteWorkflowTasksForRun(workflowId: String)

  @Transaction
  suspend fun upsertWorkflowRunWithTasks(run: WorkflowRunEntity, tasks: List<WorkflowTaskEntity>) {
    upsertWorkflowRun(run)
    deleteWorkflowTasksForRun(run.id)
    if (tasks.isNotEmpty()) {
      upsertWorkflowTasks(tasks)
    }
  }

  @Query("DELETE FROM workflow_runs WHERE id = :workflowId")
  suspend fun deleteWorkflowRunById(workflowId: String)

  @Query("SELECT * FROM hosting_accounts ORDER BY updatedAtEpochMs DESC")
  fun observeHostingAccounts(): Flow<List<HostingAccountEntity>>

  @Query("SELECT * FROM hosting_accounts ORDER BY updatedAtEpochMs DESC")
  suspend fun getHostingAccounts(): List<HostingAccountEntity>

  @Query("SELECT * FROM hosting_accounts WHERE id = :accountId LIMIT 1")
  suspend fun getHostingAccountById(accountId: String): HostingAccountEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertHostingAccount(account: HostingAccountEntity)

  @Query("DELETE FROM hosting_accounts WHERE id = :accountId")
  suspend fun deleteHostingAccountById(accountId: String)

  @Query("SELECT * FROM project_publishing_configs WHERE projectId = :projectId LIMIT 1")
  fun observePublishingConfig(projectId: String): Flow<ProjectPublishingConfigEntity?>

  @Query("SELECT * FROM project_publishing_configs WHERE projectId = :projectId LIMIT 1")
  suspend fun getPublishingConfig(projectId: String): ProjectPublishingConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPublishingConfig(config: ProjectPublishingConfigEntity)

  @Query("SELECT * FROM project_env_vars WHERE projectId = :projectId ORDER BY environment ASC, varKey ASC")
  fun observeEnvVariables(projectId: String): Flow<List<ProjectEnvVariableEntity>>

  @Query("SELECT * FROM project_env_vars WHERE projectId = :projectId ORDER BY environment ASC, varKey ASC")
  suspend fun getEnvVariables(projectId: String): List<ProjectEnvVariableEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertEnvVariable(variable: ProjectEnvVariableEntity)

  @Query("DELETE FROM project_env_vars WHERE id = :variableId")
  suspend fun deleteEnvVariableById(variableId: String)

  @Query("SELECT * FROM project_deployments WHERE projectId = :projectId ORDER BY startedAtEpochMs DESC LIMIT 40")
  fun observeDeployments(projectId: String): Flow<List<DeploymentRecordEntity>>

  @Query("SELECT * FROM project_deployments WHERE projectId = :projectId ORDER BY startedAtEpochMs DESC LIMIT 40")
  suspend fun getDeployments(projectId: String): List<DeploymentRecordEntity>

  @Query("SELECT * FROM project_deployments WHERE id = :deploymentId LIMIT 1")
  suspend fun getDeploymentById(deploymentId: String): DeploymentRecordEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertDeployment(record: DeploymentRecordEntity)

  @Query("DELETE FROM project_deployments WHERE id = :deploymentId")
  suspend fun deleteDeploymentById(deploymentId: String)

  @Query("SELECT * FROM project_releases WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC LIMIT 50")
  fun observeReleases(projectId: String): Flow<List<ReleaseRecordEntity>>

  @Query("SELECT * FROM project_releases WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC LIMIT 50")
  suspend fun getReleases(projectId: String): List<ReleaseRecordEntity>

  @Query("SELECT * FROM project_releases WHERE id = :releaseId LIMIT 1")
  suspend fun getReleaseById(releaseId: String): ReleaseRecordEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRelease(record: ReleaseRecordEntity)

  @Query("DELETE FROM project_releases WHERE id = :releaseId")
  suspend fun deleteReleaseById(releaseId: String)

  @Query("SELECT * FROM security_permission_grants ORDER BY updatedAtEpochMs DESC")
  fun observePermissionGrants(): Flow<List<PermissionGrantEntity>>

  @Query("SELECT * FROM security_permission_grants ORDER BY updatedAtEpochMs DESC")
  suspend fun getPermissionGrants(): List<PermissionGrantEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPermissionGrant(grant: PermissionGrantEntity)

  @Query("DELETE FROM security_permission_grants WHERE id = :grantId")
  suspend fun deletePermissionGrantById(grantId: String)

  @Query("SELECT * FROM security_audit_logs ORDER BY timestampEpochMs DESC LIMIT 250")
  fun observeSecurityAuditLogs(): Flow<List<SecurityAuditLogEntity>>

  @Query("SELECT * FROM security_audit_logs ORDER BY timestampEpochMs DESC LIMIT 250")
  suspend fun getSecurityAuditLogs(): List<SecurityAuditLogEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertSecurityAuditLog(event: SecurityAuditLogEntity)

  @Query("DELETE FROM security_audit_logs")
  suspend fun clearSecurityAuditLogs()

  @Query("SELECT * FROM mcp_servers ORDER BY updatedAtEpochMs DESC")
  fun observeMcpServers(): Flow<List<McpServerEntity>>

  @Query("SELECT * FROM mcp_servers ORDER BY updatedAtEpochMs DESC")
  suspend fun getMcpServers(): List<McpServerEntity>

  @Query("SELECT * FROM mcp_servers WHERE id = :serverId LIMIT 1")
  suspend fun getMcpServerById(serverId: String): McpServerEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMcpServer(server: McpServerEntity)

  @Query("DELETE FROM mcp_servers WHERE id = :serverId")
  suspend fun deleteMcpServerById(serverId: String)

  @Query("SELECT * FROM mcp_discovered_tools ORDER BY serverName ASC, rawToolName ASC")
  fun observeMcpTools(): Flow<List<McpToolEntity>>

  @Query("SELECT * FROM mcp_discovered_tools WHERE serverId = :serverId ORDER BY rawToolName ASC")
  fun observeMcpToolsForServer(serverId: String): Flow<List<McpToolEntity>>

  @Query("SELECT * FROM mcp_discovered_tools ORDER BY serverName ASC, rawToolName ASC")
  suspend fun getMcpTools(): List<McpToolEntity>

  @Query("SELECT * FROM mcp_discovered_tools WHERE serverId = :serverId ORDER BY rawToolName ASC")
  suspend fun getMcpToolsForServer(serverId: String): List<McpToolEntity>

  @Query("SELECT * FROM mcp_discovered_tools WHERE stableId = :stableId LIMIT 1")
  suspend fun getMcpToolByStableId(stableId: String): McpToolEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMcpTool(tool: McpToolEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMcpTools(tools: List<McpToolEntity>)

  @Query("DELETE FROM mcp_discovered_tools WHERE serverId = :serverId")
  suspend fun deleteMcpToolsForServer(serverId: String)

  @Transaction
  suspend fun replaceMcpToolsForServer(serverId: String, tools: List<McpToolEntity>) {
    deleteMcpToolsForServer(serverId)
    if (tools.isNotEmpty()) {
      upsertMcpTools(tools)
    }
  }

  @Query("SELECT * FROM mcp_preset_connections ORDER BY presetId ASC")
  fun observeMcpPresetConnections(): Flow<List<McpPresetConnectionEntity>>

  @Query("SELECT * FROM mcp_preset_connections ORDER BY presetId ASC")
  suspend fun getMcpPresetConnections(): List<McpPresetConnectionEntity>

  @Query("SELECT * FROM mcp_preset_connections WHERE presetId = :presetId LIMIT 1")
  suspend fun getMcpPresetConnection(presetId: String): McpPresetConnectionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMcpPresetConnection(connection: McpPresetConnectionEntity)

  @Query("SELECT * FROM youtube_quota_state WHERE id = :id LIMIT 1")
  fun observeYouTubeQuotaState(id: String): Flow<YouTubeQuotaStateEntity?>

  @Query("SELECT * FROM youtube_quota_state WHERE id = :id LIMIT 1")
  suspend fun getYouTubeQuotaState(id: String): YouTubeQuotaStateEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertYouTubeQuotaState(quota: YouTubeQuotaStateEntity)

  @Query("SELECT * FROM higgsfield_generation_jobs ORDER BY createdAtEpochMs DESC LIMIT 100")
  fun observeHiggsfieldJobs(): Flow<List<HiggsfieldGenerationJobEntity>>

  @Query("SELECT * FROM higgsfield_generation_jobs ORDER BY createdAtEpochMs DESC LIMIT 100")
  suspend fun getHiggsfieldJobs(): List<HiggsfieldGenerationJobEntity>

  @Query("SELECT * FROM higgsfield_generation_jobs WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC LIMIT 50")
  suspend fun getHiggsfieldJobsForProject(projectId: String): List<HiggsfieldGenerationJobEntity>

  @Query("SELECT * FROM higgsfield_generation_jobs WHERE jobId = :jobId LIMIT 1")
  suspend fun getHiggsfieldJobById(jobId: String): HiggsfieldGenerationJobEntity?

  @Query("SELECT * FROM higgsfield_generation_jobs WHERE idempotencyKey = :idempotencyKey LIMIT 1")
  suspend fun getHiggsfieldJobByIdempotencyKey(idempotencyKey: String): HiggsfieldGenerationJobEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertHiggsfieldJob(job: HiggsfieldGenerationJobEntity)

  @Query("SELECT * FROM mother_session_configs WHERE id = :id LIMIT 1")
  fun observeMotherSession(id: String = "default"): Flow<MotherSessionEntity?>

  @Query("SELECT * FROM mother_session_configs WHERE id = :id LIMIT 1")
  suspend fun getMotherSession(id: String = "default"): MotherSessionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMotherSession(session: MotherSessionEntity)

  @Query("SELECT * FROM mother_action_history ORDER BY timestampEpochMs DESC LIMIT 200")
  fun observeMotherActionHistory(): Flow<List<MotherActionRecordEntity>>

  @Query("SELECT * FROM mother_action_history ORDER BY timestampEpochMs DESC LIMIT 200")
  suspend fun getMotherActionHistory(): List<MotherActionRecordEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertMotherActionRecord(record: MotherActionRecordEntity)

  @Query("DELETE FROM mother_action_history")
  suspend fun clearMotherActionHistory()

  @Query("SELECT * FROM team_definitions ORDER BY isDefaultTemplate DESC, updatedAtEpochMs DESC")
  fun observeTeamDefinitions(): Flow<List<TeamDefinitionEntity>>

  @Query("SELECT * FROM team_definitions ORDER BY isDefaultTemplate DESC, updatedAtEpochMs DESC")
  suspend fun getTeamDefinitions(): List<TeamDefinitionEntity>

  @Query("SELECT * FROM team_definitions WHERE id = :teamId LIMIT 1")
  suspend fun getTeamDefinitionById(teamId: String): TeamDefinitionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertTeamDefinition(team: TeamDefinitionEntity)

  @Query("DELETE FROM team_definitions WHERE id = :teamId")
  suspend fun deleteTeamDefinitionById(teamId: String)

  @Transaction
  @Query("SELECT * FROM team_sessions ORDER BY updatedAtEpochMs DESC LIMIT 50")
  fun observeAllTeamSessions(): Flow<List<TeamSessionWithTasks>>

  @Transaction
  @Query("SELECT * FROM team_sessions WHERE projectId = :projectId ORDER BY updatedAtEpochMs DESC LIMIT 30")
  fun observeTeamSessionsForProject(projectId: String): Flow<List<TeamSessionWithTasks>>

  @Transaction
  @Query("SELECT * FROM team_sessions WHERE projectId = :projectId ORDER BY updatedAtEpochMs DESC LIMIT 30")
  suspend fun getTeamSessionsForProject(projectId: String): List<TeamSessionWithTasks>

  @Transaction
  @Query("SELECT * FROM team_sessions WHERE id = :sessionId LIMIT 1")
  suspend fun getTeamSessionWithTasks(sessionId: String): TeamSessionWithTasks?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertTeamSession(session: TeamSessionEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertTeamTasks(tasks: List<TeamTaskEntity>)

  @Query("DELETE FROM team_tasks WHERE sessionId = :sessionId")
  suspend fun deleteTeamTasksForSession(sessionId: String)

  @Transaction
  suspend fun upsertTeamSessionWithTasks(session: TeamSessionEntity, tasks: List<TeamTaskEntity>) {
    upsertTeamSession(session)
    deleteTeamTasksForSession(session.id)
    if (tasks.isNotEmpty()) {
      upsertTeamTasks(tasks)
    }
  }

  @Query("DELETE FROM team_sessions WHERE id = :sessionId")
  suspend fun deleteTeamSessionById(sessionId: String)
}
