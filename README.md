# Android App Template V2

Production-grade Jetpack Compose template implementing the modular
architecture in [`jetpack_compose_architecture.md`](jetpack_compose_architecture.md):
strict module DAG, ports & adapters, UDF feature ViewModels, typed errors
everywhere. The included vertical slice is a **private-by-design photo
library**: in-app CameraX capture + system Photo Picker import, with every
file confined to app-private internal storage (never MediaStore, never
external storage, no `FileProvider`, backup fully excluded).

`AUDIT.md` is the running record of seven deep-audit passes (privacy,
concurrency, lifecycle, release hardening).

## Modules

| Module | Role |
| --- | --- |
| `:core:foundation` | Pure-JVM shared kernel: `Result`, `AppError`, `Logger`, `Clock`, dispatchers |
| `:domain` | Pure-JVM business logic: entities, ports, use cases |
| `:ui-kit` | Design system: full theme tokens + the complete opinionated Material3 wrapper catalog (`Button`, `Text`, `Scaffold`, … — the ONLY component library `:app`/features may use); display models only |
| `:feature:media` | Photo UI (home / camera / detail) + ViewModels (Navigation3) |
| `:feature:fieldsync` | FieldSync pages (sign-in / surveys / new survey / detail / guidelines) on `:ui-kit` only; the current `:app` entry (in-memory data slice behind domain ports) |
| `:data` | Repository: Room rows + private files, kept consistent |
| `:core:permissions` | Android runtime-permission status port |
| `:core:files` | Private file store (`filesDir/media`, `filesDir/survey`, `filesDir/tmp`) |
| `:core:persistence` | Room DB + DataStore camera preferences |
| `:core:camera` | CameraX controller + Compose `CameraPreview` widget |
| `:core:notifications` | App-wide toast/snackbar/dialog queue (`NotificationCenter`, `UiText` copy model, platform-Toast presenter); rendered by `:app`'s `NotificationHost` above NavDisplay |
| `:core:clipboard` | Platform clipboard behind the foundation `ClipboardPort` (copy/get/has/clear plain text, never throws) |
| `:app` | Composition root (Koin), Navigation3 host, release signing/R8 |

Dependency rules are enforced mechanically:

```sh
./gradlew verifyModuleDag   # parses every build file, fails on DAG violations
./gradlew verifyUiKitOnly   # fails if :app/:feature main sources import Material3/icons directly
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

## Build & test

Requires JDK 17 (the pure-JVM modules auto-provision it via toolchain
resolution; Android modules compile with the host JDK ≥17).

```sh
./gradlew testDebugUnitTest :domain:test :core:foundation:test   # JVM suites
./gradlew lintDebug assembleDebug                                # lint (abortOnError) + debug APK
./gradlew :core:files:connectedDebugAndroidTest             \
          :core:persistence:connectedDebugAndroidTest        \
          :data:connectedDebugAndroidTest                    \
          :feature:media:connectedDebugAndroidTest           \
          :app:connectedDebugAndroidTest                     # on device/emulator
```

Connected-test preconditions for `:app` (the E2E journey uses the real app,
Room and CameraX): device awake/unlocked, then

```sh
adb shell pm clear com.template.app
adb shell pm grant com.template.app android.permission.CAMERA
adb shell svc power stayon true   # recommended on this class of device
```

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
signing material. Without credentials the release APK is built unsigned
(`app-release-unsigned.apk`). Keep rules live in `app/proguard-rules.pro`
(serialization/Nav3, Room `_Impl`, Koin, enums); always verify a minified
build on a real device after touching them.

## Privacy contract (non-negotiable when forking)

- Files only under `filesDir` (`media/` permanent library, `survey/` survey photos, `tmp/` in-progress);
  the file store canonical-path-guards every ref.
- No `MediaStore`, external storage, `FileProvider`, share intents, or
  storage/media permissions — CAMERA is the only app permission.
- `allowBackup="false"` plus backup/data-extraction rules excluding every
  domain: photos, DB and preferences never leave the sandbox, including
  device-to-device transfer.
