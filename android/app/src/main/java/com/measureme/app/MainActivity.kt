package com.measureme.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.measureme.app.MeasureMeViewModel.MeasureState
import com.measureme.app.MeasureMeViewModel.Screen
import com.measureme.app.ui.components.rememberReducedMotion
import com.measureme.app.ui.screens.CameraScreen
import com.measureme.app.ui.screens.ErrorState
import com.measureme.app.ui.screens.LoadingScreen
import com.measureme.app.ui.screens.ResultScreen
import com.measureme.app.ui.screens.StartScreen
import com.measureme.app.ui.theme.MeasureMeTheme
import com.measureme.app.ui.theme.Mm

/**
 * Single activity. The ViewModel's state machine is the navigation
 * (Start → Camera → Analyzing → Result / Error); the app opens on the start
 * screen, and the back gesture only leaves the app from there.
 */
class MainActivity : ComponentActivity() {

    private val vm: MeasureMeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge must be requested before super.onCreate so the window
        // is laid out under the system bars from the very first frame.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // DEBUG-ONLY automated test hook (see handleDebugIntent below).
        if (BuildConfig.DEBUG) handleDebugIntent(intent)

        setContent {
            MeasureMeTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    // The root is paper, because the app now opens on the start
                    // screen; a system-bar or rotation sliver therefore shows the
                    // page tone rather than a black band.
                    Surface(modifier = Modifier.fillMaxSize(), color = Mm.Paper) {
                        val state by vm.ui.collectAsState()
                        AppRoot(vm, state, onExit = ::finish)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (BuildConfig.DEBUG) handleDebugIntent(intent)
    }

    private fun handleDebugIntent(intent: Intent?) {
        intent ?: return
        val screen = intent.getStringExtra("debug_screen")
        val photo = intent.getStringExtra("debug_photo")
        val burst = intent.getStringExtra("debug_burst")
        val debugResult = intent.getStringExtra("debug_result")
        val debugHeightCm = intent.getIntExtra("debug_height", DEFAULT_DEBUG_HEIGHT_CM)
        val debugSoftSheet = intent.getStringExtra("debug_warning")
        val subjectId = intent.getStringExtra("debug_subject_id")
        val sheetProbe = intent.getStringExtra("debug_sheet_probe")
        val refLock = intent.getBooleanExtra("debug_ref_lock", false)
        if (screen == null && photo == null && burst == null && debugResult == null &&
            !refLock && subjectId == null && sheetProbe == null
        ) {
            return
        }
        // A phone sitting locked must still light up and show the app.
        if (Build.VERSION.SDK_INT >= 27) {
            setTurnScreenOn(true)
            setShowWhenLocked(true)
        }
        if (screen != null) vm.debugJump(screen)
        // debug_result bypasses the pipeline entirely: a fixed Success state,
        // so the result screen's count-up can be checked without a photo that
        // the gate would reject.
        if (debugResult != null) vm.debugResult(debugHeightCm, debugSoftSheet != null)
        if (subjectId != null) vm.setStudySubjectId(subjectId)
        if (photo != null) vm.debugPhoto(photo)
        if (burst != null) vm.debugBurst(burst)
        if (sheetProbe != null) vm.debugSheetProbe(sheetProbe)
    }
}

/** Height the `debug_result` intent seeds unless `--ei debug_height` overrides. */
private const val DEFAULT_DEBUG_HEIGHT_CM = 172

/** The five surfaces the user can actually be looking at. */
private sealed interface AppPhase {
    data object Start : AppPhase
    data object Camera : AppPhase
    data object Analyzing : AppPhase
    data class Result(val result: MeasureMeViewModel.Result) : AppPhase
    data class Error(val message: String, val headline: String? = null) : AppPhase
}

private fun MeasureMeViewModel.UiState.toPhase(): AppPhase = when (screen) {
    Screen.START -> AppPhase.Start
    Screen.CAMERA -> AppPhase.Camera
    Screen.RESULT -> when (val m = measure) {
        is MeasureState.Loading -> AppPhase.Analyzing
        is MeasureState.Success -> AppPhase.Result(m.result)
        is MeasureState.Error -> AppPhase.Error(m.message, m.headline)
        MeasureState.Idle -> AppPhase.Camera
    }
}

@Composable
private fun AppRoot(
    vm: MeasureMeViewModel,
    state: MeasureMeViewModel.UiState,
    onExit: () -> Unit,
) {
    val reduced = rememberReducedMotion()
    val phase = state.toPhase()
    val validation by vm.validation.collectAsState()

    // Start: leave the app. Camera: back to the front door, so a stray back tap
    // on the viewfinder is not a lost session. Analyzing: stay put. Result/Error:
    // reopen the camera, which is the only way forward from either surface.
    BackHandler {
        when (phase) {
            AppPhase.Start -> onExit()
            AppPhase.Camera -> vm.backToStart()
            AppPhase.Analyzing -> Unit
            is AppPhase.Result, is AppPhase.Error -> vm.measureAgain()
        }
    }

    AnimatedContent(
        targetState = phase,
        transitionSpec = {
            if (reduced) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else when {
                // Front door → viewfinder: the camera is pulled up from below as
                // the onboarding card lifts away, so the hand-off reads as one
                // move rather than a cut. Back follows the same path in reverse.
                targetState is AppPhase.Camera && initialState is AppPhase.Start ->
                    (fadeIn(tween(420, easing = LinearOutSlowInEasing)) +
                        slideInVertically(tween(520, easing = LinearOutSlowInEasing)) { it / 9 }) togetherWith
                        (fadeOut(tween(300)) +
                            slideOutVertically(tween(520, easing = FastOutLinearInEasing)) { -it / 14 })

                targetState is AppPhase.Start ->
                    (fadeIn(tween(420, easing = LinearOutSlowInEasing)) +
                        slideInVertically(tween(520, easing = LinearOutSlowInEasing)) { -it / 14 }) togetherWith
                        (fadeOut(tween(300)) +
                            slideOutVertically(tween(520, easing = FastOutLinearInEasing)) { it / 9 })

                // The answer arrives with a short lift, not a hard cut.
                targetState is AppPhase.Result ->
                    (fadeIn(tween(420)) + slideInVertically(tween(420)) { it / 14 }) togetherWith
                        fadeOut(tween(240))

                targetState is AppPhase.Error ->
                    (fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 18 }) togetherWith
                        fadeOut(tween(200))

                else -> fadeIn(tween(260)) togetherWith fadeOut(tween(200))
            }
        },
        label = "phase",
    ) { target ->
        when (target) {
            AppPhase.Start -> StartScreen(onStart = vm::beginMeasure)

            AppPhase.Camera -> CameraScreen(
                onCameraReady = vm::warmUpAnalyzer,
                onBurstStart = vm::beginBurst,
                onBurstFrame = vm::submitBurstFrame,
                onBurstEnd = vm::finishBurst,
                onPhotoPicked = vm::onPhotoPicked,
            )

            AppPhase.Analyzing -> LoadingScreen(
                step = (state.measure as? MeasureState.Loading)?.step ?: 0,
            )

            is AppPhase.Result -> ResultScreen(
                result = target.result,
                photo = state.photo,
                onMeasureAgain = vm::measureAgain,
                onApplyCalibration = vm::applyPersonalCalibration,
                onClearCalibration = vm::clearPersonalCalibration,
                onSaveSubjectId = vm::setStudySubjectId,
                validationMessage = validation.message,
                savedRows = validation.savedRows,
                onSaveValidation = vm::saveValidation,
                onExportCsv = vm::exportValidationCsv,
            )

            is AppPhase.Error -> ErrorState(
                message = target.message,
                headline = target.headline,
                onTryAgain = vm::measureAgain,
            )
        }
    }
}
