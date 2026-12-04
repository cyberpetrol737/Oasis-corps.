package com.example.ui.components.mcp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.domain.model.McpAuthMethod
import com.example.domain.model.McpConnectionDiagnostic
import com.example.domain.model.McpServerConfig
import com.example.domain.model.McpServerDraft
import com.example.domain.model.McpToolPermissionPolicy
import com.example.domain.model.McpTransportType
import com.example.domain.model.Project
import com.example.ui.components.OasisButton
import com.example.ui.components.OasisButtonStyle
import com.example.ui.components.OasisDropdownSelector
import com.example.ui.components.OasisModalDialog
import com.example.ui.components.OasisSwitchRow
import com.example.ui.components.OasisTextField
import com.example.ui.theme.OasisCodeTypography
import com.example.ui.theme.OasisRadii
import com.example.ui.theme.OasisSpacing
import com.example.ui.theme.OasisTheme
import org.json.JSONObject

private data class McpProjectScopeChoice(
  val id: String?,
  val label: String,
)

@Composable
fun McpServerEditorDialog(
  initialServer: McpServerConfig?,
  projects: List<Project>,
  isTesting: Boolean,
  testDiagnostic: McpConnectionDiagnostic?,
  onTestDraft: (McpServerDraft) -> Unit,
  onSave: (McpServerDraft, connectImmediately: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = OasisTheme.colors
  val isEdit = initialServer != null

  val initialHeadersText =
    remember(initialServer) {
      val obj = runCatching { JSONObject(initialServer?.customHeadersJson ?: "{}") }.getOrNull()
      if (obj == null || obj.length() == 0) ""
      else {
        obj.keys().asSequence().joinToString("\n") { key -> "$key: ${obj.optString(key)}" }
      }
    }

  var name by remember(initialServer) { mutableStateOf(initialServer?.name.orEmpty()) }
  var description by remember(initialServer) { mutableStateOf(initialServer?.description.orEmpty()) }
  var transport by remember(initialServer) {
    mutableStateOf(initialServer?.transportType ?: McpTransportType.STREAMABLE_HTTP)
  }
  var endpointUrl by remember(initialServer) { mutableStateOf(initialServer?.endpointUrl.orEmpty()) }
  var allowInsecureHttp by remember(initialServer) {
    mutableStateOf(initialServer?.allowInsecureHttp ?: false)
  }
  var stdioCommand by remember(initialServer) { mutableStateOf(initialServer?.stdioCommand.orEmpty()) }
  var stdioArgs by remember(initialServer) { mutableStateOf(initialServer?.stdioArgs.orEmpty()) }
  var authMethod by remember(initialServer) {
    mutableStateOf(initialServer?.authMethod ?: McpAuthMethod.NONE)
  }
  var authHeaderName by remember(initialServer) {
    mutableStateOf(initialServer?.authHeaderName?.ifBlank { "Authorization" } ?: "Authorization")
  }
  var credentialSecret by remember { mutableStateOf("") }
  var clearStoredCredential by remember { mutableStateOf(false) }
  var customHeadersText by remember(initialServer) { mutableStateOf(initialHeadersText) }
  var timeoutSecondsText by remember(initialServer) {
    mutableStateOf((((initialServer?.timeoutMs ?: 20_000L) / 1_000L).coerceIn(2L, 120L)).toString())
  }
  var enabled by remember(initialServer) { mutableStateOf(initialServer?.enabled ?: true) }
  var selectedProjectId by remember(initialServer) { mutableStateOf(initialServer?.projectScopeId) }
  var defaultPolicy by remember(initialServer) {
    mutableStateOf(
      initialServer?.defaultPermissionPolicy?.takeIf { it != McpToolPermissionPolicy.INHERIT_SERVER }
        ?: McpToolPermissionPolicy.DENY
    )
  }
  var connectImmediately by remember(initialServer) { mutableStateOf(!isEdit) }

  val projectOptions =
    remember(projects) {
      listOf(McpProjectScopeChoice(null, "All Projects (Server Permission Required)")) +
        projects.map { McpProjectScopeChoice(it.id, it.name) }
    }
  val activeProjectOption =
    projectOptions.firstOrNull { it.id == selectedProjectId } ?: projectOptions.first()

  val serverPolicies =
    remember {
      listOf(
        McpToolPermissionPolicy.DENY,
        McpToolPermissionPolicy.ASK_EVERY_TIME,
        McpToolPermissionPolicy.ALLOW,
      )
    }

  fun buildDraft(): McpServerDraft {
    val parsedTimeoutSec = timeoutSecondsText.trim().toLongOrNull()?.coerceIn(2L, 120L) ?: 20L
    return McpServerDraft(
      name = name,
      description = description,
      transportType = transport,
      endpointUrl = endpointUrl,
      allowInsecureHttp = allowInsecureHttp,
      stdioCommand = stdioCommand,
      stdioArgs = stdioArgs,
      authMethod = authMethod,
      authHeaderName = authHeaderName,
      credentialSecret = credentialSecret,
      clearStoredCredential = clearStoredCredential,
      customHeadersText = customHeadersText,
      timeoutMs = parsedTimeoutSec * 1_000L,
      enabled = enabled,
      projectScopeId = selectedProjectId,
      defaultPermissionPolicy = defaultPolicy,
    )
  }

  val isHttpUrl = endpointUrl.trim().lowercase().startsWith("http://")
  val shape = RoundedCornerShape(OasisRadii.md)

  OasisModalDialog(
    onDismissRequest = onDismiss,
    title = if (isEdit) "Edit MCP Server" else "Add Custom MCP Server",
    modifier = Modifier.testTag("mcp_server_editor_dialog"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(OasisSpacing.sm)) {
      OasisTextField(
        value = name,
        onValueChange = { name = it },
        label = "Server Name",
        placeholder = "e.g., Docs Search or GitHub Bridge",
        inputTestTag = "mcp_editor_name_input",
      )

      OasisTextField(
        value = description,
        onValueChange = { description = it },
        label = "Description (Optional)",
        placeholder = "Purpose and exposed tools",
        inputTestTag = "mcp_editor_description_input",
      )

      OasisDropdownSelector(
        label = "Transport Protocol",
        selectedOption = transport,
        options = McpTransportType.entries,
        optionLabel = { it.label },
        onSelectOption = { transport = it },
        modifier = Modifier.testTag("mcp_editor_transport_selector"),
      )

      Text(
        text = transport.supportSummary,
        style = MaterialTheme.typography.bodySmall,
        color =
          if (transport.isSupportedOnAndroidDeployment) colors.textSecondary
          else colors.statusWarning,
      )

      if (!transport.isSupportedOnAndroidDeployment) {
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colors.statusWarningSurface, shape)
              .border(1.dp, colors.statusWarning, shape)
              .padding(OasisSpacing.xs)
              .testTag("mcp_stdio_limitation_banner"),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.WarningAmber,
              contentDescription = null,
              tint = colors.statusWarning,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = "Android Sandbox Restriction",
              style = MaterialTheme.typography.labelMedium,
              color = colors.statusWarning,
              fontWeight = FontWeight.SemiBold,
            )
          }
          Text(
            text =
              "Oasis Corp cannot spawn arbitrary local shell commands directly on Android. Run STDIO servers behind a Streamable HTTP host bridge.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
          )
        }

        OasisTextField(
          value = stdioCommand,
          onValueChange = { stdioCommand = it },
          label = "Executable (Saved for Bridge Profile)",
          placeholder = "e.g., npx or python",
          inputTestTag = "mcp_editor_stdio_command_input",
        )
        OasisTextField(
          value = stdioArgs,
          onValueChange = { stdioArgs = it },
          label = "Arguments",
          placeholder = "e.g., -y @modelcontextprotocol/server-filesystem",
          inputTestTag = "mcp_editor_stdio_args_input",
        )
      } else {
        OasisTextField(
          value = endpointUrl,
          onValueChange = { endpointUrl = it },
          label = "MCP Endpoint URL (HTTPS Recommended)",
          placeholder = "https://mcp.example.com/mcp",
          inputTestTag = "mcp_editor_endpoint_input",
        )

        if (isHttpUrl) {
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.statusWarningSurface, shape)
                .border(1.dp, colors.statusWarning, shape)
                .padding(OasisSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = "Insecure HTTP Endpoint Detected",
              style = MaterialTheme.typography.labelMedium,
              color = colors.statusWarning,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "Unencrypted HTTP sends credentials and tool data in plain text. Enable opt-in only for trusted local/dev servers.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textPrimary,
            )
            OasisSwitchRow(
              title = "Allow insecure HTTP",
              checked = allowInsecureHttp,
              onCheckedChange = { allowInsecureHttp = it },
              modifier = Modifier.testTag("mcp_editor_allow_http_switch"),
            )
          }
        }
      }

      OasisDropdownSelector(
        label = "Authentication Method",
        selectedOption = authMethod,
        options = McpAuthMethod.entries,
        optionLabel = { method -> method.label },
        onSelectOption = { next ->
          authMethod = next
          if (next == McpAuthMethod.API_KEY_HEADER && authHeaderName == "Authorization") {
            authHeaderName = "X-API-Key"
          }
        },
        modifier = Modifier.testTag("mcp_editor_auth_selector"),
      )

      if (authMethod != McpAuthMethod.NONE) {
        if (authMethod == McpAuthMethod.API_KEY_HEADER || authMethod == McpAuthMethod.CUSTOM_HEADERS) {
          OasisTextField(
            value = authHeaderName,
            onValueChange = { authHeaderName = it },
            label = "Credential Header Name",
            placeholder = "X-API-Key",
            inputTestTag = "mcp_editor_auth_header_input",
          )
        }
        OasisTextField(
          value = credentialSecret,
          onValueChange = { credentialSecret = it },
          label =
            if (initialServer?.hasCredentials == true && !clearStoredCredential) {
              "Credential Token (Stored: ${initialServer.maskedCredential ?: "••••"})"
            } else {
              "Credential Secret / Token"
            },
          placeholder =
            if (initialServer?.hasCredentials == true) "Leave blank to keep stored secret"
            else "Paste bearer token or API key",
          visualTransformation = PasswordVisualTransformation(),
          inputTestTag = "mcp_editor_secret_input",
        )
        if (initialServer?.hasCredentials == true) {
          OasisSwitchRow(
            title = "Clear stored vault credential",
            checked = clearStoredCredential,
            onCheckedChange = { clearStoredCredential = it },
            modifier = Modifier.testTag("mcp_editor_clear_secret_switch"),
          )
        }
      }

      OasisTextField(
        value = customHeadersText,
        onValueChange = { customHeadersText = it },
        label = "Custom Headers (Optional)",
        placeholder = "X-Workspace-Env: staging",
        singleLine = false,
        maxLines = 4,
        inputTestTag = "mcp_editor_custom_headers_input",
      )

      OasisTextField(
        value = timeoutSecondsText,
        onValueChange = { timeoutSecondsText = it },
        label = "Connection & Call Timeout (Seconds, 2-120)",
        placeholder = "20",
        inputTestTag = "mcp_editor_timeout_input",
      )

      OasisDropdownSelector(
        label = "Project Scope",
        selectedOption = activeProjectOption,
        options = projectOptions,
        optionLabel = { it.label },
        onSelectOption = { selectedProjectId = it.id },
        modifier = Modifier.testTag("mcp_editor_project_scope_selector"),
      )

      OasisDropdownSelector(
        label = "Default Permission Policy",
        selectedOption = defaultPolicy,
        options = serverPolicies,
        optionLabel = { it.label },
        onSelectOption = { defaultPolicy = it },
        modifier = Modifier.testTag("mcp_editor_default_policy_selector"),
      )

      OasisSwitchRow(
        title = "Server Enabled",
        description = "Disabled servers stay disconnected and expose zero tools.",
        checked = enabled,
        onCheckedChange = { enabled = it },
        modifier = Modifier.testTag("mcp_editor_enabled_switch"),
      )

      if (!isEdit && enabled && transport.isSupportedOnAndroidDeployment) {
        OasisSwitchRow(
          title = "Connect & discover tools on save",
          checked = connectImmediately,
          onCheckedChange = { connectImmediately = it },
          modifier = Modifier.testTag("mcp_editor_connect_on_save_switch"),
        )
      }

      if (testDiagnostic != null) {
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(shape)
              .background(
                if (testDiagnostic.success) colors.surfaceSecondary else colors.statusWarningSurface,
                shape,
              )
              .border(
                1.dp,
                if (testDiagnostic.success) colors.statusSuccess else colors.statusWarning,
                shape,
              )
              .padding(OasisSpacing.xs)
              .testTag("mcp_editor_test_result"),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector =
                if (testDiagnostic.success) Icons.Outlined.CheckCircle
                else Icons.Outlined.WarningAmber,
              contentDescription = null,
              tint = if (testDiagnostic.success) colors.statusSuccess else colors.statusWarning,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text =
                if (testDiagnostic.success) {
                  "Handshake Ready · ${testDiagnostic.discoveredToolCount} tool(s)"
                } else {
                  "Connection Test Failed"
                },
              style = MaterialTheme.typography.labelMedium,
              color = colors.textPrimary,
              fontWeight = FontWeight.SemiBold,
            )
          }
          if (testDiagnostic.success) {
            Text(
              text =
                "Protocol ${testDiagnostic.negotiatedProtocolVersion ?: "?"} · ${testDiagnostic.latencyMs}ms · Caps: ${testDiagnostic.capabilitiesSummary}",
              style = OasisCodeTypography.codeSmall,
              color = colors.textSecondary,
            )
          } else {
            Text(
              text = testDiagnostic.errorSummary ?: "Unknown error",
              style = MaterialTheme.typography.bodySmall,
              color = colors.statusWarning,
            )
          }
          testDiagnostic.warnings.forEach { warn ->
            Text(
              text = warn,
              style = MaterialTheme.typography.labelSmall,
              color = colors.statusWarning,
            )
          }
        }
      }

      Spacer(Modifier.height(OasisSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OasisSpacing.xs),
      ) {
        OasisButton(
          onClick = { onTestDraft(buildDraft()) },
          enabled = !isTesting,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).testTag("mcp_editor_test_button"),
        ) {
          if (isTesting) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
          }
          Text("Test")
        }
        OasisButton(
          onClick = onDismiss,
          style = OasisButtonStyle.Secondary,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.testTag("mcp_editor_cancel_button"),
        ) {
          Text("Cancel")
        }
        OasisButton(
          onClick = { onSave(buildDraft(), !isEdit && connectImmediately) },
          style = OasisButtonStyle.Primary,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).testTag("mcp_editor_save_button"),
        ) {
          Text(if (isEdit) "Save" else "Add Server")
        }
      }
    }
  }
}
