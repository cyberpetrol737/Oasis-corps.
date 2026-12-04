package com.example.data.workspace

import com.example.data.providers.adapters.ProviderChatMessage
import com.example.data.providers.adapters.ProviderToolSpec
import com.example.domain.model.ContextBudgetBreakdown
import com.example.domain.model.ProjectAiMessage
import com.example.domain.model.ProjectFile

data class AssembledWorkspaceContext(
  val systemPrompt: String,
  val conversationMessages: List<ProviderChatMessage>,
  val includedFilePaths: List<String>,
  val summarizedOlderCount: Int,
  val breakdown: ContextBudgetBreakdown? = null,
)

/**
 * Intelligently assembles sanitized project context and conversation history for external AI models:
 * - Delegates budget accounting, progressive compression, and SecretFilePolicy enforcement to [ContextBudgetManager].
 * - Prioritizes active editor buffer + user-attached files + key dependency/build manifests.
 * - Clearly separates file-tree path awareness from files whose content was actually provided.
 * - Never includes host filesystem paths, .env/keystores, or API credentials.
 */
object WorkspaceContextAssembler {

  fun assemble(
    config: ProjectConfigSnapshot,
    allFiles: List<ProjectFile>,
    explicitIncludedPaths: Set<String>,
    unsavedOverrides: Map<String, String>,
    conversationHistory: List<ProjectAiMessage>,
    nativeToolsEnabled: Boolean,
    contextWindowTokens: Int? = null,
    modelId: String = "",
    modelDisplayName: String = modelId,
    tools: List<ProviderToolSpec> = emptyList(),
    liveLoopMessages: List<ProviderChatMessage> = emptyList(),
    exactProviderInputTokens: Int? = null,
    aggressiveCompression: Boolean = false,
    readFileContent: (String) -> String? = { path ->
      allFiles.firstOrNull { it.path == path && !it.isDirectory }?.content
    },
  ): AssembledWorkspaceContext {
    val fitted =
      ContextBudgetManager.prepareAndFitBudget(
        config = config,
        allFiles = allFiles,
        explicitIncludedPaths = explicitIncludedPaths,
        unsavedOverrides = unsavedOverrides,
        conversationHistory = conversationHistory,
        liveLoopMessages = liveLoopMessages,
        nativeToolsEnabled = nativeToolsEnabled,
        tools = tools,
        modelId = modelId,
        modelDisplayName = modelDisplayName.ifBlank { modelId.ifBlank { "Selected Model" } },
        configuredContextWindowTokens = contextWindowTokens,
        exactProviderInputTokens = exactProviderInputTokens,
        aggressiveCompression = aggressiveCompression,
        readFileContent = readFileContent,
      )
    return AssembledWorkspaceContext(
      systemPrompt = fitted.systemPrompt,
      conversationMessages = fitted.conversationMessages,
      includedFilePaths = fitted.includedFilePaths,
      summarizedOlderCount = fitted.summarizedOlderCount,
      breakdown = fitted.breakdown,
    )
  }
}
