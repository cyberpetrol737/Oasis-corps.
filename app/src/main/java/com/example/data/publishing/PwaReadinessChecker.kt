package com.example.data.publishing

import com.example.data.diagnostics.EffectiveWorkspaceFile
import com.example.data.diagnostics.ProjectDiagnosticsEngine
import com.example.domain.model.DeploymentEnvironment
import com.example.domain.model.Project
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectPublishingConfig
import com.example.domain.model.PublishingProviderKind
import com.example.domain.model.PwaCheckItem
import com.example.domain.model.PwaReadinessReport
import java.io.File
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

/**
 * Inspects real workspace files (including unsaved editor buffers) to determine
 * genuine Progressive Web App (PWA) readiness without fabricating pass statuses.
 */
class PwaReadinessChecker(
  private val diagnosticsEngine: ProjectDiagnosticsEngine = ProjectDiagnosticsEngine(),
) {

  fun inspect(
    project: Project,
    projectRoot: File,
    savedFiles: List<ProjectFile>,
    unsavedOverrides: Map<String, String>,
    config: ProjectPublishingConfig?,
    workerBaseUrl: String? = null,
  ): PwaReadinessReport {
    val supportsWeb =
      project.framework in
        setOf(
          ProjectFramework.VANILLA_WEB,
          ProjectFramework.STATIC_SITE,
          ProjectFramework.REACT_TS,
          ProjectFramework.WEB_GAME,
        )
    if (!supportsWeb) {
      return PwaReadinessReport(
        isApplicable = false,
        isInstallableReady = false,
        isPublishable = false,
        summary = "${project.framework.displayName} is not a web/PWA project.",
      )
    }

    val effectiveTextFiles =
      diagnosticsEngine.buildEffectiveFiles(projectRoot, savedFiles, unsavedOverrides)
    val effectiveByPath = effectiveTextFiles.associateBy { it.path }
    val allKnownFilePaths =
      (savedFiles.filter { !it.isDirectory }.map { it.path } + effectiveTextFiles.map { it.path }).toSet()

    val outputDir = config?.outputDirectory?.trim()?.trim('/')?.ifBlank { "." } ?: "."
    fun scopedCandidate(relPath: String): String =
      if (outputDir == ".") relPath else "$outputDir/$relPath"

    val htmlEntry =
      listOfNotNull(
        effectiveByPath[scopedCandidate("index.html")],
        effectiveByPath["index.html"],
        effectiveByPath["dist/index.html"],
        effectiveByPath["public/index.html"],
      ).firstOrNull()

    val checks = mutableListOf<PwaCheckItem>()
    val missingItems = mutableListOf<String>()

    // 1. HTML entry
    val hasHtml = htmlEntry != null
    checks +=
      PwaCheckItem(
        id = "pwa_html_entry",
        label = "HTML Entry Document",
        passed = hasHtml,
        requiredForInstall = true,
        detail =
          if (hasHtml) "Found ${htmlEntry!!.path}."
          else "Missing index.html in publish output directory ($outputDir).",
        filePath = htmlEntry?.path ?: "index.html",
      )
    if (!hasHtml) missingItems += "index.html"

    // 2. <link rel="manifest"> + manifest JSON resolution
    val manifestLinkRegex =
      Regex("""<link\b[^>]*rel=["'][^"']*\bmanifest\b[^"']*["'][^>]*href=["']([^"']+)["']|<link\b[^>]*href=["']([^"']+)["'][^>]*rel=["'][^"']*\bmanifest\b[^"']*["']""", RegexOption.IGNORE_CASE)
    val manifestMatch = htmlEntry?.let { manifestLinkRegex.find(it.content) }
    val linkedManifestHref =
      manifestMatch?.let { m ->
        m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
      }?.takeIf { it.isNotEmpty() }

    val baseHtmlDir = htmlEntry?.path?.substringBeforeLast('/', missingDelimiterValue = "") ?: ""
    val resolvedManifestPath =
      when {
        linkedManifestHref != null -> resolveRelativePath(baseHtmlDir, linkedManifestHref)
        scopedCandidate("manifest.webmanifest") in effectiveByPath -> scopedCandidate("manifest.webmanifest")
        scopedCandidate("manifest.json") in effectiveByPath -> scopedCandidate("manifest.json")
        "manifest.webmanifest" in effectiveByPath -> "manifest.webmanifest"
        "manifest.json" in effectiveByPath -> "manifest.json"
        "public/manifest.json" in effectiveByPath -> "public/manifest.json"
        else -> null
      }
    val manifestFile = resolvedManifestPath?.let { effectiveByPath[it] }
    val hasManifestTagAndFile = linkedManifestHref != null && manifestFile != null
    checks +=
      PwaCheckItem(
        id = "pwa_manifest_link",
        label = "Web App Manifest Linked",
        passed = hasManifestTagAndFile,
        requiredForInstall = true,
        detail =
          when {
            linkedManifestHref == null && manifestFile != null ->
              "Found ${manifestFile.path}, but ${htmlEntry?.path ?: "index.html"} is missing <link rel=\"manifest\" href=\"...\">."
            linkedManifestHref != null && manifestFile == null ->
              "${htmlEntry?.path} links manifest \"$linkedManifestHref\" ($resolvedManifestPath), which does not exist."
            linkedManifestHref == null ->
              "No <link rel=\"manifest\"> or manifest.webmanifest / manifest.json found."
            else -> "Manifest linked and found at ${manifestFile!!.path}."
          },
        filePath = manifestFile?.path ?: htmlEntry?.path,
      )
    if (!hasManifestTagAndFile) missingItems += "Linked web app manifest (manifest.webmanifest / manifest.json)"

    // 3. Parse manifest JSON metadata & icons
    val manifestJson = manifestFile?.let { runCatching { JSONObject(it.content.trim()) }.getOrNull() }
    val hasValidJson = manifestFile != null && manifestJson != null
    val hasAppName =
      manifestJson != null &&
        (!manifestJson.optString("name").isNullOrBlank() ||
          !manifestJson.optString("short_name").isNullOrBlank())
    val startUrl = manifestJson?.optString("start_url").orEmpty().trim()
    val displayMode = manifestJson?.optString("display").orEmpty().trim().lowercase()
    val validDisplay = displayMode in setOf("standalone", "minimal-ui", "fullscreen", "window-controls-overlay")
    val metadataPassed = hasValidJson && hasAppName && startUrl.isNotEmpty() && validDisplay

    checks +=
      PwaCheckItem(
        id = "pwa_manifest_fields",
        label = "Manifest App Metadata",
        passed = metadataPassed,
        requiredForInstall = true,
        detail =
          when {
            manifestFile == null -> "Waiting for manifest file."
            manifestJson == null -> "${manifestFile.path} contains invalid JSON."
            !hasAppName -> "${manifestFile.path} requires \"name\" or \"short_name\"."
            startUrl.isEmpty() -> "${manifestFile.path} requires a non-empty \"start_url\"."
            !validDisplay -> "${manifestFile.path} \"display\" should be \"standalone\", \"minimal-ui\", or \"fullscreen\"."
            else -> "Manifest declares name=\"${manifestJson.optString("short_name").ifBlank { manifestJson.optString("name") }}\", start_url=\"$startUrl\", display=\"$displayMode\"."
          },
        filePath = manifestFile?.path,
      )
    if (!metadataPassed) missingItems += "Valid manifest metadata (name, start_url, display=standalone)"

    // 4. Icon sizing (192x192 + 512x512) & real file presence
    val manifestDir = manifestFile?.path?.substringBeforeLast('/', missingDelimiterValue = "") ?: ""
    val iconsArray: JSONArray? = manifestJson?.optJSONArray("icons")
    val declaredIcons = mutableListOf<Pair<String, String>>()
    if (iconsArray != null) {
      for (i in 0 until iconsArray.length()) {
        val obj = iconsArray.optJSONObject(i) ?: continue
        val src = obj.optString("src").trim()
        val sizes = obj.optString("sizes").trim()
        if (src.isNotEmpty()) declaredIcons += src to sizes
      }
    }
    val resolvedExistingIcons = mutableListOf<String>()
    val missingIconAssets = mutableListOf<String>()
    var has192 = false
    var has512 = false
    for ((src, sizes) in declaredIcons) {
      val resolvedIcon = resolveRelativePath(manifestDir, src)
      val existsInWorkspace =
        resolvedIcon in allKnownFilePaths ||
          File(projectRoot, resolvedIcon).isFile
      if (existsInWorkspace) {
        resolvedExistingIcons += resolvedIcon
        val sizeTokens = sizes.lowercase().split(Regex("\\s+"))
        if (sizeTokens.any { it == "192x192" || it == "any" }) has192 = true
        if (sizeTokens.any { it == "512x512" || it == "any" }) has512 = true
      } else {
        missingIconAssets += resolvedIcon
      }
    }
    val iconsPassed = has192 && has512 && missingIconAssets.isEmpty()
    checks +=
      PwaCheckItem(
        id = "pwa_icons",
        label = "App Icons (192px & 512px)",
        passed = iconsPassed,
        requiredForInstall = true,
        detail =
          when {
            declaredIcons.isEmpty() -> "Manifest declares no icons; installable PWAs require 192x192 and 512x512 icons."
            missingIconAssets.isNotEmpty() ->
              "Missing referenced icon file(s): ${missingIconAssets.joinToString(", ")}."
            !has192 || !has512 ->
              "Found ${resolvedExistingIcons.size} icon(s), but manifest must include both 192x192 and 512x512 sizes."
            else -> "Verified ${resolvedExistingIcons.size} icon asset(s) covering 192x192 and 512x512."
          },
        filePath = manifestFile?.path,
      )
    if (!iconsPassed) missingItems += "Existing 192x192 & 512x512 PWA icon files"

    // 5. Service worker registration & script inspection
    val swRegisterRegex =
      Regex("""serviceWorker\.register\(\s*["']([^"']+)["']""")
    val searchableSwTexts =
      listOfNotNull(htmlEntry) +
        effectiveTextFiles.filter { it.extension in setOf("js", "mjs", "ts", "tsx", "jsx") }
    var registeredSwHref: String? = null
    var registrarPath: String? = null
    for (candidate in searchableSwTexts) {
      val match = swRegisterRegex.find(candidate.content)
      if (match != null) {
        registeredSwHref = match.groupValues[1].trim()
        registrarPath = candidate.path
        break
      }
    }

    val registrarDir = registrarPath?.substringBeforeLast('/', missingDelimiterValue = "") ?: baseHtmlDir
    val candidateSwPath =
      when {
        registeredSwHref != null -> resolveRelativePath(registrarDir, registeredSwHref)
        scopedCandidate("sw.js") in effectiveByPath -> scopedCandidate("sw.js")
        scopedCandidate("service-worker.js") in effectiveByPath -> scopedCandidate("service-worker.js")
        "sw.js" in effectiveByPath -> "sw.js"
        "service-worker.js" in effectiveByPath -> "service-worker.js"
        "public/sw.js" in effectiveByPath -> "public/sw.js"
        else -> null
      }
    val swFile: EffectiveWorkspaceFile? = candidateSwPath?.let { effectiveByPath[it] }
    val swRegisteredAndExists = registeredSwHref != null && swFile != null
    checks +=
      PwaCheckItem(
        id = "pwa_service_worker",
        label = "Service Worker Registered",
        passed = swRegisteredAndExists,
        requiredForInstall = true,
        detail =
          when {
            registeredSwHref == null && swFile != null ->
              "Found ${swFile.path}, but no navigator.serviceWorker.register(...) call was detected."
            registeredSwHref != null && swFile == null ->
              "Code registers \"$registeredSwHref\" ($candidateSwPath), which does not exist in workspace."
            registeredSwHref == null ->
              "No service worker script or navigator.serviceWorker.register(...) found."
            else -> "Service worker registered at ${swFile!!.path}."
          },
        filePath = swFile?.path ?: registrarPath,
      )
    if (!swRegisteredAndExists) missingItems += "Registered Service Worker script (sw.js)"

    // 6. Offline caching handler inside service worker
    val swContent = swFile?.content.orEmpty()
    val hasFetchListener =
      swContent.contains("addEventListener('fetch'") ||
        swContent.contains("addEventListener(\"fetch\"") ||
        swContent.contains("onfetch")
    val hasCacheApi =
      swContent.contains("caches.open") || swContent.contains("caches.match") || swContent.contains("workbox")
    val offlineReady = swFile != null && hasFetchListener && hasCacheApi
    checks +=
      PwaCheckItem(
        id = "pwa_offline_cache",
        label = "Offline Fetch / Cache Strategy",
        passed = offlineReady,
        requiredForInstall = false,
        detail =
          when {
            swFile == null -> "Requires a service worker script."
            !hasFetchListener -> "${swFile.path} has no 'fetch' event handler for offline responses."
            !hasCacheApi -> "${swFile.path} handles fetch, but does not reference Cache Storage (caches.open/match)."
            else -> "${swFile.path} implements Cache Storage and fetch handling for offline support."
          },
        filePath = swFile?.path,
      )

    // 7. HTTPS deployment requirement
    val providerKind = config?.selectedProviderKind
    val env = config?.selectedEnvironment ?: DeploymentEnvironment.PRODUCTION
    val workerHttps =
      workerBaseUrl?.trim()?.lowercase()?.let { url ->
        url.startsWith("https://") || url.contains("127.0.0.1") || url.contains("localhost")
      } ?: false
    val httpsReady =
      when (providerKind) {
        PublishingProviderKind.NETLIFY,
        PublishingProviderKind.VERCEL,
        PublishingProviderKind.GITHUB_PAGES -> true
        PublishingProviderKind.CUSTOM_WEBHOOK_WORKER -> {
          val normalized = workerBaseUrl?.trim()?.lowercase().orEmpty()
          normalized.startsWith("https://") || (env != DeploymentEnvironment.PRODUCTION && workerHttps)
        }
        null -> false
      }
    checks +=
      PwaCheckItem(
        id = "pwa_https_host",
        label = "HTTPS Hosting Delivery",
        passed = httpsReady,
        requiredForInstall = true,
        detail =
          when {
            providerKind == null -> "Select an HTTPS-capable hosting provider before installing as a PWA."
            providerKind == PublishingProviderKind.CUSTOM_WEBHOOK_WORKER &&
              workerBaseUrl?.trim()?.lowercase()?.startsWith("https://") != true ->
              "Custom worker is using plain HTTP (${workerBaseUrl?.ifBlank { "unconfigured" }}); production PWAs require HTTPS."
            else -> "${providerKind.displayName} serves deployments over HTTPS."
          },
      )
    if (!httpsReady) missingItems += "HTTPS hosting target"

    val installableReady = checks.filter { it.requiredForInstall }.all { it.passed }
    val publishable = hasHtml && hasValidJson && swFile != null

    val summary =
      when {
        installableReady && offlineReady ->
          "PWA installability & offline checks passed (${resolvedExistingIcons.size} icon(s), ${swFile?.path})."
        installableReady ->
          "PWA installability requirements met; add Cache Storage offline handling in ${swFile?.path} for full offline mode."
        else ->
          "Not installable yet: missing ${missingItems.take(3).joinToString(", ")}."
      }

    return PwaReadinessReport(
      isApplicable = true,
      isInstallableReady = installableReady,
      isPublishable = publishable,
      manifestPath = manifestFile?.path,
      serviceWorkerPath = swFile?.path,
      iconPathsFound = resolvedExistingIcons,
      httpsReady = httpsReady,
      offlineReady = offlineReady,
      checks = checks,
      missingItems = missingItems,
      summary = summary,
    )
  }

  private fun resolveRelativePath(baseDir: String, rawRef: String): String {
    val cleanRef = rawRef.substringBefore('#').substringBefore('?').trim()
    val combined =
      when {
        cleanRef.startsWith("/") -> cleanRef.trimStart('/')
        baseDir.isEmpty() -> cleanRef
        else -> "$baseDir/$cleanRef"
      }
    return runCatching {
      URI("/$combined").normalize().path.trimStart('/')
    }.getOrDefault(combined.trimStart('/'))
  }
}
