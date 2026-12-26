package com.ahmed.qcysealbooster.audio

import android.content.Context
import com.ahmed.qcysealbooster.model.BoostRuntimeStatus
import com.ahmed.qcysealbooster.model.BoostSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide reactive store synchronizing UI state with the foreground audio service.
 */
object BoostRepository {

    private var prefs: BoostPreferences? = null

    private val _settings = MutableStateFlow(BoostSettings())
    val settings: StateFlow<BoostSettings> = _settings.asStateFlow()

    private val _runtime = MutableStateFlow(BoostRuntimeStatus())
    val runtime: StateFlow<BoostRuntimeStatus> = _runtime.asStateFlow()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (prefs == null) {
            val store = BoostPreferences(context.applicationContext)
            prefs = store
            _settings.value = store.load()
        }
    }

    fun updateSettings(context: Context, transform: (BoostSettings) -> BoostSettings) {
        ensureInitialized(context)
        val updated = transform(_settings.value)
        _settings.value = updated
        prefs?.save(updated)
    }

    fun updateRuntime(transform: (BoostRuntimeStatus) -> BoostRuntimeStatus) {
        _runtime.value = transform(_runtime.value)
    }

    fun hasCompletedOnboarding(context: Context): Boolean {
        ensureInitialized(context)
        return prefs?.hasCompletedOnboarding() ?: true
    }

    fun markOnboardingCompleted(context: Context) {
        ensureInitialized(context)
        prefs?.markOnboardingCompleted()
    }
}
