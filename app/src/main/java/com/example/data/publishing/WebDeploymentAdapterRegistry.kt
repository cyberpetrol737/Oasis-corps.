package com.example.data.publishing

import com.example.domain.model.PublishingProviderKind
import okhttp3.OkHttpClient

class WebDeploymentAdapterRegistry(
  httpClient: OkHttpClient = defaultPublishingOkHttpClient(),
) {
  private val adapters: Map<PublishingProviderKind, WebDeploymentAdapter> =
    listOf(
      NetlifyDeploymentAdapter(httpClient),
      VercelDeploymentAdapter(httpClient),
      GitHubPagesDeploymentAdapter(httpClient),
      CustomWebhookDeploymentAdapter(httpClient),
    ).associateBy { it.providerKind }

  fun get(kind: PublishingProviderKind): WebDeploymentAdapter =
    adapters[kind] ?: error("Unsupported publishing provider: $kind")

  fun all(): List<WebDeploymentAdapter> = adapters.values.toList()
}
