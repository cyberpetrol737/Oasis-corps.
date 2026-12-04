package com.example.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.storage.PreferencesStorage
import com.example.data.storage.ProjectRepository
import com.example.data.storage.ProviderRepository
import com.example.domain.model.AppSettings
import com.example.domain.model.AppVersionInfo
import com.example.domain.model.SystemReadiness
import com.example.ui.components.OasisToastMessage
import com.example.ui.components.OasisToastTone
import com.example.ui.theme.OasisThemeMode
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AppShellUiState(
  val settings: AppSettings = AppSettings(),
  val isPreferencesLoaded: Boolean = false,
  val readiness: SystemReadiness = SystemReadiness(storageReady = true),
  val versionInfo: AppVersionInfo =
    AppVersionInfo(
      versionName = BuildConfig.VERSION_NAME,
      versionCode = BuildConfig.VERSION_CODE,
      applicationId = BuildConfig.APPLICATION_ID,
    ),
)

class AppShellViewModel(
  private val preferencesStorage: PreferencesStorage,
  projectRepository: ProjectRepository,
  providerRepository: ProviderRepository,
) : ViewModel() {

  private val toastCounter = AtomicLong(1L)
  private var toastDismissJob: Job? = null

  private val _isPreferencesLoaded = MutableStateFlow(false)
  private val _activeToast = MutableStateFlow<OasisToastMessage?>(null)
  val activeToast: StateFlow<OasisToastMessage?> = _activeToast.asStateFlow()

  private val _uiRecoveredFromError = MutableStateFlow(false)
  val uiRecoveredFromError: StateFlow<Boolean> = _uiRecoveredFromError.asStateFlow()

  val uiState: StateFlow<AppShellUiState> =
    combine(
        preferencesStorage.settings.onEach { _isPreferencesLoaded.value = true },
        preferencesStorage.storageReady,
        preferencesStorage.storageError,
        projectRepository.projects,
        providerRepository.providers,
      ) { settings, storageReady, storageError, projects, providers ->
        AppShellUiState(
          settings = settings,
          isPreferencesLoaded = true,
          readiness =
            SystemReadiness(
              storageReady = storageReady,
              configuredProvidersCount = providers.size,
              projectCount = projects.size,
              lastStorageError = storageError,
            ),
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppShellUiState(isPreferencesLoaded = _isPreferencesLoaded.value),
      )

  init {
    viewModelScope.launch {
      preferencesStorage.storageError.collect { errorMsg ->
        if (!errorMsg.isNullOrBlank()) {
          showToast(errorMsg, OasisToastTone.ERROR)
        }
      }
    }
  }

  fun setThemeMode(mode: OasisThemeMode) {
    viewModelScope.launch { preferencesStorage.setThemeMode(mode) }
  }

  fun cycleTheme() {
    val current = uiState.value.settings.themeMode
    val next =
      when (current) {
        OasisThemeMode.BLACK -> OasisThemeMode.WHITE
        OasisThemeMode.WHITE -> OasisThemeMode.AMOLED
        OasisThemeMode.AMOLED -> OasisThemeMode.BLACK
      }
    setThemeMode(next)
  }

  fun recordVisitedRoute(route: String) {
    viewModelScope.launch { preferencesStorage.setLastVisitedRoute(route) }
  }

  fun showToast(message: String, tone: OasisToastTone = OasisToastTone.INFO) {
    toastDismissJob?.cancel()
    _activeToast.value = OasisToastMessage(id = toastCounter.getAndIncrement(), message = message, tone = tone)
    toastDismissJob =
      viewModelScope.launch {
        delay(3_200L)
        _activeToast.value = null
      }
  }

  fun dismissToast() {
    toastDismissJob?.cancel()
    _activeToast.value = null
  }

  fun triggerRecoveryState() {
    _uiRecoveredFromError.value = true
  }

  fun clearRecoveryState() {
    _uiRecoveredFromError.value = false
  }
}

class AppShellViewModelFactory(
  private val preferencesStorage: PreferencesStorage,
  private val projectRepository: ProjectRepository,
  private val providerRepository: ProviderRepository,
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    if (modelClass.isAssignableFrom(AppShellViewModel::class.java)) {
      return AppShellViewModel(preferencesStorage, projectRepository, providerRepository) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
  }
}
