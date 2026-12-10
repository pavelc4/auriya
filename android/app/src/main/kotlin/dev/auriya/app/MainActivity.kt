package dev.auriya.app

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.data.ThemePrefs
import dev.auriya.app.ui.components.AuriyaMotionScale
import dev.auriya.app.ui.components.LocalAuriyaHaptics
import dev.auriya.app.ui.components.LocalBlurIntensityDp
import dev.auriya.app.ui.components.LocalCardCornerDp
import dev.auriya.app.ui.components.ProvideModalBlurState
import dev.auriya.app.ui.components.modalBackdropBlur
import dev.auriya.app.ui.components.rememberAuriyaHaptics
import dev.auriya.app.ui.navigation.AuriyaNavigation
import dev.auriya.app.ui.theme.AuriyaTheme
import dev.auriya.app.util.LocaleHelper
import dev.auriya.app.util.UiWatchdog
import dev.auriya.app.viewmodel.ThemeViewModel
import dev.auriya.app.viewmodel.UiViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: UiViewModel by viewModels()
    private val themeViewModel: ThemeViewModel by viewModels()

    // Observable configuration state to trigger instant Compose recomposition on system QS toggle
    private var configurationState by mutableStateOf(Configuration())
    private var systemScaleObserver: ContentObserver? = null
    private val uiWatchdog: UiWatchdog by lazy { UiWatchdog.create(applicationContext) }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configurationState = Configuration(newConfig)
        LocaleHelper.applySavedLocale(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocaleHelper.applySavedLocale(this)
        enableEdgeToEdge()
        systemScaleObserver = AuriyaMotionScale.followSystemScale(this)
        configurationState = Configuration(resources.configuration)
        val motionRecomposer =
            window.decorView.createLifecycleAwareWindowRecomposer(
                coroutineContext = AuriyaMotionScale.durationScale,
                lifecycle = lifecycle,
            )
        setContent(parent = motionRecomposer) {
            val config = configurationState
            val prefs by themeViewModel.prefs.collectAsStateWithLifecycle()
            val resolvedPrefs = prefs ?: ThemePrefs()
            val currentLanguage by LocaleHelper.currentLanguage.collectAsStateWithLifecycle()
            val baseContext = LocalContext.current
            val localizedContext =
                remember(baseContext, currentLanguage, config) {
                    LocaleHelper.wrapContext(baseContext, currentLanguage)
                }
            val auriyaHaptics = rememberAuriyaHaptics(resolvedPrefs.hapticStrength)

            SideEffect {
                AuriyaMotionScale.speed = resolvedPrefs.motionSpeed
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides config,
                LocalAuriyaHaptics provides auriyaHaptics,
                LocalBlurIntensityDp provides resolvedPrefs.blurRadiusDp.dp,
                LocalCardCornerDp provides resolvedPrefs.cardCornerDp.dp,
                androidx.activity.compose.LocalActivityResultRegistryOwner provides this@MainActivity,
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides this@MainActivity,
            ) {
                AuriyaTheme(prefs = prefs) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        ProvideModalBlurState { modalBlurState ->
                            Box(modifier = Modifier.fillMaxSize().modalBackdropBlur(modalBlurState)) {
                                AuriyaNavigation(
                                    viewModel = viewModel,
                                    themeViewModel = themeViewModel,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setActive(true)
        uiWatchdog.startWhenForeground()
    }

    override fun onStop() {
        super.onStop()
        uiWatchdog.stopWhenBackground()
        viewModel.setActive(false)
    }

    override fun onDestroy() {
        systemScaleObserver?.let { contentResolver.unregisterContentObserver(it) }
        systemScaleObserver = null
        super.onDestroy()
    }
}
