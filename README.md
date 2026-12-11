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
