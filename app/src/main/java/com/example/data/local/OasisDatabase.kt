package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Structured migration registry for OasisDatabase schema upgrades.
 * Preserves existing user project records, file relationships, and provider metadata across app updates.
 */
object OasisDatabaseMigrations {
  val MIGRATION_1_2: Migration =
    object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `ai_providers` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `preset` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `provider_api_configs` (
            `id` TEXT NOT NULL,
            `providerId` TEXT NOT NULL,
            `label` TEXT NOT NULL,
            `baseUrl` TEXT NOT NULL,
            `adapterType` TEXT NOT NULL,
            `credentialId` TEXT NOT NULL,
            `hasApiKey` INTEGER NOT NULL,
            `maskedApiKey` TEXT,
            `organizationId` TEXT,
            `projectId` TEXT,
            `customHeadersJson` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `defaultModelId` TEXT,
            `connectionStatus` TEXT NOT NULL,
            `lastSuccessfulTestEpochMs` INTEGER,
            `lastFailedTestEpochMs` INTEGER,
            `lastErrorCategory` TEXT,
            `lastErrorMessage` TEXT,
            `lastLatencyMs` INTEGER,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_provider_api_configs_providerId` ON `provider_api_configs` (`providerId`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `provider_models` (
            `id` TEXT NOT NULL,
            `providerId` TEXT NOT NULL,
            `configId` TEXT NOT NULL,
            `modelId` TEXT NOT NULL,
            `displayName` TEXT NOT NULL,
            `origin` TEXT NOT NULL,
            `capabilitiesCsv` TEXT NOT NULL,
            `isDefault` INTEGER NOT NULL,
            `contextWindowTokens` INTEGER,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_provider_models_providerId` ON `provider_models` (`providerId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_provider_models_configId` ON `provider_models` (`configId`)"
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_provider_models_configId_modelId` ON `provider_models` (`configId`, `modelId`)"
        )
      }
    }

  val MIGRATION_2_3: Migration =
    object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_ai_messages` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `role` TEXT NOT NULL,
            `content` TEXT NOT NULL,
            `providerName` TEXT,
            `modelId` TEXT,
            `proposedFilesJson` TEXT NOT NULL,
            `appliedPathsJson` TEXT NOT NULL,
            `isError` INTEGER NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_ai_messages_projectId` ON `project_ai_messages` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_ai_messages_projectId_createdAtEpochMs` ON `project_ai_messages` (`projectId`, `createdAtEpochMs`)"
        )
      }
    }

  val MIGRATION_3_4: Migration =
    object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_ai_conversations` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `selectedProviderId` TEXT,
            `selectedConfigId` TEXT,
            `selectedModelId` TEXT,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_ai_conversations_projectId` ON `project_ai_conversations` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_ai_conversations_projectId_updatedAtEpochMs` ON `project_ai_conversations` (`projectId`, `updatedAtEpochMs`)"
        )

        db.execSQL("ALTER TABLE `project_ai_messages` ADD COLUMN `conversationId` TEXT")
        db.execSQL("ALTER TABLE `project_ai_messages` ADD COLUMN `changeSetId` TEXT")
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_ai_messages_conversationId` ON `project_ai_messages` (`conversationId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_ai_messages_conversationId_createdAtEpochMs` ON `project_ai_messages` (`conversationId`, `createdAtEpochMs`)"
        )

        // Preserve any pre-v4 messages by attaching them to a per-project General Session row
        db.execSQL(
          """
          INSERT OR IGNORE INTO `project_ai_conversations` (
            `id`, `projectId`, `title`, `selectedProviderId`, `selectedConfigId`, `selectedModelId`, `createdAtEpochMs`, `updatedAtEpochMs`
          )
          SELECT
            'legacy_' || `projectId`,
            `projectId`,
            'General Session',
            NULL,
            NULL,
            NULL,
            MIN(`createdAtEpochMs`),
            MAX(`createdAtEpochMs`)
          FROM `project_ai_messages`
          WHERE `conversationId` IS NULL
          GROUP BY `projectId`
          """.trimIndent()
        )
        db.execSQL(
          """
          UPDATE `project_ai_messages`
          SET `conversationId` = 'legacy_' || `projectId`
          WHERE `conversationId` IS NULL
          """.trimIndent()
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_change_sets` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `conversationId` TEXT,
            `messageId` TEXT,
            `providerName` TEXT,
            `modelId` TEXT,
            `summary` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `entriesJson` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_change_sets_projectId` ON `project_change_sets` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_change_sets_projectId_createdAtEpochMs` ON `project_change_sets` (`projectId`, `createdAtEpochMs`)"
        )
      }
    }

  val MIGRATION_4_5: Migration =
    object : Migration(4, 5) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE `project_ai_messages` ADD COLUMN `toolCallsJson` TEXT NOT NULL DEFAULT '[]'"
        )
        db.execSQL(
          "ALTER TABLE `project_ai_messages` ADD COLUMN `capabilityNotice` TEXT"
        )
      }
    }

  val MIGRATION_5_6: Migration =
    object : Migration(5, 6) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_preview_configs` (
            `projectId` TEXT NOT NULL,
            `entryPathOverride` TEXT,
            `requestedPort` INTEGER,
            `autoReloadEnabled` INTEGER NOT NULL,
            `viewportPreset` TEXT NOT NULL,
            `wasRunningBeforeExit` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`projectId`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
      }
    }

  val MIGRATION_6_7: Migration =
    object : Migration(6, 7) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_build_configs` (
            `projectId` TEXT NOT NULL,
            `appName` TEXT NOT NULL,
            `applicationId` TEXT NOT NULL,
            `versionName` TEXT NOT NULL,
            `versionCode` INTEGER NOT NULL,
            `minSdk` INTEGER NOT NULL,
            `targetSdk` INTEGER NOT NULL,
            `iconKey` TEXT NOT NULL,
            `variant` TEXT NOT NULL,
            `releaseKeystoreAlias` TEXT,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`projectId`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_build_records` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `variant` TEXT NOT NULL,
            `signatureKind` TEXT NOT NULL,
            `stage` TEXT NOT NULL,
            `applicationId` TEXT NOT NULL,
            `versionName` TEXT NOT NULL,
            `versionCode` INTEGER NOT NULL,
            `apkFileName` TEXT,
            `artifactPath` TEXT,
            `apkSizeBytes` INTEGER,
            `apkSha256` TEXT,
            `isVerifiedApk` INTEGER NOT NULL,
            `logs` TEXT NOT NULL,
            `errorMessage` TEXT,
            `startedAtEpochMs` INTEGER NOT NULL,
            `finishedAtEpochMs` INTEGER,
            `snapshotVersion` TEXT NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_build_records_projectId` ON `project_build_records` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_build_records_projectId_startedAtEpochMs` ON `project_build_records` (`projectId`, `startedAtEpochMs`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_build_runner_config` (
            `id` TEXT NOT NULL,
            `workerUrl` TEXT NOT NULL,
            `hasAuthToken` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
      }
    }

  val MIGRATION_7_8: Migration =
    object : Migration(7, 8) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `git_author_settings` (
            `id` TEXT NOT NULL,
            `authorName` TEXT NOT NULL,
            `authorEmail` TEXT NOT NULL,
            `githubClientId` TEXT NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `github_account_sessions` (
            `id` TEXT NOT NULL,
            `username` TEXT NOT NULL,
            `displayName` TEXT NOT NULL,
            `avatarUrl` TEXT,
            `apiBaseUrl` TEXT NOT NULL,
            `authMethod` TEXT NOT NULL,
            `scopes` TEXT NOT NULL,
            `connectedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_git_bindings` (
            `projectId` TEXT NOT NULL,
            `remoteName` TEXT NOT NULL,
            `remoteUrl` TEXT NOT NULL,
            `repoFullName` TEXT,
            `defaultBranch` TEXT NOT NULL,
            `lastFetchEpochMs` INTEGER,
            `lastPushEpochMs` INTEGER,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`projectId`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
      }
    }

  val MIGRATION_8_9: Migration =
    object : Migration(8, 9) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_diagnostic_runs` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `timestampEpochMs` INTEGER NOT NULL,
            `durationMs` INTEGER NOT NULL,
            `triggerLabel` TEXT NOT NULL,
            `branchName` TEXT,
            `commitShortHash` TEXT,
            `errorCount` INTEGER NOT NULL,
            `warningCount` INTEGER NOT NULL,
            `infoCount` INTEGER NOT NULL,
            `issuesJson` TEXT NOT NULL,
            `testReportJson` TEXT,
            `buildRecordId` TEXT,
            `runtimeStateLabel` TEXT,
            `summary` TEXT NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_diagnostic_runs_projectId` ON `project_diagnostic_runs` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_diagnostic_runs_projectId_timestampEpochMs` ON `project_diagnostic_runs` (`projectId`, `timestampEpochMs`)"
        )
      }
    }

  val MIGRATION_9_10: Migration =
    object : Migration(9, 10) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `provider_api_configs` ADD COLUMN `rateLimitResetEpochMs` INTEGER")
        db.execSQL("ALTER TABLE `provider_api_configs` ADD COLUMN `rateLimitRemainingRequests` INTEGER")
        db.execSQL("ALTER TABLE `provider_api_configs` ADD COLUMN `rateLimitRemainingTokens` INTEGER")
        db.execSQL("ALTER TABLE `provider_api_configs` ADD COLUMN `consecutiveFailures` INTEGER NOT NULL DEFAULT 0")

        db.execSQL("ALTER TABLE `provider_models` ADD COLUMN `enabled` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `provider_models` ADD COLUMN `priorityOrder` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `provider_models` ADD COLUMN `inputCostPer1MTokensUsd` REAL")
        db.execSQL("ALTER TABLE `provider_models` ADD COLUMN `outputCostPer1MTokensUsd` REAL")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `provider_api_keys` (
            `id` TEXT NOT NULL,
            `providerId` TEXT NOT NULL,
            `configId` TEXT NOT NULL,
            `label` TEXT NOT NULL,
            `credentialId` TEXT NOT NULL,
            `hasSecret` INTEGER NOT NULL,
            `maskedKey` TEXT,
            `enabled` INTEGER NOT NULL,
            `priority` INTEGER NOT NULL,
            `connectionStatus` TEXT NOT NULL,
            `rateLimitResetEpochMs` INTEGER,
            `rateLimitRemainingRequests` INTEGER,
            `rateLimitRemainingTokens` INTEGER,
            `lastSuccessEpochMs` INTEGER,
            `lastFailureEpochMs` INTEGER,
            `lastErrorCategory` TEXT,
            `lastErrorMessage` TEXT,
            `lastLatencyMs` INTEGER,
            `consecutiveFailures` INTEGER NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`providerId`) REFERENCES `ai_providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`configId`) REFERENCES `provider_api_configs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_provider_api_keys_providerId` ON `provider_api_keys` (`providerId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_provider_api_keys_configId` ON `provider_api_keys` (`configId`)"
        )

        // Backfill existing configured API keys into provider_api_keys with priority 0
        db.execSQL(
          """
          INSERT OR IGNORE INTO `provider_api_keys` (
            `id`, `providerId`, `configId`, `label`, `credentialId`, `hasSecret`, `maskedKey`,
            `enabled`, `priority`, `connectionStatus`, `rateLimitResetEpochMs`,
            `rateLimitRemainingRequests`, `rateLimitRemainingTokens`, `lastSuccessEpochMs`,
            `lastFailureEpochMs`, `lastErrorCategory`, `lastErrorMessage`, `lastLatencyMs`,
            `consecutiveFailures`, `createdAtEpochMs`, `updatedAtEpochMs`
          )
          SELECT
            'key_primary_' || `id`,
            `providerId`,
            `id`,
            'Primary Key',
            `credentialId`,
            `hasApiKey`,
            `maskedApiKey`,
            1,
            0,
            `connectionStatus`,
            NULL,
            NULL,
            NULL,
            `lastSuccessfulTestEpochMs`,
            `lastFailedTestEpochMs`,
            `lastErrorCategory`,
            `lastErrorMessage`,
            `lastLatencyMs`,
            0,
            `createdAtEpochMs`,
            `updatedAtEpochMs`
          FROM `provider_api_configs`
          WHERE `hasApiKey` = 1
          """.trimIndent()
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `routing_policy_config` (
            `id` TEXT NOT NULL,
            `routingMode` TEXT NOT NULL,
            `preferredConfigId` TEXT,
            `preferredModelId` TEXT,
            `priorityOrderJson` TEXT NOT NULL,
            `allowFailoverInAutomaticModes` INTEGER NOT NULL,
            `allowManualModeFailover` INTEGER NOT NULL,
            `allowKeyFailover` INTEGER NOT NULL,
            `maxFailoverAttempts` INTEGER NOT NULL,
            `tokenWarningThreshold` INTEGER,
            `estimatedSpendWarningUsd` REAL,
            `taskPreferredCapabilitiesJson` TEXT NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `ai_request_history` (
            `id` TEXT NOT NULL,
            `projectId` TEXT,
            `projectName` TEXT,
            `conversationId` TEXT,
            `providerId` TEXT NOT NULL,
            `providerName` TEXT NOT NULL,
            `configId` TEXT NOT NULL,
            `configLabel` TEXT NOT NULL,
            `modelId` TEXT NOT NULL,
            `apiKeyId` TEXT,
            `apiKeyLabel` TEXT,
            `routingMode` TEXT NOT NULL,
            `taskType` TEXT NOT NULL,
            `selectionReason` TEXT NOT NULL,
            `fallbackOccurred` INTEGER NOT NULL,
            `fallbackSummary` TEXT,
            `status` TEXT NOT NULL,
            `errorCategory` TEXT,
            `errorMessage` TEXT,
            `durationMs` INTEGER NOT NULL,
            `inputTokens` INTEGER,
            `outputTokens` INTEGER,
            `totalTokens` INTEGER,
            `cachedTokens` INTEGER,
            `usageSource` TEXT NOT NULL,
            `estimatedCostUsd` REAL,
            `costSource` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_ai_request_history_createdAtEpochMs` ON `ai_request_history` (`createdAtEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_ai_request_history_projectId_createdAtEpochMs` ON `ai_request_history` (`projectId`, `createdAtEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_ai_request_history_providerId_createdAtEpochMs` ON `ai_request_history` (`providerId`, `createdAtEpochMs`)"
        )
      }
    }

  val MIGRATION_10_11: Migration =
    object : Migration(10, 11) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `workflow_runs` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `conversationId` TEXT,
            `title` TEXT NOT NULL,
            `originalUserRequest` TEXT NOT NULL,
            `planSummary` TEXT NOT NULL,
            `plannerSource` TEXT NOT NULL,
            `complexityLevel` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `requiresUserAuthorization` INTEGER NOT NULL,
            `authorizedByUser` INTEGER NOT NULL,
            `currentTaskId` TEXT,
            `allowParallelIndependent` INTEGER NOT NULL,
            `totalModelRequests` INTEGER NOT NULL,
            `failedModelRequests` INTEGER NOT NULL,
            `retryCount` INTEGER NOT NULL,
            `modelsUsedJson` TEXT NOT NULL,
            `actualTokensTotal` INTEGER NOT NULL,
            `estimatedTokensTotal` INTEGER NOT NULL,
            `estimatedCostUsd` REAL,
            `costSource` TEXT NOT NULL,
            `errorMessage` TEXT,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            `completedAtEpochMs` INTEGER,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_workflow_runs_projectId` ON `workflow_runs` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_workflow_runs_projectId_updatedAtEpochMs` ON `workflow_runs` (`projectId`, `updatedAtEpochMs`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `workflow_tasks` (
            `id` TEXT NOT NULL,
            `workflowId` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `orderIndex` INTEGER NOT NULL,
            `title` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `objective` TEXT NOT NULL,
            `roleHint` TEXT NOT NULL,
            `preferredTaskType` TEXT NOT NULL,
            `requiredCapabilitiesJson` TEXT NOT NULL,
            `requiredContextPathsJson` TEXT NOT NULL,
            `dependencyTaskIdsJson` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `assignedProviderId` TEXT,
            `assignedProviderName` TEXT,
            `assignedConfigId` TEXT,
            `assignedModelId` TEXT,
            `assignedModelDisplayName` TEXT,
            `overrideConfigId` TEXT,
            `overrideModelId` TEXT,
            `expectedOutputsJson` TEXT NOT NULL,
            `relatedFilesJson` TEXT NOT NULL,
            `verificationMode` TEXT NOT NULL,
            `verificationStateJson` TEXT NOT NULL,
            `stagedChangeSetId` TEXT,
            `errorMessage` TEXT,
            `errorCategory` TEXT,
            `completionSummary` TEXT,
            `attemptCount` INTEGER NOT NULL,
            `retryCount` INTEGER NOT NULL,
            `needsRecovery` INTEGER NOT NULL,
            `tokensUsed` INTEGER,
            `usageSource` TEXT NOT NULL,
            `estimatedCostUsd` REAL,
            `costSource` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `startedAtEpochMs` INTEGER,
            `completedAtEpochMs` INTEGER,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`workflowId`) REFERENCES `workflow_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_workflow_tasks_workflowId` ON `workflow_tasks` (`workflowId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_workflow_tasks_projectId` ON `workflow_tasks` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_workflow_tasks_workflowId_orderIndex` ON `workflow_tasks` (`workflowId`, `orderIndex`)"
        )
      }
    }

  val MIGRATION_11_12: Migration =
    object : Migration(11, 12) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `hosting_accounts` (
            `id` TEXT NOT NULL,
            `providerKind` TEXT NOT NULL,
            `label` TEXT NOT NULL,
            `accountIdentifier` TEXT NOT NULL,
            `apiBaseUrl` TEXT NOT NULL,
            `credentialId` TEXT NOT NULL,
            `hasToken` INTEGER NOT NULL,
            `maskedToken` TEXT,
            `scopes` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_publishing_configs` (
            `projectId` TEXT NOT NULL,
            `preferredMethod` TEXT NOT NULL,
            `selectedEnvironment` TEXT NOT NULL,
            `selectedProviderKind` TEXT,
            `selectedHostingAccountId` TEXT,
            `targetSiteOrRepo` TEXT NOT NULL,
            `branchOrChannel` TEXT NOT NULL,
            `outputDirectory` TEXT NOT NULL,
            `buildCommand` TEXT NOT NULL,
            `pwaEnabled` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`projectId`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_env_vars` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `environment` TEXT NOT NULL,
            `varKey` TEXT NOT NULL,
            `isSecret` INTEGER NOT NULL,
            `credentialId` TEXT,
            `plainValue` TEXT,
            `maskedValue` TEXT NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_env_vars_projectId` ON `project_env_vars` (`projectId`)"
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_project_env_vars_projectId_environment_varKey` ON `project_env_vars` (`projectId`, `environment`, `varKey`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_deployments` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `releaseId` TEXT,
            `providerKind` TEXT NOT NULL,
            `hostingAccountId` TEXT,
            `environment` TEXT NOT NULL,
            `method` TEXT NOT NULL,
            `stage` TEXT NOT NULL,
            `progressPercent` INTEGER,
            `targetIdentifier` TEXT NOT NULL,
            `outputDirectory` TEXT NOT NULL,
            `publishedUrl` TEXT,
            `providerDeploymentId` TEXT,
            `logsJson` TEXT NOT NULL,
            `errorMessage` TEXT,
            `gitCommitShortHash` TEXT,
            `gitBranch` TEXT,
            `startedAtEpochMs` INTEGER NOT NULL,
            `finishedAtEpochMs` INTEGER,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_deployments_projectId` ON `project_deployments` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_deployments_projectId_startedAtEpochMs` ON `project_deployments` (`projectId`, `startedAtEpochMs`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `project_releases` (
            `id` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `releaseName` TEXT NOT NULL,
            `versionLabel` TEXT NOT NULL,
            `releaseType` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `environment` TEXT,
            `gitCommitHash` TEXT,
            `gitCommitShortHash` TEXT,
            `gitBranch` TEXT,
            `publishedUrl` TEXT,
            `deploymentId` TEXT,
            `buildRecordId` TEXT,
            `artifactFileName` TEXT,
            `artifactPath` TEXT,
            `artifactSizeBytes` INTEGER,
            `artifactSha256` TEXT,
            `signatureKind` TEXT,
            `releaseNotes` TEXT NOT NULL,
            `logsSummary` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `completedAtEpochMs` INTEGER,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_releases_projectId` ON `project_releases` (`projectId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_project_releases_projectId_createdAtEpochMs` ON `project_releases` (`projectId`, `createdAtEpochMs`)"
        )
      }
    }

  val MIGRATION_12_13: Migration =
    object : Migration(12, 13) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `security_permission_grants` (
            `id` TEXT NOT NULL,
            `principalType` TEXT NOT NULL,
            `principalId` TEXT NOT NULL,
            `capability` TEXT NOT NULL,
            `scopeProjectId` TEXT,
            `scopeIntegrationId` TEXT,
            `level` TEXT NOT NULL,
            `note` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_security_permission_grants_scopeProjectId_capability` ON `security_permission_grants` (`scopeProjectId`, `capability`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_security_permission_grants_principalType_principalId` ON `security_permission_grants` (`principalType`, `principalId`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `security_audit_logs` (
            `id` TEXT NOT NULL,
            `timestampEpochMs` INTEGER NOT NULL,
            `eventType` TEXT NOT NULL,
            `outcome` TEXT NOT NULL,
            `principalType` TEXT NOT NULL,
            `principalId` TEXT NOT NULL,
            `principalDisplayName` TEXT NOT NULL,
            `projectId` TEXT,
            `capability` TEXT,
            `integrationId` TEXT,
            `toolName` TEXT,
            `summary` TEXT NOT NULL,
            `details` TEXT NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_security_audit_logs_projectId_timestampEpochMs` ON `security_audit_logs` (`projectId`, `timestampEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_security_audit_logs_timestampEpochMs` ON `security_audit_logs` (`timestampEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_security_audit_logs_eventType` ON `security_audit_logs` (`eventType`)"
        )
      }
    }

  val MIGRATION_13_14: Migration =
    object : Migration(13, 14) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `mcp_servers` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `transportType` TEXT NOT NULL,
            `endpointUrl` TEXT NOT NULL,
            `allowInsecureHttp` INTEGER NOT NULL,
            `stdioCommand` TEXT NOT NULL,
            `stdioArgs` TEXT NOT NULL,
            `authMethod` TEXT NOT NULL,
            `authHeaderName` TEXT NOT NULL,
            `credentialId` TEXT NOT NULL,
            `hasCredentials` INTEGER NOT NULL,
            `maskedCredential` TEXT,
            `customHeadersJson` TEXT NOT NULL,
            `timeoutMs` INTEGER NOT NULL,
            `enabled` INTEGER NOT NULL,
            `projectScopeId` TEXT,
            `defaultPermissionPolicy` TEXT NOT NULL,
            `connectionState` TEXT NOT NULL,
            `negotiatedProtocolVersion` TEXT,
            `serverTitle` TEXT,
            `serverVersion` TEXT,
            `serverCapabilitiesJson` TEXT NOT NULL,
            `supportsTools` INTEGER NOT NULL,
            `supportsResources` INTEGER NOT NULL,
            `supportsPrompts` INTEGER NOT NULL,
            `supportsListChanged` INTEGER NOT NULL,
            `sessionId` TEXT,
            `lastConnectedAtEpochMs` INTEGER,
            `lastErrorMessage` TEXT,
            `lastLatencyMs` INTEGER,
            `reconnectAttempts` INTEGER NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_mcp_servers_updatedAtEpochMs` ON `mcp_servers` (`updatedAtEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_mcp_servers_projectScopeId` ON `mcp_servers` (`projectScopeId`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `mcp_discovered_tools` (
            `stableId` TEXT NOT NULL,
            `serverId` TEXT NOT NULL,
            `serverName` TEXT NOT NULL,
            `rawToolName` TEXT NOT NULL,
            `title` TEXT,
            `description` TEXT NOT NULL,
            `inputSchemaJson` TEXT NOT NULL,
            `schemaValid` INTEGER NOT NULL,
            `schemaIssues` TEXT,
            `readOnlyHint` INTEGER NOT NULL,
            `destructiveHint` INTEGER NOT NULL,
            `idempotentHint` INTEGER NOT NULL,
            `openWorldHint` INTEGER NOT NULL,
            `discoveredAtEpochMs` INTEGER NOT NULL,
            `available` INTEGER NOT NULL,
            `permissionPolicy` TEXT NOT NULL,
            PRIMARY KEY(`stableId`),
            FOREIGN KEY(`serverId`) REFERENCES `mcp_servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_mcp_discovered_tools_serverId` ON `mcp_discovered_tools` (`serverId`)"
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_mcp_discovered_tools_serverId_rawToolName` ON `mcp_discovered_tools` (`serverId`, `rawToolName`)"
        )
      }
    }

  val MIGRATION_14_15: Migration =
    object : Migration(14, 15) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `mcp_preset_connections` (
            `presetId` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `clientId` TEXT NOT NULL,
            `hasClientSecret` INTEGER NOT NULL,
            `redirectUri` TEXT NOT NULL,
            `enabledServicesCsv` TEXT NOT NULL,
            `requestedScopesCsv` TEXT NOT NULL,
            `grantedScopesCsv` TEXT NOT NULL,
            `connectionStatus` TEXT NOT NULL,
            `accountEmail` TEXT,
            `accountDisplayName` TEXT,
            `accountSubjectId` TEXT,
            `youtubeChannelId` TEXT,
            `youtubeChannelTitle` TEXT,
            `youtubeSubscriberCount` INTEGER,
            `youtubeVideoCount` INTEGER,
            `defaultPermissionPolicy` TEXT NOT NULL,
            `projectScopeId` TEXT,
            `toolPoliciesJson` TEXT NOT NULL,
            `hasAccessToken` INTEGER NOT NULL,
            `hasRefreshToken` INTEGER NOT NULL,
            `maskedAccessToken` TEXT,
            `tokenExpiresAtEpochMs` INTEGER,
            `lastConnectedAtEpochMs` INTEGER,
            `lastHealthCheckAtEpochMs` INTEGER,
            `lastErrorMessage` TEXT,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`presetId`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `youtube_quota_state` (
            `id` TEXT NOT NULL,
            `quotaDayKey` TEXT NOT NULL,
            `dailyLimitUnits` INTEGER NOT NULL,
            `unitsUsedToday` INTEGER NOT NULL,
            `isQuotaExhausted` INTEGER NOT NULL,
            `lastExhaustedAtEpochMs` INTEGER,
            `lastQuotaErrorMessage` TEXT,
            `totalCallsToday` INTEGER NOT NULL,
            `cacheHitsToday` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
      }
    }

  val MIGRATION_15_16: Migration =
    object : Migration(15, 16) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramAccountId` TEXT")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramUsername` TEXT")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramAccountType` TEXT")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramFollowersCount` INTEGER")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramMediaCount` INTEGER")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramTokenType` TEXT")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramLastTokenRefreshEpochMs` INTEGER")
        db.execSQL(
          "ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramRateLimitPct` INTEGER NOT NULL DEFAULT 0"
        )
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramPublishQuotaUsed24h` INTEGER")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `instagramPublishQuotaLimit24h` INTEGER")
      }
    }

  val MIGRATION_16_17: Migration =
    object : Migration(16, 17) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE `mcp_preset_connections` ADD COLUMN `higgsfieldApiBaseUrl` TEXT NOT NULL DEFAULT 'https://api.higgsfield.ai'"
        )
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `higgsfieldBalanceUsd` REAL")
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `higgsfieldBalanceNote` TEXT")
        db.execSQL(
          "ALTER TABLE `mcp_preset_connections` ADD COLUMN `higgsfieldCatalogSource` TEXT NOT NULL DEFAULT 'VERIFIED_DOCUMENTED_CATALOG'"
        )
        db.execSQL("ALTER TABLE `mcp_preset_connections` ADD COLUMN `higgsfieldCatalogUpdatedAtEpochMs` INTEGER")
        db.execSQL(
          "ALTER TABLE `mcp_preset_connections` ADD COLUMN `higgsfieldSettingsJson` TEXT NOT NULL DEFAULT '{}'"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `higgsfield_generation_jobs` (
            `jobId` TEXT NOT NULL,
            `providerRequestId` TEXT,
            `idempotencyKey` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `requestingPrincipal` TEXT NOT NULL,
            `requestingModelId` TEXT,
            `modelId` TEXT NOT NULL,
            `modelDisplayName` TEXT NOT NULL,
            `presetId` TEXT,
            `generationType` TEXT NOT NULL,
            `prompt` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `parametersJson` TEXT NOT NULL,
            `referencesJson` TEXT NOT NULL,
            `outputCount` INTEGER NOT NULL,
            `estimatedCostUsd` REAL,
            `isExactEstimate` INTEGER NOT NULL,
            `costSummary` TEXT NOT NULL,
            `statusUrl` TEXT,
            `cancelUrl` TEXT,
            `resultsJson` TEXT NOT NULL,
            `savedProjectPathsJson` TEXT NOT NULL,
            `errorMessage` TEXT,
            `billingNote` TEXT,
            `createdAtEpochMs` INTEGER NOT NULL,
            `submittedAtEpochMs` INTEGER,
            `updatedAtEpochMs` INTEGER NOT NULL,
            `completedAtEpochMs` INTEGER,
            PRIMARY KEY(`jobId`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_higgsfield_generation_jobs_projectId_createdAtEpochMs` ON `higgsfield_generation_jobs` (`projectId`, `createdAtEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_higgsfield_generation_jobs_status` ON `higgsfield_generation_jobs` (`status`)"
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_higgsfield_generation_jobs_idempotencyKey` ON `higgsfield_generation_jobs` (`idempotencyKey`)"
        )
      }
    }

  val MIGRATION_17_18: Migration =
    object : Migration(17, 18) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `mother_session_configs` (
            `id` TEXT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `projectId` TEXT,
            `status` TEXT NOT NULL,
            `activeEnvironment` TEXT NOT NULL,
            `deviceControlEnabled` INTEGER NOT NULL DEFAULT 0,
            `allowBrowserSession` INTEGER NOT NULL DEFAULT 1,
            `maxConcurrentAgents` INTEGER NOT NULL DEFAULT 4,
            `allowedAndroidPackagesJson` TEXT NOT NULL DEFAULT '[]',
            `lastErrorMessage` TEXT,
            `recoveryNotice` TEXT,
            `wasActiveBeforeExit` INTEGER NOT NULL DEFAULT 0,
            `startedAtEpochMs` INTEGER,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `mother_action_history` (
            `id` TEXT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `projectId` TEXT,
            `agentId` TEXT NOT NULL,
            `agentLabel` TEXT NOT NULL,
            `environment` TEXT NOT NULL,
            `actionType` TEXT NOT NULL,
            `targetSummary` TEXT NOT NULL,
            `outcome` TEXT NOT NULL,
            `requiredApproval` INTEGER NOT NULL DEFAULT 0,
            `errorMessage` TEXT,
            `timestampEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_mother_action_history_timestampEpochMs` ON `mother_action_history` (`timestampEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_mother_action_history_sessionId_timestampEpochMs` ON `mother_action_history` (`sessionId`, `timestampEpochMs`)"
        )
      }
    }

  val MIGRATION_18_19: Migration =
    object : Migration(18, 19) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `team_definitions` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `projectScopeId` TEXT,
            `isDefaultTemplate` INTEGER NOT NULL DEFAULT 0,
            `membersJson` TEXT NOT NULL,
            `executionPolicyJson` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_team_definitions_updatedAtEpochMs` ON `team_definitions` (`updatedAtEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_team_definitions_projectScopeId` ON `team_definitions` (`projectScopeId`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `team_sessions` (
            `id` TEXT NOT NULL,
            `teamId` TEXT NOT NULL,
            `teamName` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `userPrompt` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `membersSnapshotJson` TEXT NOT NULL,
            `executionPolicyJson` TEXT NOT NULL,
            `headMemberId` TEXT,
            `headModeLabel` TEXT NOT NULL,
            `messagesJson` TEXT NOT NULL,
            `decisionsJson` TEXT NOT NULL,
            `activeLocksJson` TEXT NOT NULL,
            `conflictsJson` TEXT NOT NULL,
            `verificationSummaryJson` TEXT NOT NULL,
            `usageSummaryJson` TEXT NOT NULL,
            `costEstimateJson` TEXT,
            `finalReportJson` TEXT,
            `activeCycleCount` INTEGER NOT NULL DEFAULT 0,
            `wasRunningBeforeExit` INTEGER NOT NULL DEFAULT 0,
            `pauseOrStopReason` TEXT,
            `lastErrorMessage` TEXT,
            `startedAtEpochMs` INTEGER,
            `completedAtEpochMs` INTEGER,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_team_sessions_projectId_updatedAtEpochMs` ON `team_sessions` (`projectId`, `updatedAtEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_team_sessions_teamId` ON `team_sessions` (`teamId`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `team_tasks` (
            `id` TEXT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `projectId` TEXT NOT NULL,
            `orderIndex` INTEGER NOT NULL,
            `title` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `assignedMemberId` TEXT,
            `supportingMemberIdsJson` TEXT NOT NULL,
            `requiredRole` TEXT NOT NULL,
            `priority` TEXT NOT NULL,
            `dependencyTaskIdsJson` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `relevantFilesJson` TEXT NOT NULL,
            `stagedChangeSetId` TEXT,
            `completionEvidence` TEXT,
            `verificationSummary` TEXT,
            `errorMessage` TEXT,
            `attemptCount` INTEGER NOT NULL DEFAULT 0,
            `retryCount` INTEGER NOT NULL DEFAULT 0,
            `cycleCount` INTEGER NOT NULL DEFAULT 0,
            `createdAtEpochMs` INTEGER NOT NULL,
            `startedAtEpochMs` INTEGER,
            `completedAtEpochMs` INTEGER,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`sessionId`) REFERENCES `team_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_team_tasks_sessionId_orderIndex` ON `team_tasks` (`sessionId`, `orderIndex`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_team_tasks_projectId` ON `team_tasks` (`projectId`)"
        )
      }
    }

  val MIGRATION_19_20: Migration =
    object : Migration(19, 20) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `installed_skills` (
            `id` TEXT NOT NULL,
            `slug` TEXT NOT NULL,
            `frontmatterJson` TEXT NOT NULL,
            `instructionsMarkdown` TEXT NOT NULL,
            `rawSkillMd` TEXT NOT NULL,
            `resourcesJson` TEXT NOT NULL,
            `categoriesJson` TEXT NOT NULL,
            `dependenciesJson` TEXT NOT NULL,
            `securityInspectionJson` TEXT NOT NULL,
            `sourceInfoJson` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `isGlobalDefault` INTEGER NOT NULL,
            `isUserModified` INTEGER NOT NULL,
            `activeVersionId` TEXT NOT NULL,
            `versionLabel` TEXT NOT NULL,
            `contentHash` TEXT NOT NULL,
            `storagePath` TEXT NOT NULL,
            `pendingUpdateVersion` TEXT,
            `pendingUpdateSummary` TEXT,
            `metadataTokenEstimate` INTEGER NOT NULL,
            `fullInstructionTokenEstimate` INTEGER NOT NULL,
            `installedAtEpochMs` INTEGER NOT NULL,
            `updatedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_installed_skills_slug` ON `installed_skills` (`slug`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_installed_skills_updatedAtEpochMs` ON `installed_skills` (`updatedAtEpochMs`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `skill_versions` (
            `versionId` TEXT NOT NULL,
            `skillId` TEXT NOT NULL,
            `versionLabel` TEXT NOT NULL,
            `commitHash` TEXT,
            `contentHash` TEXT NOT NULL,
            `storagePath` TEXT NOT NULL,
            `releaseNotes` TEXT NOT NULL,
            `createdAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`versionId`),
            FOREIGN KEY(`skillId`) REFERENCES `installed_skills`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_skill_versions_skillId_createdAtEpochMs` ON `skill_versions` (`skillId`, `createdAtEpochMs`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `skill_assignments` (
            `id` TEXT NOT NULL,
            `skillId` TEXT NOT NULL,
            `scope` TEXT NOT NULL,
            `targetId` TEXT NOT NULL,
            `priority` INTEGER NOT NULL,
            `enabled` INTEGER NOT NULL,
            `autoActivate` INTEGER NOT NULL,
            `note` TEXT NOT NULL,
            `assignedAtEpochMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`skillId`) REFERENCES `installed_skills`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_skill_assignments_skillId` ON `skill_assignments` (`skillId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_skill_assignments_scope_targetId` ON `skill_assignments` (`scope`, `targetId`)"
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_skill_assignments_skillId_scope_targetId` ON `skill_assignments` (`skillId`, `scope`, `targetId`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `skill_execution_history` (
            `id` TEXT NOT NULL,
            `timestampEpochMs` INTEGER NOT NULL,
            `projectId` TEXT,
            `teamSessionId` TEXT,
            `agentId` TEXT NOT NULL,
            `agentLabel` TEXT NOT NULL,
            `modelId` TEXT NOT NULL,
            `providerName` TEXT NOT NULL,
            `taskSummary` TEXT NOT NULL,
            `skillId` TEXT NOT NULL,
            `skillSlug` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `compatibilityMode` TEXT NOT NULL,
            `selectionReason` TEXT NOT NULL,
            `loadedResourcesJson` TEXT NOT NULL,
            `missingDependenciesJson` TEXT NOT NULL,
            `mcpToolsUsedJson` TEXT NOT NULL,
            `skippedOrFailureReason` TEXT,
            `tokensInjected` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_skill_execution_history_timestampEpochMs` ON `skill_execution_history` (`timestampEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_skill_execution_history_skillId_timestampEpochMs` ON `skill_execution_history` (`skillId`, `timestampEpochMs`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_skill_execution_history_projectId_timestampEpochMs` ON `skill_execution_history` (`projectId`, `timestampEpochMs`)"
        )
      }
    }

  val MIGRATION_20_21: Migration =
    object : Migration(20, 21) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE `team_definitions` ADD COLUMN `executionMode` TEXT NOT NULL DEFAULT 'FOLLOW_GLOBAL'"
        )
        db.execSQL(
          "ALTER TABLE `team_sessions` ADD COLUMN `isMasterLooping` INTEGER NOT NULL DEFAULT 0"
        )
        db.execSQL(
          "ALTER TABLE `team_sessions` ADD COLUMN `masterLoopPhase` TEXT NOT NULL DEFAULT 'IDLE'"
        )
        db.execSQL(
          "ALTER TABLE `team_sessions` ADD COLUMN `masterLoopJson` TEXT NOT NULL DEFAULT '{}'"
        )
        db.execSQL("ALTER TABLE `team_tasks` ADD COLUMN `featureId` TEXT")
        db.execSQL("ALTER TABLE `team_tasks` ADD COLUMN `acceptanceCriteria` TEXT")
        db.execSQL("ALTER TABLE `team_tasks` ADD COLUMN `assignedTests` TEXT")
        db.execSQL("ALTER TABLE `team_tasks` ADD COLUMN `headGeneratedBrief` TEXT")
      }
    }

  val ALL_MIGRATIONS: Array<Migration> =
    arrayOf(
      MIGRATION_1_2,
      MIGRATION_2_3,
      MIGRATION_3_4,
      MIGRATION_4_5,
      MIGRATION_5_6,
      MIGRATION_6_7,
      MIGRATION_7_8,
      MIGRATION_8_9,
      MIGRATION_9_10,
      MIGRATION_10_11,
      MIGRATION_11_12,
      MIGRATION_12_13,
      MIGRATION_13_14,
      MIGRATION_14_15,
      MIGRATION_15_16,
      MIGRATION_16_17,
      MIGRATION_17_18,
      MIGRATION_18_19,
      MIGRATION_19_20,
      MIGRATION_20_21,
    )
}

@Database(
  entities =
    [
      ProjectEntity::class,
      ProjectFileEntity::class,
      ProjectActivityEntity::class,
      ProjectAiConversationEntity::class,
      ProjectAiMessageEntity::class,
      WorkspaceChangeSetEntity::class,
      ProjectPreviewConfigEntity::class,
      ProjectBuildConfigEntity::class,
      AndroidBuildRecordEntity::class,
      BuildRunnerConfigEntity::class,
      GitAuthorSettingsEntity::class,
      GitHubAccountSessionEntity::class,
      ProjectGitRemoteBindingEntity::class,
      ProjectDiagnosticRunEntity::class,
      WorkflowRunEntity::class,
      WorkflowTaskEntity::class,
      HostingAccountEntity::class,
      ProjectPublishingConfigEntity::class,
      ProjectEnvVariableEntity::class,
      DeploymentRecordEntity::class,
      ReleaseRecordEntity::class,
      AIProviderEntity::class,
      ProviderApiConfigEntity::class,
      ProviderApiKeyEntity::class,
      ProviderModelEntity::class,
      RoutingPolicyConfigEntity::class,
      AiRequestHistoryEntity::class,
      PermissionGrantEntity::class,
      SecurityAuditLogEntity::class,
      McpServerEntity::class,
      McpToolEntity::class,
      McpPresetConnectionEntity::class,
      YouTubeQuotaStateEntity::class,
      HiggsfieldGenerationJobEntity::class,
      MotherSessionEntity::class,
      MotherActionRecordEntity::class,
      TeamDefinitionEntity::class,
      TeamSessionEntity::class,
      TeamTaskEntity::class,
      InstalledSkillEntity::class,
      SkillVersionEntity::class,
      SkillAssignmentEntity::class,
      SkillExecutionHistoryEntity::class,
    ],
  version = 21,
  exportSchema = false,
)
abstract class OasisDatabase : RoomDatabase() {
  abstract fun projectDao(): ProjectDao

  abstract fun providerDao(): ProviderDao

  abstract fun skillDao(): SkillDao

  companion object {
    private const val DB_NAME = "oasis_corp_projects.db"

    @Volatile private var instance: OasisDatabase? = null

    fun getInstance(context: Context): OasisDatabase =
      instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                OasisDatabase::class.java,
                DB_NAME,
              )
              .addMigrations(*OasisDatabaseMigrations.ALL_MIGRATIONS)
              .build()
              .also { instance = it }
        }
  }
}
