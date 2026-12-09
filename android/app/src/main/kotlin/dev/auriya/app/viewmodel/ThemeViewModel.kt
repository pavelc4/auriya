package dev.auriya.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.auriya.app.data.DarkThemeMode
import dev.auriya.app.data.HapticStrength
import dev.auriya.app.data.MotionSpeed
import dev.auriya.app.data.NavMode
import dev.auriya.app.data.NavType
import dev.auriya.app.data.ThemePrefs
import dev.auriya.app.data.ThemeRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ThemeViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val repo = ThemeRepository(app.applicationContext)

    val prefs: StateFlow<ThemePrefs?> =
        repo.prefs.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = repo.readCachedPrefs(),
        )

    fun setSeedColor(color: Int) = viewModelScope.launch { repo.setSeedColor(color) }

    fun setUseDynamicColor(enabled: Boolean) = viewModelScope.launch { repo.setUseDynamicColor(enabled) }

    fun setNavMode(mode: NavMode) = viewModelScope.launch { repo.setNavMode(mode) }

    fun setNavType(type: NavType) = viewModelScope.launch { repo.setNavType(type) }

    fun setCornerRadius(radius: Int) = viewModelScope.launch { repo.setCornerRadius(radius) }

    fun setDarkThemeMode(mode: DarkThemeMode) = viewModelScope.launch { repo.setDarkThemeMode(mode) }

    fun setAmoled(enabled: Boolean) = viewModelScope.launch { repo.setAmoled(enabled) }

    fun setSetupCompleted(completed: Boolean) = viewModelScope.launch { repo.setSetupCompleted(completed) }

    fun setOobeCompleted(completed: Boolean) = setSetupCompleted(completed)

    fun setBlurRadiusDp(radiusDp: Int) = viewModelScope.launch { repo.setBlurRadiusDp(radiusDp) }

    fun setMotionSpeed(speed: MotionSpeed) = viewModelScope.launch { repo.setMotionSpeed(speed) }

    fun setCardCornerDp(cornerDp: Int) = viewModelScope.launch { repo.setCardCornerDp(cornerDp) }

    fun setHapticStrength(strength: HapticStrength) = viewModelScope.launch { repo.setHapticStrength(strength) }
}
