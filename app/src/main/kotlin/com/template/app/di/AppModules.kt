package com.template.app.di

import android.content.Context
import com.template.core.camera.AndroidCameraController
import com.template.core.files.AppFileStore
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.clipboard.AndroidClipboardPort
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.log.Logger
import com.template.core.foundation.time.Clock
import com.template.core.notifications.AndroidToastPresenter
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.ToastPresenter
import com.template.core.permissions.AndroidPermissionPort
import com.template.core.network.AndroidNetworkPort
import com.template.core.location.AndroidLocationPort
import com.template.core.persistence.camera.CameraPreferencesDataSource
import com.template.core.persistence.media.MediaDatabase
import com.template.core.persistence.settings.UserPreferencesDataSource
import com.template.core.telemetry.BreadcrumbBuffer
import com.template.core.telemetry.InMemoryLogSink
import com.template.core.telemetry.RotatingFileSink
import com.template.core.telemetry.TelemetryLogger
import com.template.app.BuildConfig
import com.template.app.corelab.CoreLabViewModel
import com.template.app.diagnostics.DiagnosticsViewModel
import com.template.core.remote.RemoteConfig
import com.template.core.remote.http.RetrofitFactory
import com.template.core.remote.http.api
import com.template.core.remote.http.withRedirectsDisabled
import com.template.core.remote.http.withoutAuthenticator
import com.template.core.persistence.remote.SessionTokenDataSource
import com.template.data.media.MediaRepositoryImpl
import com.template.data.remote.RefreshingAccessTokenPort
import com.template.data.remote.RemoteFileRepository
import com.template.data.remote.TemplateApi
import com.template.data.remote.TemplateAuthApi
import com.template.data.remote.TemplateUploadApi
import com.template.data.survey.InMemorySession
import com.template.data.survey.InMemorySurveyRepository
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaByIdUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.permission.port.PermissionPort
import com.template.domain.network.port.NetworkPort
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.location.port.LocationPort
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.ImportSurveyPhotoUseCase
import com.template.domain.survey.usecase.DeleteSurveyUseCase
import com.template.domain.survey.usecase.DownloadTemplatesUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSessionUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.ObserveTemplatesDownloadedUseCase
import com.template.domain.survey.usecase.SaveSurveyUseCase
import com.template.domain.survey.usecase.SignInUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import com.template.domain.remote.port.AccessTokenPort
import com.template.domain.remote.port.RemoteFilePort
import com.template.domain.remote.port.SessionTokenStore
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import com.template.domain.settings.port.UserPreferencesPort
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import com.template.feature.fieldsync.auth.SignInViewModel
import com.template.feature.fieldsync.detail.SubmissionDetailViewModel
import com.template.feature.fieldsync.guidelines.GuidelinesViewModel
import com.template.feature.fieldsync.newsurvey.NewSurveyViewModel
import com.template.feature.fieldsync.surveys.SurveysViewModel
import com.template.feature.settings.SettingsViewModel
import com.template.feature.settings.onboarding.OnboardingViewModel
import com.template.feature.media.camera.CameraViewModel
import com.template.feature.media.detail.MediaDetailViewModel
import com.template.feature.media.home.MediaHomeViewModel
import okhttp3.OkHttpClient
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import retrofit2.Retrofit

/**
 * Koin wiring — the composition root (blueprint §1).
 *
 * This is the ONLY place domain ports are bound to concrete implementations.
 * Feature modules and ViewModels receive ports/use cases and never import
 * `:core:*` implementations (except the documented CameraPreview widget).
 */
fun appModule(
    appContext: Context,
    telemetryLogger: TelemetryLogger,
    memorySink: InMemoryLogSink,
    fileSink: RotatingFileSink,
) = module {

    // Shared kernel (:core:foundation) + telemetry (:core:telemetry).
    // The logger is constructed in TemplateApplication BEFORE startKoin so
    // the uncaught-exception trap and early DI failures land in the same
    // scrubbed sinks; the individual sinks are bound for diagnostics.
    single<TelemetryLogger> { telemetryLogger }
    single<Logger> { get<TelemetryLogger>() }
    single<InMemoryLogSink> { memorySink }
    single<RotatingFileSink> { fileSink }
    single<BreadcrumbBuffer> { telemetryLogger.breadcrumbs }
    single<Clock> { Clock.SYSTEM }
    single<DispatcherProvider> { DispatcherProvider.Default }

    // Notifications (:core:notifications): one app-wide queue (toasts via
    // the platform Toast presenter, snackbars/dialogs rendered by
    // NotificationHost in MainActivity). Singleton so pending items
    // survive navigation/rotation with their screens.
    single<ToastPresenter> { AndroidToastPresenter() }
    single<NotificationCenter> { DefaultNotificationCenter(get()) }

    // Clipboard (:core:clipboard): platform ClipboardManager behind the
    // foundation port; ViewModels inject ClipboardPort, never a Context.
    single<ClipboardPort> { AndroidClipboardPort(appContext) }

    // Permissions (:core:permissions)
    // Eager: it must see the first Activity to tell "denied forever" from "ask again".
    single<PermissionPort>(createdAtStart = true) { AndroidPermissionPort(appContext, get()) }

    // Network + foreground GPS (:core:network / :core:location): platform
    // ConnectivityManager/LocationManager behind domain ports; ViewModels
    // inject the ports/use cases, never a Context.
    single<NetworkPort> { AndroidNetworkPort(appContext, get(), get()) }
    single<LocationPort> {
        AndroidLocationPort(context = appContext, dispatchers = get(), logger = get())
    }

    // Remote HTTP (:core:remote + :data/remote): one OkHttpClient/Retrofit
    // pair per process. Base URL comes from BuildConfig (env/Gradle property
    // in app/build.gradle.kts); request logging is debug-only and redacted.
    // Bearer auth (generate-on-401 model): the access token is generated
    // ONLY by a refresh round-trip after a 401 (single-flight, in
    // :core:remote's authenticator), persisted locally via
    // SessionTokenStore, and then attached to every request by
    // AuthInterceptor from that local store. `accessToken()` itself is a
    // pure local read and never touches the network. The refresh call
    // runs on a no-authenticator view of the shared client so a rejected
    // refresh surfaces instead of recursing. A future sign-in flow writes
    // the initial tokens through the same store.
    single<SessionTokenStore> { SessionTokenDataSource(appContext, get()) }
    single<AccessTokenPort> {
        RefreshingAccessTokenPort(store = get(), authApi = { get() }, logger = get())
    }
    single<TemplateAuthApi> {
        RetrofitFactory.create(
            config = get(),
            client = get<OkHttpClient>().withoutAuthenticator(),
        ).api()
    }
    single<RemoteConfig> {
        RemoteConfig(
            baseUrl = BuildConfig.API_BASE_URL,
            logRequests = BuildConfig.DEBUG,
            // Comma-separated pins from TEMPLATE_CERT_PINS / -PapiCertPins
            // (empty = system trust only; gated releases require them).
            certificatePins = BuildConfig.CERTIFICATE_PINS
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() },
        )
    }
    single<OkHttpClient> {
        RetrofitFactory.createOkHttpClient(config = get(), networkPort = get(), tokenPort = get(), logger = get())
    }
    single<Retrofit> { RetrofitFactory.create(config = get(), client = get()) }
    single<TemplateApi> { get<Retrofit>().api() }
    // Uploads run on a no-redirect view of the shared client (same connection
    // pool, interceptors and authenticator): a 3xx must surface as a typed
    // failure, not be followed — 301/302/303 convert the POST to a GET
    // follow-up without consulting body one-shot.
    single<TemplateUploadApi> {
        RetrofitFactory.create(
            config = get(),
            client = get<OkHttpClient>().withRedirectsDisabled(),
        ).api()
    }
    single<RemoteFilePort> { RemoteFileRepository(api = get(), uploadApi = get(), fileStore = get()) }

    // Private file store (:core:files)
    single<FileStorePort> { AppFileStore(appContext, get(), get(), get()) }

    // Persistence (:core:persistence): Room + DataStore camera/user prefs
    single<MediaDatabase> { MediaDatabase.create(appContext, logger = get()) }
    single { get<MediaDatabase>().mediaDao() }
    single<CameraPreferencesPort> { CameraPreferencesDataSource(appContext, get()) }
    single<UserPreferencesPort> { UserPreferencesDataSource(appContext, get()) }

    // Camera (:core:camera): controller is a singleton (one bound camera);
    // the port view is what use cases/ViewModels depend on.
    single<AndroidCameraController> { AndroidCameraController(appContext, get(), get(), get()) }
    single<CameraPort> { get<AndroidCameraController>() }

    // Repository (:data): orchestrates private files + Room rows.
    single<MediaRepositoryPort> {
        MediaRepositoryImpl(
            dao = get(),
            fileStore = get(),
            dispatchers = get(),
            clock = get(),
            logger = get(),
            databaseWasRecreated = { get<MediaDatabase>().recreatedAfterCorruption },
            rememberDatabaseLoss = { get<MediaDatabase>().rememberDatabaseLoss() },
        )
    }

    // Use cases (:domain)
    single { EnsureCameraPermissionUseCase(get()) }
    single { CheckPermissionUseCase(get()) }
    single { RecordPermissionOutcomeUseCase(get()) }
    single { ObserveNetworkUseCase(get()) }
    single { GetCurrentLocationUseCase(get()) }
    single { ObserveLocationUpdatesUseCase(get()) }
    single { CapturePhotoUseCase(get(), get(), get(), get(), get()) }
    single { UpdateCameraConfigUseCase(get(), get(), get()) }
    single { ImportPickedImageUseCase(get(), get()) }
    single { ObserveMediaLibraryUseCase(get()) }
    single { ObserveMediaByIdUseCase(get()) }
    single { DeleteMediaUseCase(get()) }
    single { ObserveUserPreferencesUseCase(get()) }
    single { SetThemeModeUseCase(get()) }
    single { SetThemeIdUseCase(get()) }
    single { SetOnboardingCompletedUseCase(get()) }

    // FieldSync (:data in-memory MVP slice behind domain ports)
    single<SurveyRepositoryPort> { InMemorySurveyRepository() }
    single<SessionPort> { InMemorySession() }
    single { ObserveSurveysUseCase(get()) }
    single { ObserveSurveyByIdUseCase(get()) }
    single { SaveSurveyUseCase(get()) }
    single { DeleteSurveyUseCase(get()) }
    single { DownloadTemplatesUseCase(get()) }
    single { ObserveTemplatesDownloadedUseCase(get()) }
    single { ObserveSessionUseCase(get()) }
    single { SignInUseCase(get()) }
    single { ObserveSessionEmailUseCase(get()) }
    single { SignOutUseCase(get()) }
    single { SyncAllPendingUseCase(get()) }
    single { ClearAllSurveysUseCase(get()) }
    single { ImportSurveyPhotoUseCase(get()) }
    single { DeleteSurveyPhotoUseCase(get()) }

    // Feature ViewModels (:feature:fieldsync)
    viewModel { SignInViewModel(get(), get(), get(), get(), get()) }
    viewModel {
        SurveysViewModel(
            observeSurveys = get(),
            observeTemplatesDownloaded = get(),
            downloadTemplates = get(),
            observeSessionEmail = get(),
            syncAllPending = get(),
            clearAllSurveys = get(),
            signOut = get(),
            deleteSurveyPhoto = get(),
            notifier = get(),
            observeNetwork = get(),
        )
    }
    viewModel {
        GuidelinesViewModel(
            observeSurveys = get(),
            observeSessionEmail = get(),
            syncAllPending = get(),
            clearAllSurveys = get(),
            signOut = get(),
            deleteSurveyPhoto = get(),
            notifier = get(),
            observeNetwork = get(),
        )
    }
    viewModel {
        (surveyId: String) ->
        SubmissionDetailViewModel(
            surveyId = surveyId,
            observeSurveyById = get(),
            deleteSurvey = get(),
            observeSurveys = get(),
            observeSessionEmail = get(),
            syncAllPending = get(),
            clearAllSurveys = get(),
            signOut = get(),
            deleteSurveyPhoto = get(),
            notifier = get(),
            clipboard = get(),
            observeNetwork = get(),
        )
    }
    viewModel {
        (surveyId: String) ->
        NewSurveyViewModel(
            surveyId = surveyId,
            observeSurveyById = get(),
            saveSurvey = get(),
            importSurveyPhoto = get(),
            deleteSurveyPhoto = get(),
            notifier = get(),
            checkPermission = get(),
            recordPermissionOutcome = get(),
            getCurrentLocation = get(),
            observeLocationUpdates = get(),
        )
    }

    // Feature ViewModels (:feature:media)
    viewModel { MediaHomeViewModel(get(), get(), get()) }
    viewModel {
        CameraViewModel(
            ensurePermission = get(),
            capturePhoto = get(),
            updateCameraConfig = get(),
            cameraPreferences = get(),
            cameraPort = get(),
            cameraControllerProvider = { get<AndroidCameraController>() },
            notifier = get(),
        )
    }
    viewModel { (mediaId: String) -> MediaDetailViewModel(mediaId, get(), get(), get()) }

    // Feature ViewModels (:feature:settings)
    viewModel { SettingsViewModel(get(), get(), get()) }
    viewModel { OnboardingViewModel(setOnboardingCompleted = get(), notifier = get()) }

    // Debug-only diagnostics screen (registered as a route only in debug builds)
    viewModel {
        DiagnosticsViewModel(
            observeNetwork = get(),
            observeMediaLibrary = get(),
            remoteFiles = get(),
            fileStore = get(),
            memorySink = get(),
            clipboard = get(),
            notifier = get(),
        )
    }

    // Debug-only Core Lab probe screen (registered as a route only in debug builds)
    viewModel {
        CoreLabViewModel(
            observeNetwork = get(),
            getCurrentLocation = get(),
            observeLocationUpdates = get(),
            checkPermission = get(),
            recordPermissionOutcome = get(),
            clipboard = get(),
            notifier = get(),
        )
    }
}
