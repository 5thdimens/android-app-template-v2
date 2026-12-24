package com.template.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.template.app.corelab.CoreLabScreen
import com.template.app.corelab.CoreLabViewModel
import com.template.app.diagnostics.DiagnosticsScreen
import com.template.app.diagnostics.DiagnosticsViewModel
import com.template.app.notification.NotificationHost
import com.template.core.foundation.log.Logger
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.ToastPresenter
import com.template.domain.network.model.NetworkState
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import com.template.feature.fieldsync.GuidelinesRoute
import com.template.feature.fieldsync.NewSurveyRoute
import com.template.feature.fieldsync.SignInRoute
import com.template.feature.fieldsync.SubmissionDetailRoute
import com.template.feature.fieldsync.SurveysRoute
import com.template.feature.fieldsync.auth.SignInScreen
import com.template.feature.fieldsync.common.tabRoute
import com.template.feature.fieldsync.detail.SubmissionDetailScreen
import com.template.feature.fieldsync.guidelines.GuidelinesScreen
import com.template.feature.fieldsync.newsurvey.NewSurveyScreen
import com.template.feature.fieldsync.surveys.SurveysScreen
import com.template.feature.media.CameraRoute
import com.template.feature.media.MediaDetailRoute
import com.template.feature.media.MediaHomeRoute
import com.template.feature.media.camera.CameraScreen
import com.template.feature.media.detail.MediaDetailScreen
import com.template.feature.media.home.MediaHomeScreen
import com.template.feature.settings.OnboardingRoute
import com.template.feature.settings.SettingsRoute
import com.template.feature.settings.SettingsScreen
import com.template.feature.settings.onboarding.OnboardingScreen
import com.template.feature.settings.onboarding.OnboardingViewModel
import com.template.app.theme.AppThemeDefinitions
import com.template.uikit.component.NetworkStatusBanner
import com.template.uikit.component.NetworkStatusKind
import com.template.uikit.component.Text
import com.template.uikit.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.androidx.compose.koinViewModel
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.parameter.parametersOf

/**
 * Shell host: Navigation3 back stack with FieldSync entries.
 * Feature screens receive plain callbacks — navigation types stay in `:app`.
 *
 * Entry decorators are passed EXPLICITLY: NavDisplay's default only installs
 * the saveable-state decorator. Without [rememberViewModelStoreNavEntryDecorator]
 * every `koinViewModel()` below would resolve to the ACTIVITY's ViewModelStore,
 * leaking ViewModels across back-stack entries (the media slice documented the
 * same failure). Entry-scoping (a ViewModelStore per entry) is the Nav3 contract.
 *
 * Navigation callbacks are top-of-stack guarded: a double-tap must not push
 * duplicate entries, and pops only remove the entry they belong to. Tab
 * switches replace the whole stack with the tab root; sign-in replaces the
 * pre-auth root so system-back from Surveys exits instead of returning to
 * the sign-in form.
 */
class MainActivity : ComponentActivity(), KoinComponent {

    companion object {
        /**
         * Debug-only deep link used by the `:app` media E2E journey:
         * launching with this extra (value `true`) starts the back stack at
         * [MediaHomeRoute] instead of SignIn. Ignored in release builds, so
         * the production entry point is unchanged (FieldSync).
         */
        const val EXTRA_START_AT_MEDIA = "com.template.app.START_AT_MEDIA"

        /**
         * Generalized debug-only start target (string extra, see the
         * `START_AT_*` values). Ignored in release builds.
         */
        const val EXTRA_START_AT = "com.template.app.START_AT"
        const val START_AT_MEDIA = "media"
        const val START_AT_SETTINGS = "settings"
        const val START_AT_ONBOARDING = "onboarding"
        const val START_AT_DIAGNOSTICS = "diagnostics"
        const val START_AT_CORE_LAB = "core_lab"

        /**
         * Bound for the synchronous first-frame preferences read in
         * [onCreate]: long enough for a warm DataStore read on slow
         * storage, short enough to stay well clear of ANR territory on a
         * wedged store (falls back to defaults — the flow still delivers
         * the persisted values right after).
         */
        const val INITIAL_PREFS_TIMEOUT_MS = 1_500L
    }

    // App-wide notification queue + platform toast presenter + logger,
    // resolved lazily from the composition root (started by the
    // Application before this activity exists).
    private val notificationCenter: NotificationCenter by inject()
    private val toastPresenter: ToastPresenter by inject()
    private val notificationLogger: Logger by inject()
    private val userPreferences: UserPreferencesPort by inject()
    private val observeNetwork: ObserveNetworkUseCase by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Load persisted theme preferences BEFORE the first frame
        // (bounded): collecting with a defaults initialValue flashed the
        // SYSTEM theme + wrong bar-icon contrast on every cold start for
        // forced LIGHT/DARK users until DataStore's first emission landed.
        val persistedPreferences = try {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(INITIAL_PREFS_TIMEOUT_MS) {
                    userPreferences.preferences.first()
                }
            }
        } catch (t: Exception) {
            // Defensive last line of defense: a store exception must never
            // abort onCreate before the first frame. Fall back to defaults and
            // treat onboardingCompleted as unknown (never force onboarding).
            null
        }
        val startRoute = resolveStartRoute(
            debugBuild = BuildConfig.DEBUG,
            debugTarget = intent?.getStringExtra(EXTRA_START_AT),
            legacyMediaExtra = intent?.getBooleanExtra(EXTRA_START_AT_MEDIA, false) == true,
            onboardingCompleted = persistedPreferences?.onboardingCompleted,
        )
        val initialPreferences = persistedPreferences ?: UserPreferences()
        setContent {
            // Persisted theme preference (Settings) drives the shell theme;
            // SYSTEM follows the platform setting exactly as before.
            val preferences by userPreferences.preferences.collectAsStateWithLifecycle(
                initialValue = initialPreferences,
            )
            val darkTheme = when (preferences.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Composition root resolves the persisted domain vocabulary
            // (ThemeId.name is the registry key) against the design
            // systems registered here; AppThemeDefinitionsTest fails if
            // a ThemeId entry has no registered definition.
            val definition = AppThemeDefinitions.resolve(preferences.themeId.name)
            // enableEdgeToEdge() above follows the *system* night mode;
            // when the user forces LIGHT/DARK the bar icons must follow
            // the resolved theme instead or they turn illegible.
            val view = LocalView.current
            SideEffect {
                if (!view.isInEditMode) {
                    val activity = view.context.findActivity() ?: return@SideEffect
                    val window = activity.window
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !darkTheme
                    controller.isAppearanceLightNavigationBars = !darkTheme
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        window.isNavigationBarContrastEnforced = false
                    }
                }
            }
            Theme(definition = definition, darkTheme = darkTheme) {
                // App-wide notification host (toast/snackbar/dialog queue):
                // sits ABOVE NavDisplay so messages raised by any screen's
                // ViewModel render on the current screen and survive the
                // navigation they may trigger (e.g. saved/deleted toasts).
                NotificationHost(
                    center = notificationCenter,
                    toastPresenter = toastPresenter,
                    logger = notificationLogger,
                ) {
                val networkFlow = remember(observeNetwork) { observeNetwork() }
                val networkState by networkFlow.collectAsStateWithLifecycle(
                    initialValue = null,
                )
                val bannerKind = networkState?.toBannerKind()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (bannerKind != null) Modifier.statusBarsPadding() else Modifier,
                        ),
                ) {
                    if (bannerKind != null) {
                        val showSettingsAction = bannerKind == NetworkStatusKind.OFFLINE ||
                            bannerKind == NetworkStatusKind.NO_INTERNET
                        NetworkStatusBanner(
                            status = bannerKind,
                            message = when (bannerKind) {
                                NetworkStatusKind.OFFLINE ->
                                    stringResource(R.string.network_banner_offline)
                                NetworkStatusKind.NO_INTERNET ->
                                    stringResource(R.string.network_banner_no_internet)
                                else -> stringResource(R.string.network_banner_metered)
                            },
                            actionLabel = if (showSettingsAction) {
                                stringResource(R.string.network_action_settings)
                            } else {
                                null
                            },
                            onAction = if (showSettingsAction) {
                                { observeNetwork.openNetworkSettings() }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("app_network_banner"),
                        )
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val backStack = rememberNavBackStack(startRoute)

                fun push(route: NavKey) {
                    if (backStack.lastOrNull() != route) {
                        backStack.add(route)
                    }
                }

                fun popIfTop(matches: (NavKey?) -> Boolean) {
                    if (backStack.size > 1 && matches(backStack.lastOrNull())) {
                        backStack.removeLastOrNull()
                    }
                }

                fun onScreenBack(matches: (NavKey?) -> Boolean) {
                    popOrFinishRoot(backStack, matches) { this@MainActivity.finish() }
                }

                fun selectTab(index: Int) {
                    val route = tabRoute(index) as NavKey
                    backStack.clear()
                    backStack.add(route)
                }

                fun popToSurveys() {
                    backStack.clear()
                    backStack.add(SurveysRoute)
                }

                fun signOutToSignIn() {
                    backStack.clear()
                    backStack.add(SignInRoute)
                }

                // First run continues to FieldSync sign-in; a replay from
                // Settings returns to the screen that opened it.
                fun finishOnboarding() {
                    if (backStack.size > 1) {
                        popIfTop { it is OnboardingRoute }
                    } else {
                        backStack.clear()
                        backStack.add(SignInRoute)
                    }
                }

                NavDisplay(
                    backStack = backStack,
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    onBack = {
                        // Never pop the root entry here: NavDisplay throws
                        // IllegalArgumentException on an empty back stack
                        // (system Back at root finishes the Activity via the
                        // framework because Nav3's handler is disabled at root).
                        if (backStack.size > 1) backStack.removeLastOrNull()
                    },
                    entryProvider = entryProvider {
                        entry<SignInRoute> {
                            SignInScreen(
                                viewModel = koinViewModel(),
                                onSignedIn = { popToSurveys() },
                            )
                        }
                        entry<SurveysRoute> {
                            SurveysScreen(
                                viewModel = koinViewModel(),
                                onOpenNewSurvey = { push(NewSurveyRoute()) },
                                onOpenDetail = { id ->
                                    push(SubmissionDetailRoute(id))
                                },
                                onSelectTab = { index -> selectTab(index) },
                                onSignedOut = { signOutToSignIn() },
                                onOpenSettings = { push(SettingsRoute) },
                            )
                        }
                        entry<GuidelinesRoute> {
                            GuidelinesScreen(
                                viewModel = koinViewModel(),
                                onSelectTab = { index -> selectTab(index) },
                                onSignedOut = { signOutToSignIn() },
                                onOpenSettings = { push(SettingsRoute) },
                            )
                        }
                        entry<SettingsRoute> {
                            SettingsScreen(
                                viewModel = koinViewModel(),
                                onBack = { onScreenBack { it is SettingsRoute } },
                                onOpenDiagnostics = if (BuildConfig.DEBUG) {
                                    { push(DiagnosticsRoute) }
                                } else {
                                    null
                                },
                                onReplayOnboarding = { push(OnboardingRoute) },
                            )
                        }
                        entry<OnboardingRoute> {
                            OnboardingScreen(
                                viewModel = koinViewModel<OnboardingViewModel>(),
                                onFinished = { finishOnboarding() },
                            )
                        }
                        if (BuildConfig.DEBUG) {
                            entry<DiagnosticsRoute> {
                                DiagnosticsScreen(
                                    viewModel = koinViewModel<DiagnosticsViewModel>(),
                                    onBack = { onScreenBack { it is DiagnosticsRoute } },
                                )
                            }
                            entry<CoreLabRoute> {
                                CoreLabScreen(
                                    viewModel = koinViewModel<CoreLabViewModel>(),
                                    onBack = { onScreenBack { it is CoreLabRoute } },
                                )
                            }
                        }
                        entry<NewSurveyRoute> { route ->
                            NewSurveyScreen(
                                viewModel = koinViewModel(
                                    parameters = { parametersOf(route.surveyId) },
                                ),
                                isEdit = route.surveyId.isNotBlank(),
                                onBack = { onScreenBack { it is NewSurveyRoute } },
                                onSaved = { popToSurveys() },
                                onSelectTab = { index -> selectTab(index) },
                            )
                        }
                        entry<SubmissionDetailRoute> { route ->
                            SubmissionDetailScreen(
                                viewModel = koinViewModel(
                                    parameters = { parametersOf(route.surveyId) },
                                ),
                                onBack = { onScreenBack { it is SubmissionDetailRoute } },
                                onEdit = { id -> push(NewSurveyRoute(id)) },
                                // Stitch wiring: detail search returns to the
                                // Surveys root.
                                onSearch = { popToSurveys() },
                                onSelectTab = { index -> selectTab(index) },
                                onSignedOut = { signOutToSignIn() },
                                onOpenSettings = { push(SettingsRoute) },
                            )
                        }
                        // Media slice (private photo library): registered so
                        // the shell can host it end-to-end. Production entry
                        // stays FieldSync; in debug builds the E2E harness
                        // reaches it via EXTRA_START_AT_MEDIA (see class doc).
                        entry<MediaHomeRoute> {
                            MediaHomeScreen(
                                viewModel = koinViewModel(),
                                onOpenCamera = { push(CameraRoute) },
                                onOpenDetail = { id -> push(MediaDetailRoute(id)) },
                            )
                        }
                        entry<CameraRoute> {
                            CameraScreen(
                                viewModel = koinViewModel(),
                                onCaptured = { mediaId ->
                                    // Guarded like every other navigation:
                                    // only pop when Camera is top, and only
                                    // push detail when that pop happened and
                                    // detail is not already on top (a stale
                                    // effect after rotation/restore must not
                                    // duplicate or mis-parent the entry).
                                    if (backStack.lastOrNull() is CameraRoute) {
                                        backStack.removeLastOrNull()
                                        // Full-route equality (like push()):
                                        // a detail for a DIFFERENT id underneath
                                        // must not swallow this capture.
                                        if (backStack.lastOrNull() != MediaDetailRoute(mediaId)) {
                                            backStack.add(MediaDetailRoute(mediaId))
                                        }
                                    }
                                },
                                onBack = { onScreenBack { it is CameraRoute } },
                            )
                        }
                        entry<MediaDetailRoute> { route ->
                            MediaDetailScreen(
                                viewModel = koinViewModel(
                                    parameters = { parametersOf(route.mediaId) },
                                ),
                                onBack = { onScreenBack { it is MediaDetailRoute } },
                            )
                        }
                    },
                )
                    } // Box
                } // Column
                }
            }
        }
    }
}

/**
 * Maps the domain connectivity snapshot onto the ui-kit banner vocabulary;
 * healthy online states return null (no banner rendered).
 */
private fun NetworkState.toBannerKind(): NetworkStatusKind? = when {
    !isConnected -> NetworkStatusKind.OFFLINE
    !isOnline -> NetworkStatusKind.NO_INTERNET
    isMetered -> NetworkStatusKind.METERED
    else -> null
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Preview(showBackground = true)
@Composable
private fun ShellPreview() {
    Theme { Text("FieldSync shell") }
}
