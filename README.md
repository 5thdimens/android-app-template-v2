# Android App Template V2

Production-grade Jetpack Compose template implementing the modular
architecture in [`jetpack_compose_architecture.md`](jetpack_compose_architecture.md):
strict module DAG, ports & adapters, UDF feature ViewModels, typed errors
everywhere. The included vertical slice is a **private-by-design photo
library**: in-app CameraX capture + system Photo Picker import, with every
file confined to app-private internal storage (never MediaStore, never
external storage, no `FileProvider`, backup fully excluded).

`AUDIT.md` is the running record of deep-audit passes (privacy,
concurrency, lifecycle, component behavior, and release hardening).

## Modules

| Module | Role |
| --- | --- |
| `:core:foundation` | Pure-JVM shared kernel: `Result`, `AppError`, `Logger`, `Clock`, dispatchers |
| `:domain` | Pure-JVM business logic: entities, ports, use cases |
| `:ui-kit` | Design system: full theme tokens + the complete opinionated Material3 wrapper catalog (`Button`, `Text`, `Scaffold`, … — the ONLY component library `:app`/features may use); pattern components (shimmer skeletons, `Avatar`/`RatingBar`/`MetricTile`/`Stepper`, pagination footers, `ExpandableText`, zoomable image, vertical pager, date-range picker, adaptive navigation suite); display models only |
| `:feature:media` | Photo UI (home / camera / detail) + ViewModels (Navigation3) |
| `:feature:fieldsync` | FieldSync pages (sign-in / surveys / new survey / detail / guidelines) on `:ui-kit` only; the current `:app` entry (in-memory data slice behind domain ports) |
| `:feature:settings` | Settings page (persisted theme mode, onboarding flag) on `:ui-kit`; reached from the alerts sheet |
| `:data` | Repository: Room rows + private files, kept consistent |
| `:core:permissions` | Android runtime-permission status port |
| `:core:files` | Private file store (`filesDir/media`, `filesDir/survey`, `filesDir/tmp`) |
| `:core:persistence` | Room DB + DataStore (camera prefs + generic user preferences: theme mode, onboarding) |
| `:core:telemetry` | Concrete `Logger`: PII scrubber, breadcrumb ring buffer, console + bounded in-memory + rotating-file sinks (`filesDir/logs`); throwables recorded as class names only |
| `:core:camera` | CameraX controller + Compose `CameraPreview` widget |
| `:core:notifications` | App-wide toast/snackbar/dialog queue (`NotificationCenter`, `UiText` copy model, platform-Toast presenter); rendered by `:app`'s `NotificationHost` above NavDisplay |
| `:core:clipboard` | Platform clipboard behind the foundation `ClipboardPort` (copy/get/has/clear plain text, never throws) |
| `:core:network` | Connectivity observation (`ConnectivityManager` default-network callbacks) behind the domain `NetworkPort` — online/validated/metered/transport as a `Flow`; consumed by `:core:remote`, sends nothing itself |
| `:core:remote` | HTTP client layer (Retrofit + OkHttp, kotlinx-serialization): offline fail-fast, bearer auth + single-flight 401 refresh, redacted logging, typed `AppError.Network` mapping, upload/download stream helpers — the template's only `INTERNET` holder |
| `:core:location` | Foreground GPS/location (`LocationManager`, platform only — no Play Services) behind the domain `LocationPort`: one-shot fix, update stream, last-known, typed `AppResult` failures |
| `:app` | Composition root (Koin), Navigation3 host, release signing/R8 |

Dependency rules are enforced mechanically:

```sh
./gradlew verifyModuleDag   # parses every build file, fails on DAG violations
./gradlew verifyUiKitOnly   # fails if :app/:feature main sources import Material3/icons directly
./gradlew verifyDesignTokens # fails on raw hex/dp/Palette/MaterialTheme outside the design tokens
```

All components come from `:ui-kit`'s wrappers (exposed to consumers
via `api` dependencies); `:app` and `:feature:*` declare no Compose
Material3/icon dependencies of their own. Foundation layout/modifier APIs
and `:core:camera`'s `CameraPreview` are the documented exceptions.

## Notifications

Inject `NotificationCenter` (bound as a Koin singleton in `:app`) into a
ViewModel and raise any user notification from anywhere — the app-wide
`NotificationHost` in `MainActivity` renders it on the current screen, so
messages survive navigation (e.g. a saved-toast after popping back):

```kotlin
// Fire-and-forget toast (platform android.widget.Toast, plain text)
notifier.toast(UiText.Res(R.string.fs_saved_toast), severity = NotificationSeverity.SUCCESS)

// Snackbar with a configurable action + callback, or suspend for the outcome
notifier.snackbar(error.toSurveyUiText(), severity = NotificationSeverity.ERROR)
val undoTapped = notifier.showSnackbar(
    UiText.Res(R.string.deleted),
    action = SnackbarAction(UiText.Res(R.string.undo)) { viewModelScope.launch { undo() } },
)

// Dialogs: suspending confirm, or fully configurable action buttons
val confirmed = notifier.confirmDialog(
    title = UiText.Res(R.string.delete_title),
    message = UiText.Res(R.string.delete_message, surveyName),
    confirmLabel = UiText.Res(R.string.delete),
    dismissLabel = UiText.Res(R.string.cancel),
    destructive = true,
)
val tapped = notifier.showDialog(title, message, actions = listOf(
    PendingDialogAction(id = "retry", label = UiText.Res(R.string.retry_menu),
        role = DialogActionRole.CONFIRM, onClick = { retry() }),
    PendingDialogAction(id = "later", label = UiText.Res(R.string.later)),
))
```

Every notification carries a `severity` variant
(`NotificationSeverity.DEFAULT` — the plain stock look and the default —
plus `INFO`, `SUCCESS`, `WARNING`, `ERROR`). Snackbars tint their
container and show a glyph per variant; dialogs show the matching glyph
and tint, with `ERROR` (or a destructive primary action) rendering the
confirm button destructive-red. Toasts are plain platform text, so for
them the variant is metadata only.

Copy travels as `UiText.Res(@StringRes id, args)` / `PluralRes` / `Raw` —
features map their `AppError.userFacingKey`s to resources and enqueue;
`:domain`/`:data` never touch Android strings. Queues are FIFO per kind
(one snackbar/dialog at a time), bounded, thread-safe and non-blocking;
suspend APIs always complete (dismiss/cancel/drop) so callers never park
forever, and action callbacks fire exactly once. Composables that must
raise notifications outside a ViewModel (e.g. the camera permission
rationale, whose launcher lives in the screen) can read
`LocalNotificationCenter.current` instead.

## Network & GPS

Inject the domain ports/use cases — ViewModels never see a `Context`,
`ConnectivityManager`, or `LocationManager`:

```kotlin
// Connectivity: react to offline / captive-portal / metered states.
observeNetwork().collect { state ->
    // state.isOnline (connected + validated), state.isMetered, state.transport
}

// One-shot GPS fix (typed failures: permission denied, provider off, timeout).
// Each feature maps AppError -> UiText its own way (media: error.toUiText(),
// fieldsync: error.toSurveyUiText()); both map the location_* keys above.
when (val result = getCurrentLocation(LocationRequest.HIGH_ACCURACY)) {
    is Result.Success -> fixToForm(result.value) // latitude/longitude/accuracy…
    is Result.Failure -> notifier.snackbar(result.error.toSurveyUiText(), NotificationSeverity.ERROR)
}

// Live updates: collecting starts OS updates, cancelling stops them.
observeLocationUpdates(LocationRequest.BALANCED).collect { … }
```

Notes: an app cannot toggle Wi-Fi/data/GPS radios (Android 10+) — the
ports offer system-Settings deep-links (`openNetworkSettings()` /
`openLocationSettings()`) instead. Location permission *status* flows
through `PermissionPort` (`AppPermission.LOCATION_FINE`/`LOCATION_COARSE`);
the system dialog + rationale stay in feature UI (like Camera). UI
widgets: `NetworkStatusBanner` (hidden while online) and
`LocationStatusCard` in `:ui-kit`, fed by display models mapped from the
domain states. GPS is foreground-only and never persisted or transmitted
by `:core:location`.

Wired surfaces: the app shell renders `NetworkStatusBanner` for
offline / no-internet / metered states (with a Settings action); FieldSync's
"Transmit Pending Queue" blocks offline and asks confirmation on metered
connections. New Survey's GPS section embeds `LocationStatusCard`:
"Use current location" requests permission only after an in-app rationale,
handles deny/retry/permanent-denial, provider-off and Settings-return
states, and autofills the editable GPS field with the current fix.
Submission Detail's Copy action writes a plain-text survey summary through
`ClipboardPort` (no URIs/intents, success/failure snackbar). Debug builds
add Settings → Diagnostics (never registered in release): it shows recent
PII-scrubbed in-memory telemetry with Copy/Clear, and runs an explicit
remote upload/download round-trip through the production ports.

## Remote API & file transfer

Inject the domain `RemoteFilePort` (bound in `:app` to `:data`'s
`RemoteFileRepository` over the `:core:remote` Retrofit client) — features
never see Retrofit/OkHttp types:

```kotlin
// Upload a private-store file (multipart, extra scalar fields, progress).
when (val result = remoteFiles.upload(
    ref = stored.ref, mimeType = stored.mimeType, sizeBytes = stored.sizeBytes,
    fields = mapOf("owner" to "field-7"),
) { sent, total -> /* progress UI */ }) {
    is Result.Success -> result.value.downloadUrl // server-side copy
    is Result.Failure -> notifier.snackbar(remoteErrorText(result.error))
}

// Download into private temp storage (size-capped, SHA-256'd, partial temp
// deleted on failure/cancel); promote/register when the bytes check out.
// Reuse the originating download cap at promotion (the boundary is inclusive).
val downloadCap = RemoteFilePort.DEFAULT_MAX_BYTES
when (val result = remoteFiles.download(url, maxBytes = downloadCap)
    { received, total -> /* progress UI */ }) {
    is Result.Success -> store.promoteTempBlob(
        result.value.ref,
        "application/pdf",
        maxBytes = downloadCap,
    )
    is Result.Failure -> { /* AppError.Network: offline / HTTP status / IO */ }
}
```

`StoredBlob` does not retain the originating cap, so callers must thread the
same save/download `maxBytes` into promotion and must not mutate the writable
temp ref while promotion is running. A legacy `FileStorePort` that
only implements two-arg promotion accepts the standard default cap through the
compatibility default but returns `ERR_FILE_CAP_UNSUPPORTED` for a custom cap
until it implements the cap-aware overload.

Client behaviour (`:core:remote`): requests fail fast with
`ERR_NETWORK_OFFLINE` when `NetworkPort` reports no validated internet;
the stored bearer token from `AccessTokenPort` is attached when present.
Tokens follow a generate-on-401 model: `accessToken()` is a pure local
read from `SessionTokenStore` (`:core:persistence`, private DataStore —
never network), and a new token is generated *only* after a 401, when
the single-flight authenticator calls `refreshAccessToken()`:
`RefreshingAccessTokenPort` (`:data`) exchanges the stored refresh token
via `TemplateAuthApi` (bound to a no-authenticator client), persists the
generated token locally, and only then returns it — so the replay and
every later request apply the stored token. Replace the `auth/refresh`
path/DTOs with the real backend contract; a sign-in flow writes the
initial tokens through the same store. A 401 triggers one single-flight
refresh and one replay (one-shot streaming uploads are never replayed —
their 401 still refreshes the stored token, so retrying with a fresh stream
succeeds); optional debug logging
prints one redacted line per call (method/path/status/time only — never
headers or bodies). All failures map to `AppError.Network`
(`httpStatus`, path-only `endpoint`, `isRetryable` for 408/429/5xx and
transport errors; server error `code`s arrive in `metadata["server_code"]`).
The base URL comes from `BuildConfig.API_BASE_URL`
(`TEMPLATE_API_BASE_URL` env or `-PapiBaseUrl=…`, defaulting to an
`example.invalid` placeholder); certificate pins are `RemoteConfig`
values. Nothing transmits unless a caller explicitly invokes the port —
the private media/survey stores never upload implicitly.

## Build & test

Requires JDK 21 (Robolectric's SDK 37 runtime needs Java 21; the
pure-JVM modules auto-provision a toolchain). Most former instrumented
suites now run host-side under Robolectric as part of the JVM suites
(first run downloads the SDK 37 `android-all` jar into
`~/.m2/repository/org/robolectric`, ~1.1 GB cached; CI caches it).
Only suites whose assertions *are* real-framework behaviour stay
instrumented: the `:ui-kit` dialog screenshot parity tests
(full-screen UiAutomator capture) and the `:app` E2E journeys.

**Test technology policy (standing rule):** every test that touches
the Android framework runs under **Robolectric** (host JVM, the
default — see the migrated suites) or, where the assertion is
real-framework behaviour only a device can provide (window
screenshots, CameraX capture, full-app journeys), on device through
the **UiAutomation/UiAutomator** harness. New plain instrumented
tests without that harness justification are not added. Pure-Kotlin
logic suites with no Android framework types (domain rules,
`Result`/scrubber-style logic in `:domain`/`:core:foundation` JVM
tests) stay plain JUnit — a Robolectric runner there would be a
no-op sandbox with real cost. The excluded FieldSync demo's suites
are the one legacy exception (demo scope, untouched by policy).

```sh
./gradlew testDebugUnitTest :domain:test :core:foundation:test   # JVM + Robolectric suites
./gradlew lintDebug assembleDebug                                # lint (abortOnError) + debug APK
./gradlew :ui-kit:connectedDebugAndroidTest                  \
          :feature:fieldsync:connectedDebugAndroidTest       \
          :app:connectedDebugAndroidTest                     # on an attached device
```

Connected-test preconditions for `:app` (the E2E journeys use the real app,
Room and CameraX): device awake/unlocked, then

```sh
./gradlew :app:installDebug   # package must exist first: pm clear/grant
                              # on a missing package fail silently, and
                              # AGP uninstalls :app after connected runs
adb shell pm clear com.template.app
adb shell pm grant com.template.app android.permission.CAMERA
adb shell svc power stayon true   # recommended on this class of device
adb shell settings put system time_12_24 24   # demo journey expects 24h times
```

The media journey also grants CAMERA and drains the notification queue
in its own `@Before`, so it stays green in full-suite runs (AGP
reinstalls wipe manual grants; the process-lifetime notification queue
would otherwise render a previous test's snackbar over Capture).
`LocationE2ETest` needs a fresh install (location not yet granted) and an
emulator GPS feed, for example a host loop running
`adb emu geo fix -122.6784 45.5152` while the test runs.
`CoreLabE2ETest` follows the same GPS feed and needs location not yet granted
(`pm clear`, or revoke both `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION`)
so the permission request path runs. Core Lab now requests FINE+COARSE together
like Android 12+ requires. `OnboardingE2ETest` sets its own
onboarding flag per test. On a fresh install the app opens onboarding before
FieldSync sign-in.
`CameraJourneyE2ETest` also needs a fresh install to exercise the real
system camera-permission dialog, and expects the rear-only emulator camera
for the unavailable-lens recovery check.
`CameraPermissionDenyE2ETest` likewise needs camera not yet granted (fresh
install / `pm clear`). Camera grants last for the instrumentation process,
so a camera suite that ran earlier in the same process leaves this class
skipped (`assumeFalse`); run it in its own `pm clear`ed invocation when
validating the denial path. `CameraPermissionBackE2ETest` has the same
fresh-install precondition (own `pm clear`ed invocation) and verifies that
pressing Back on the system camera dialog stays askable and can still grant.
`FieldSyncPrFixesE2ETest#newSurveyCameraWithoutPermission_…` also needs
CAMERA not yet granted (fresh install / its own `pm clear`ed invocation) to
exercise the New Survey form permission-request path. `NetworkFixesDeviceTest`
(certificate pins, refresh redirects, dropped download classification) and
`DatabaseLossMarkerDeviceTest` (persistent DB-loss marker) run against real
Android TLS/filesystem/Room inside the emulator.
`RootToolbarBackE2ETest` starts at `START_AT_CORE_LAB` and checks that toolbar
Back at root finishes the activity instead of crashing `NavDisplay`.
`DiagnosticsE2ETest#remoteUploadAndDownload_roundTripThroughProductionPorts`
is skipped for the default placeholder backend; to exercise it, build with
`-PapiBaseUrl=https://localhost:8443/api/`, run a local HTTPS mock with a
test CA trusted only by the disposable emulator's user store (debug builds
trust user CAs via `debug-overrides`; release keeps system trust only),
and `adb reverse tcp:8443 tcp:8443`.
CI runs the connected suites on an API 36 emulator (see
`.github/workflows/build.yml`); verify release readiness locally with
`./gradlew verifyModuleDag verifyUiKitOnly verifyDesignTokens lintDebug
testDebugUnitTest :domain:test :core:foundation:test assembleDebug
assembleRelease` plus the connected suites on the `light_api36` /
`light_api37` AVDs.

## Release signing

`assembleRelease` is minified (`isShrinkResources`) and signed when
credentials are present. Provide them via environment variables

```sh
TEMPLATE_KEYSTORE=/path/to/keystore.jks \
TEMPLATE_KEYSTORE_PASSWORD=... \
TEMPLATE_KEY_ALIAS=... \
TEMPLATE_KEY_PASSWORD=... \
./gradlew assembleRelease
```

or via a **gitignored** root `key.properties`:

```properties
storeFile=/absolute/path/to/keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

`.gitignore` covers `*.jks`, `*.keystore` and `key.properties` — never commit
signing material. **Keep the keystore itself outside the repo tree**
— anywhere outside it, e.g. `~/.config/android-app-template-v2/`: gitignoring a
keystore inside the tree still leaks the release key when the directory is
zipped/synced/shared (pass-63); point `storeFile`/TEMPLATE_KEYSTORE at the
outside path. Without credentials the release APK is built unsigned
(`app-release-unsigned.apk`) for local smoke builds, but the CI tag pipeline
sets `TEMPLATE_REQUIRE_RELEASE_SIGNING=true`, which hard-gates
`assembleRelease`/`bundleRelease` on complete credentials, a valid release
URL, and certificate pins (`TEMPLATE_CERT_PINS` env or `-PapiCertPins=…`,
comma-separated `hostname=sha256/<base64>`; tag builds also upload the
signed APK/AAB as workflow artifacts). Keep rules live in
`app/proguard-rules.pro` (serialization/Nav3, Room `_Impl`, Koin, enums);
always verify a minified build on a real device after touching them.

## Privacy contract (non-negotiable when forking)

- Files only under `filesDir` (`media/` permanent library, `survey/` survey photos, `tmp/` in-progress);
  the file store canonical-path-guards every ref.
- No `MediaStore`, external storage, `FileProvider`, share intents, or
  storage/media permissions. Runtime permissions are CAMERA and foreground
  location (`ACCESS_FINE/COARSE_LOCATION`, `:core:location` — requested by
  feature UI, never background location); `ACCESS_NETWORK_STATE` is the
  normal (install-time) permission behind `:core:network` connectivity
  observation. `INTERNET` is held solely by `:core:remote` (the only HTTP
  client layer; cleartext refused app-wide by `network_security_config`),
  and nothing transmits unless a caller explicitly invokes
  `RemoteFilePort` — the private media/survey stores never upload
  implicitly. Telemetry logs stay on-device under `filesDir/logs`.
- `allowBackup="false"` plus backup/data-extraction rules excluding every
  domain: photos, DB and preferences never leave the sandbox, including
  device-to-device transfer.
