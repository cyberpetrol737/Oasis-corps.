package com.example.data.security

import com.example.data.diagnostics.SensitiveDataRedactor
import com.example.data.storage.ProjectRepository
import com.example.domain.model.AuditOutcome
import com.example.domain.model.CallerPrincipal
import com.example.domain.model.CallerPrincipalType
import com.example.domain.model.OasisCapability
import com.example.domain.model.SecurityAuditEvent
import com.example.domain.model.SecurityAuditEventType
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Centralized audit logger backed by Room (`security_audit_logs`) with an optional
 * in-memory fallback for standalone unit checks.
 *
 * Guarantees that raw API keys, tokens, keystore passwords, and .env secrets are NEVER
 * written to audit log summaries or details.
 */
class SecurityAuditLogger(
  private val projectRepository: ProjectRepository? = null,
) {
  private val registeredKnownSecrets = CopyOnWriteArraySet<String>()
  private val inMemoryEvents = MutableStateFlow<List<SecurityAuditEvent>>(emptyList())

  fun registerKnownSecrets(secrets: Collection<String>) {
    secrets.forEach { secret ->
      val trimmed = secret.trim()
      if (trimmed.length >= 6) {
        registeredKnownSecrets += trimmed
      }
    }
  }

  fun observeAuditLogs(): Flow<List<SecurityAuditEvent>> =
    projectRepository?.observeSecurityAuditLogs() ?: inMemoryEvents.asStateFlow()

  suspend fun getAuditLogs(): List<SecurityAuditEvent> =
    projectRepository?.getSecurityAuditLogs() ?: inMemoryEvents.value

  suspend fun clearAuditLogs() {
    projectRepository?.clearSecurityAuditLogs()
    inMemoryEvents.value = emptyList()
  }

  suspend fun logEvent(
    eventType: SecurityAuditEventType,
    outcome: AuditOutcome,
    principal: CallerPrincipal,
    projectId: String? = null,
    capability: OasisCapability? = null,
    integrationId: String? = null,
    toolName: String? = null,
    summary: String,
    details: String = "",
    knownSecrets: Collection<String> = emptyList(),
  ): SecurityAuditEvent {
    if (knownSecrets.isNotEmpty()) {
      registerKnownSecrets(knownSecrets)
    }
    val allSecrets =
      if (knownSecrets.isEmpty()) registeredKnownSecrets
      else registeredKnownSecrets + knownSecrets.map { it.trim() }.filter { it.length >= 6 }

    val safeSummary = SensitiveDataRedactor.redact(summary, allSecrets).take(260)
    val safeDetails = SensitiveDataRedactor.redact(details, allSecrets).take(600)

    val event =
      SecurityAuditEvent(
        id = UUID.randomUUID().toString(),
        timestampEpochMs = System.currentTimeMillis(),
        eventType = eventType,
        outcome = outcome,
        principalType = principal.type,
        principalId = principal.id,
        principalDisplayName = SensitiveDataRedactor.redact(principal.displayName, allSecrets),
        projectId = projectId,
        capability = capability,
        integrationId = integrationId,
        toolName = toolName,
        summary = safeSummary,
        details = safeDetails,
      )

    projectRepository?.let { repo ->
      runCatching { repo.insertSecurityAuditLog(event) }
    }
    inMemoryEvents.update { existing -> (listOf(event) + existing).take(250) }
    return event
  }

  suspend fun logCredentialBlockedLeak(
    principal: CallerPrincipal = CallerPrincipal.workspaceUser(),
    projectId: String?,
    surface: String,
    blockedTarget: String,
    knownSecrets: Collection<String> = emptyList(),
  ) {
    logEvent(
      eventType = SecurityAuditEventType.CREDENTIAL_BLOCKED_LEAK,
      outcome = AuditOutcome.BLOCKED,
      principal = principal,
      projectId = projectId,
      capability = OasisCapability.READ_ENV_VARIABLES,
      summary = "Blocked secret exposure in $surface: $blockedTarget",
      details = "SecretFilePolicy / SensitiveDataRedactor prevented sensitive value exposure.",
      knownSecrets = knownSecrets,
    )
  }

  suspend fun logCredentialEvent(
    eventType: SecurityAuditEventType,
    label: String,
    categoryLabel: String,
    projectId: String? = null,
    integrationId: String? = null,
  ) {
    logEvent(
      eventType = eventType,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      projectId = projectId,
      integrationId = integrationId,
      summary = "$categoryLabel credential: $label",
      details = "Stored/removed in isolated encrypted Vault; no plaintext credential persisted.",
    )
  }

  suspend fun logIntegrationEvent(
    connected: Boolean,
    integrationId: String,
    label: String,
    accountHint: String = "",
  ) {
    logEvent(
      eventType =
        if (connected) SecurityAuditEventType.INTEGRATION_CONNECTED
        else SecurityAuditEventType.INTEGRATION_DISCONNECTED,
      outcome = AuditOutcome.COMPLETED,
      principal = CallerPrincipal.workspaceUser(),
      integrationId = integrationId,
      summary =
        if (connected) "Connected $label${if (accountHint.isNotBlank()) " ($accountHint)" else ""}"
        else "Disconnected $label",
    )
  }
}
