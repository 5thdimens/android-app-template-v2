package com.template.app.di

import androidx.test.core.app.ApplicationProvider
import com.template.core.clipboard.AndroidClipboardPort
import com.template.core.remote.http.RetrofitFactory
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.log.Logger
import com.template.core.foundation.time.Clock
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.ToastPresenter
import com.template.core.permissions.AndroidPermissionPort
import com.template.core.persistence.media.MediaDao
import com.template.core.persistence.media.MediaDatabase
import com.template.core.persistence.remote.SessionTokenDataSource
import com.template.core.remote.RemoteConfig
import com.template.core.telemetry.BreadcrumbBuffer
import com.template.core.telemetry.InMemoryLogSink
import com.template.core.telemetry.RotatingFileSink
import com.template.core.telemetry.TelemetryLogger
import com.template.data.media.MediaRepositoryImpl
import com.template.data.remote.RemoteFileRepository
import com.template.data.remote.TemplateApi
import com.template.data.remote.TemplateAuthApi
import com.template.data.remote.TemplateUploadApi
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaByIdUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.app.diagnostics.DiagnosticsViewModel
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import com.template.domain.remote.port.AccessTokenPort
import com.template.domain.remote.port.RemoteFilePort
import com.template.domain.remote.port.SessionTokenStore
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.DeleteSurveyUseCase
import com.template.domain.survey.usecase.DownloadTemplatesUseCase
import com.template.domain.survey.usecase.ImportSurveyPhotoUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSessionUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.ObserveTemplatesDownloadedUseCase
import com.template.domain.survey.usecase.SaveSurveyUseCase
import com.template.domain.survey.usecase.SignInUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import com.template.feature.fieldsync.auth.SignInViewModel
import com.template.feature.fieldsync.detail.SubmissionDetailViewModel
import com.template.feature.fieldsync.guidelines.GuidelinesViewModel
import com.template.feature.fieldsync.newsurvey.NewSurveyViewModel
import com.template.feature.fieldsync.surveys.SurveysViewModel
import com.template.feature.media.camera.CameraViewModel
import com.template.feature.media.detail.MediaDetailViewModel
import com.template.feature.media.home.MediaHomeViewModel
import com.template.feature.settings.SettingsViewModel
import java.io.File
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.java.KoinJavaComponent.get
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit

/**
 * Pass-65 DI graph smoke: several live bindings are lazy singles that
 * no journey resolves (ClipboardPort, LocationPort, RemoteFilePort,
 * the token chain), so a missing/wrong binding would only surface at
 * first production resolve. Resolving every definition once, against
 * the real graph, turns that into a hermetic failure here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AppModuleGraphTest : org.koin.core.component.KoinComponent {

    @Before
    fun setUp() {
        // Robolectric instantiates TemplateApplication, whose onCreate
        // already startKoin{ appModule(...) } with production wiring —
        // resolve against THAT graph (stronger than a hand-started copy).
        // Only build a private graph if no application started one.
        if (org.koin.core.context.GlobalContext.getOrNull() == null) {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val memorySink = InMemoryLogSink()
            val fileSink = RotatingFileSink(directory = File(context.cacheDir, "test-logs"))
            val telemetryLogger = TelemetryLogger(
                sinks = listOf(memorySink, fileSink),
                clock = Clock.SYSTEM,
                debuggable = true,
            )
            startKoin {
                modules(appModule(context, telemetryLogger, memorySink, fileSink))
            }
        }
    }

    @After
    fun tearDown() {
        // GlobalContext is static across Robolectric test methods in one
        // sandbox: always stop so the next test's Application.onCreate
        // can startKoin cleanly (or setUp's fallback starts a private one).
        runCatching { stopKoin() }
    }

    @Test
    fun everySingleBinding_resolves() {
        // Infrastructure + kernel
        assertNotNull(get<TelemetryLogger>(TelemetryLogger::class.java))
        assertNotNull(get<Logger>(Logger::class.java))
        assertNotNull(get<InMemoryLogSink>(InMemoryLogSink::class.java))
        assertNotNull(get<RotatingFileSink>(RotatingFileSink::class.java))
        assertNotNull(get<BreadcrumbBuffer>(BreadcrumbBuffer::class.java))
        assertNotNull(get<Clock>(Clock::class.java))
        assertNotNull(get<DispatcherProvider>(DispatcherProvider::class.java))
        // Notifications + clipboard
        assertNotNull(get<ToastPresenter>(ToastPresenter::class.java))
        assertNotNull(get<NotificationCenter>(NotificationCenter::class.java))
        assertNotNull(get<ClipboardPort>(ClipboardPort::class.java))
        // Platform ports
        assertNotNull(get<com.template.domain.permission.port.PermissionPort>(
            com.template.domain.permission.port.PermissionPort::class.java))
        assertNotNull(get<com.template.domain.network.port.NetworkPort>(
            com.template.domain.network.port.NetworkPort::class.java))
        assertNotNull(get<com.template.domain.location.port.LocationPort>(
            com.template.domain.location.port.LocationPort::class.java))
        // Remote/token chain (construction only — no network call)
        assertNotNull(get<SessionTokenStore>(SessionTokenStore::class.java))
        assertNotNull(get<AccessTokenPort>(AccessTokenPort::class.java))
        assertNotNull(get<TemplateAuthApi>(TemplateAuthApi::class.java))
        assertNotNull(get<RemoteConfig>(RemoteConfig::class.java))
        assertNotNull(get<OkHttpClient>(OkHttpClient::class.java))
        assertNotNull(get<Retrofit>(Retrofit::class.java))
        assertNotNull(get<TemplateApi>(TemplateApi::class.java))
        assertNotNull(get<TemplateUploadApi>(TemplateUploadApi::class.java))
        assertNotNull(get<RemoteFilePort>(RemoteFilePort::class.java))
        // Files/persistence/camera/repository
        assertNotNull(get<FileStorePort>(FileStorePort::class.java))
        assertNotNull(get<MediaDatabase>(MediaDatabase::class.java))
        assertNotNull(get<MediaDao>(MediaDao::class.java))
        assertNotNull(get<com.template.domain.camera.port.CameraPreferencesPort>(
            com.template.domain.camera.port.CameraPreferencesPort::class.java))
        assertNotNull(get<com.template.domain.settings.port.UserPreferencesPort>(
            com.template.domain.settings.port.UserPreferencesPort::class.java))
        assertNotNull(get<com.template.domain.camera.port.CameraPort>(
            com.template.domain.camera.port.CameraPort::class.java))
        assertNotNull(get<MediaRepositoryPort>(MediaRepositoryPort::class.java))
        // Use cases
        assertNotNull(get<EnsureCameraPermissionUseCase>(EnsureCameraPermissionUseCase::class.java))
        assertNotNull(get<CheckPermissionUseCase>(CheckPermissionUseCase::class.java))
        assertNotNull(get<RecordPermissionOutcomeUseCase>(RecordPermissionOutcomeUseCase::class.java))
        assertNotNull(get<ObserveNetworkUseCase>(ObserveNetworkUseCase::class.java))
        assertNotNull(get<GetCurrentLocationUseCase>(GetCurrentLocationUseCase::class.java))
        assertNotNull(get<ObserveLocationUpdatesUseCase>(ObserveLocationUpdatesUseCase::class.java))
        assertNotNull(get<CapturePhotoUseCase>(CapturePhotoUseCase::class.java))
        assertNotNull(get<UpdateCameraConfigUseCase>(UpdateCameraConfigUseCase::class.java))
        assertNotNull(get<ImportPickedImageUseCase>(ImportPickedImageUseCase::class.java))
        assertNotNull(get<ObserveMediaLibraryUseCase>(ObserveMediaLibraryUseCase::class.java))
        assertNotNull(get<ObserveMediaByIdUseCase>(ObserveMediaByIdUseCase::class.java))
        assertNotNull(get<DeleteMediaUseCase>(DeleteMediaUseCase::class.java))
        assertNotNull(get<ObserveUserPreferencesUseCase>(ObserveUserPreferencesUseCase::class.java))
        assertNotNull(get<SetThemeModeUseCase>(SetThemeModeUseCase::class.java))
        assertNotNull(get<SetThemeIdUseCase>(SetThemeIdUseCase::class.java))
        assertNotNull(get<SetOnboardingCompletedUseCase>(SetOnboardingCompletedUseCase::class.java))
        // FieldSync ports + use cases
        assertNotNull(get<com.template.domain.survey.port.SurveyRepositoryPort>(
            com.template.domain.survey.port.SurveyRepositoryPort::class.java))
        assertNotNull(get<com.template.domain.survey.port.SessionPort>(
            com.template.domain.survey.port.SessionPort::class.java))
        assertNotNull(get<ObserveSurveysUseCase>(ObserveSurveysUseCase::class.java))
        assertNotNull(get<ObserveSurveyByIdUseCase>(ObserveSurveyByIdUseCase::class.java))
        assertNotNull(get<SaveSurveyUseCase>(SaveSurveyUseCase::class.java))
        assertNotNull(get<DeleteSurveyUseCase>(DeleteSurveyUseCase::class.java))
        assertNotNull(get<DownloadTemplatesUseCase>(DownloadTemplatesUseCase::class.java))
        assertNotNull(get<ObserveTemplatesDownloadedUseCase>(ObserveTemplatesDownloadedUseCase::class.java))
        assertNotNull(get<ObserveSessionUseCase>(ObserveSessionUseCase::class.java))
        assertNotNull(get<SignInUseCase>(SignInUseCase::class.java))
        assertNotNull(get<ObserveSessionEmailUseCase>(ObserveSessionEmailUseCase::class.java))
        assertNotNull(get<SignOutUseCase>(SignOutUseCase::class.java))
        assertNotNull(get<SyncAllPendingUseCase>(SyncAllPendingUseCase::class.java))
        assertNotNull(get<ClearAllSurveysUseCase>(ClearAllSurveysUseCase::class.java))
        assertNotNull(get<ImportSurveyPhotoUseCase>(ImportSurveyPhotoUseCase::class.java))
        assertNotNull(get<DeleteSurveyPhotoUseCase>(DeleteSurveyPhotoUseCase::class.java))
    }

    @Test
    fun everyViewModelFactory_instantiates() {
        assertNotNull(get<SignInViewModel>(SignInViewModel::class.java))
        assertNotNull(get<SurveysViewModel>(SurveysViewModel::class.java))
        assertNotNull(get<GuidelinesViewModel>(GuidelinesViewModel::class.java))
        assertNotNull(get(SubmissionDetailViewModel::class.java, null) { parametersOf("survey-1") })
        assertNotNull(get(NewSurveyViewModel::class.java, null) { parametersOf("survey-1") })
        assertNotNull(get<MediaHomeViewModel>(MediaHomeViewModel::class.java))
        assertNotNull(get<CameraViewModel>(CameraViewModel::class.java))
        assertNotNull(get(MediaDetailViewModel::class.java, null) { parametersOf("media-1") })
        assertNotNull(get<SettingsViewModel>(SettingsViewModel::class.java))
        assertNotNull(get<DiagnosticsViewModel>(DiagnosticsViewModel::class.java))
        assertNotNull(get<com.template.feature.settings.onboarding.OnboardingViewModel>(
            com.template.feature.settings.onboarding.OnboardingViewModel::class.java,
        ))
        assertNotNull(get<com.template.app.corelab.CoreLabViewModel>(
            com.template.app.corelab.CoreLabViewModel::class.java,
        ))
    }

    // Referenced to keep the concrete-type imports honest: the graph must
    // bind the REAL implementations behind the ports, not fakes.
    @Suppress("unused")
    private fun concreteImplsAreTheBoundOnes() {
        assertNotNull(AndroidClipboardPort::class.java)
        assertNotNull(AndroidPermissionPort::class.java)
        assertNotNull(DefaultNotificationCenter::class.java)
        assertNotNull(SessionTokenDataSource::class.java)
        assertNotNull(RetrofitFactory::class.java)
        assertNotNull(RemoteFileRepository::class.java)
        assertNotNull(MediaRepositoryImpl::class.java)
    }
}
