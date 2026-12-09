# Deep Codebase Audit — Dec 9, 2026

Scope: verify the implementation against `jetpack_compose_architecture.md`
(blueprint §§1–3, 5) and the privacy constraints, then re-run all builds,
tests, lint, and on-device checks on the attached SM-A015F (API 31).

## Dependency graph (blueprint §1) — PASS

Verified from every `build.gradle.kts`:

* `:domain` → `:core:foundation` only. Zero Android imports (pure JVM module).
* `:ui-kit` → `:core:foundation` (+ Compose/Coil). No domain entities in
  component APIs (display models only: `Any?` image model, strings, lambdas).
* `:core:permissions` / `:core:files` / `:core:persistence` / `:core:camera`
  → `:domain` + `:core:foundation` (implementations of domain ports).
* `:data` → `:domain`, `:core:foundation`, `:core:persistence`. Uses the
  `FileStorePort` interface — does **not** depend on `:core:files`.
* `:feature:media` → `:domain`, `:ui-kit`, `:core:foundation`, plus
  `:core:camera` **only** for the `CameraPreview` widget. Documented deviation
  (see architecture doc §7); all capture operations flow through use cases.
* `:app` sees everything (composition root). No cycles; no feature→feature,
  feature→data, or feature→Room/DataStore edges.

## Privacy contract — PASS

* Grep over all sources: no `MediaStore`, `getExternalFilesDir`,
  `getExternalStorage*`, `MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_*`,
  `FileProvider`, or share/`ACTION_SEND` usage.
* Merged manifest: only `android.permission.CAMERA` app permission
  (plus auto-added `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` /
  `ACCESS_NETWORK_STATE` from AndroidX), `allowBackup="false"`,
  `fullBackupContent` + `dataExtractionRules` excluding every domain.
* `AppFileStore` confines all files to `filesDir/media|tmp` and refuses to
  delete/promote refs outside that root (canonical-path guard, tested).
* On device: captures are `-rw-------` under `files/media/` (dir `drwx------`);
  `/sdcard/Android/media/com.template.app` does not exist; the newest public
  MediaStore image predated test captures (nothing written publicly).

## Findings (fixed during audit)

1. **Stale `ImageCapture` after rebind** (`AndroidCameraController.capture`):
   the use-case reference was taken before `updateConfig`, so a capture with a
   changed config would use the just-unbound instance. Fixed: re-read the
   field after any rebind.
2. **`detach()` race**: a queued detach from a disposed preview could null
   out a newer attach (fast navigate away/back), leaving a dead camera.
   Fixed: identity-checked `detach(previewView)`; `CameraPreview` passes its
   own instance. Verified on device: exit → re-enter → capture works.
3. **Orphan files never swept**: if `delete` removed the DB row but file
   deletion failed, the private file leaked forever (prune iterates rows only).
   Fixed: `FileStorePort.listMediaRefs()` + DAO `selectAllRefs()`; repository
   startup sweep (first `observeLibrary` emission) deletes media files with no
   row. Covered by new device test `observeLibrary_sweeps_orphan_files_without_rows`.
4. **`runCatchingAppError*` swallowed `CancellationException`** (foundation):
   cancellation could surface as a domain `Failure` instead of propagating.
   Fixed: both helpers rethrow `CancellationException`. Regression test added.
5. **Best practice**: feature screens used `collectAsState()`; switched to
   `collectAsStateWithLifecycle()`.

Checked and clean: no `TODO/FIXME`, no hardcoded UI strings (all in
`strings.xml`), no hardcoded dp (spacing tokens), no direct
`Dispatchers.Main/IO` outside `DispatcherProvider`, no `GlobalScope`/
`runBlocking`, no path/PII logging (only opaque ids in one warn log),
single `!!` is provably guarded by its `when` branch.

## Verification (re-run after fixes)

| Gate | Result |
| :--- | :--- |
| JVM unit tests (foundation 5, domain 7, permissions 4, camera 2, feature VM 4) | 22/22 pass, 0 failures |
| `:app:assembleDebug` / `lintDebug` | SUCCESS / "No issues found" |
| `:core:files:connectedDebugAndroidTest` (SM-A015F) | 6/6 pass |
| `:data:connectedDebugAndroidTest` (SM-A015F) | 6/6 pass (incl. orphan sweep) |
| `:feature:media:connectedDebugAndroidTest` (SM-A015F) | 1/1 pass |
| Manual device flows | Launcher → home empty state; permission purpose → rationale → system dialog → grant → preview; capture (back + front after lens switch); flash cycle persists; detail metadata; exit/re-enter camera; grid thumbnails; delete removes file+row; nothing in public storage/MediaStore |

Note: connected tests require the device awake/unlocked — with the screen
asleep the Compose test activity is stopped (`viewVisibility=GONE`) and the
UI test fails with "No compose hierarchies found". Wake + `svc power stayon
true` before running instrumented suites on this device.

## End-to-end verification on device (SM-A015F, API 31)

Automated journey — `app/src/androidTest/.../MediaJourneyE2ETest.kt`
(real UI, real Room, real CameraX; preconditions: `pm clear` +
`pm grant CAMERA`, device awake). Result XML: `tests=1 failures=0 errors=0`
(14.4 s on hardware):

1. Empty library home (`Your photos`, take/pick actions) ✔
2. Camera screen (preview bound, flash/lens controls) ✔
3. Capture → detail (`Camera` source, formatted size, Delete) ✔
4. Back → grid shows exactly 1 thumbnail ✔
5. Reopen → delete with confirmation ✔
6. Empty library again ✔

Manual matrix (adb + uiautomator dumps, same device):

| Feature | Result |
| :--- | :--- |
| Rotation (portrait→landscape on camera, capture) | ✔ preview survives; capture 3264×2448 correctly oriented |
| Process death (force-stop → relaunch) | ✔ photo still in grid (Room + private file persistence) |
| Photo Picker import (real gallery photo) | ✔ copied to private storage; MediaStore count unchanged (54) |
| Permission denial ×1 | ✔ purpose → rationale dialog → system dialog → "Try again" screen |
| Permission denial ×2 | ✔ permanent-denied screen with "Open Settings" |
| Settings deep-link | ✔ `com.android.settings` foreground (Permissions) |
| Re-grant via Settings return (pause→resume) | ✔ ON_RESUME re-check → live preview |
| External `pm grant` while app resumed | ⚠ stays stale until next pause/resume — expected Android semantics (no lifecycle event); not a bug |
| Privacy during capture + import | ✔ files `0600` in `files/media/`; no `/sdcard/Android/media/com.template.app`; MediaStore count 54→54 |

Follow-up fix from E2E setup: `:app` androidTest runtime classpath did not
inherit the BOM version for `ui-test-junit4` — catalog now pins ui-test
artifacts explicitly (`composeUiTest = "1.13.1"`).

## Follow-up audit — Dec 9, 2026 (second pass)

Another full read-through (all sources, build files, manifests, tests) found
and fixed the following. JVM tests now 26/26, device suites: files 8/8,
data 6/6, feature 1/1, app E2E 1/1 (SM-A015F); `lintDebug` clean;
`:app:assembleRelease` succeeds.

### Camera (`:core:camera`, `:feature:media` camera)
1. **Redundant rebinds**: one lens/flash change reached `bindInternal` three
   times (VM prefs collector, `CameraPreview` effect, capture), each doing
   `unbindAll`+rebind. Added an identity guard (config + view + owner);
   failures now clear the binding so retries are never skipped.
2. **Busy capture clobbered state**: a second capture failed with
   `ERR_CAMERA_BUSY` but also overwrote `Capturing` with `Failed`. Busy
   rejections no longer touch state; flash/lens buttons are disabled
   mid-capture and config changes during a capture are deferred to a
   rebind on completion instead of unbinding the in-flight `ImageCapture`.
3. **Unhandled capture hangs/cancellation**: `takePicture` was invoked on
   the IO dispatcher (CameraX wants main) with no timeout — a lost callback
   wedged the busy flag forever. Now invoked on main, 30 s timeout maps to
   a typed failure, and cancellation deletes the temp file (best-effort,
   `NonCancellable`) instead of leaking it to the hourly sweep.
4. `release()` returned before unbinding; it now awaits the detach.
5. Rapid flip/capture taps raced async state: ViewModel gained a
   synchronous in-flight guard, a serialized config mutex, and a
   synchronously updated "last requested config" so taps compose.

### Files & repository (`:core:files`, `:data`, `:domain`)
6. **Orphan-sweep race**: the startup sweep could delete a file that had
   been promoted but whose row insert had not landed yet. `listMediaRefs`
   now applies a 60 s grace period (and only regular files); the sweep
   re-reads known refs immediately before deleting.
7. **Path-guard narrowing**: `promoteTempFile` accepted any ref under
   `filesDir` (could move/destroy unrelated private files) and `delete`
   could remove anything under `filesDir`. Promotion is now confined to
   `tmp/`, deletion to `media/`+`tmp/`, and the roots themselves no longer
   resolve. Regression tests added.
8. Failed atomic-promote copies could leave partial destinations/temp
   files; both are now cleaned up. HEIC/HEIF/AVIF/GIF/BMP keep their real
   extension instead of `jpg`.
9. Repository mutations (insert/delete/prune) are serialized with a mutex
   (stream copy stays outside); prune file-delete failures are now logged.
10. Cancellation between capture-promote and register deleted nothing;
    `CapturePhotoUseCase` now removes the promoted file under
    `NonCancellable` before propagating cancellation. `StoredFile` now
    validates dimensions like `MediaItem`.
11. `UpdateCameraConfigUseCase` applied-then-persisted: a persist failure
    left camera and UI disagreeing. It now persists first.

### Robustness (foundation/domain/persistence/permissions/app)
12. DataStore config flow: a corrupted prefs file crashed collectors;
    it now degrades to defaults. Permission `observe()` failures surface
    as `Failure` instead of escaping into collectors. Permission flow map
    is now synchronized. `AppFileStore` no longer does `mkdirs()` on the
    constructing (main) thread.
13. Detail screen: a successful delete could flash "no longer available"
    before popping (guarded in the ViewModel); file size now uses the
    localized platform formatter instead of hardcoded `Locale.ROOT`
    units. Home import no longer calls `ContentResolver.getType()` on the
    main thread (bytes are sniffed authoritatively by the file store).
    Camera permission now launched via `AppPermission.CAMERA.androidName`
    instead of a platform string in the feature; rationale/delete dialogs
    survive rotation (`rememberSaveable`); root back-stack entry can no
    longer be popped by system back; the uncaught-exception handler is
    installed before DI and terminates the process if no previous handler
    exists.
14. Dead code removed: `MediaDao.count()`, `AppError.toMessageRes()`,
    `Result.Failure` marker constructor, three duplicated
    `userFacingKeyOrGeneric()` copies (now shared), four unused strings.

### Known limitations (documented, not fixed)
* `:feature:media`'s ViewModel still references the concrete
  `AndroidCameraController` (lazy provider) — the documented deviation
  covers the preview widget; the VM coupling is the same exception.
* `isMinifyEnabled=false` everywhere: enabling R8 for `:app` release
  should be done with device verification of Koin/Room/Nav3 reflection.
* No automated boundary enforcement (blueprint §5A: Detekt/module rules)
  and no `:ui-kit` snapshot tests yet.
* `MediaDetailViewModel` observes the whole library to find one item
  (the port's `getById` exists but is unused by the feature);
  `AndroidCameraController`'s executor/scope are process-lifetime by
  design (singleton), so `release()` unbinds but does not shut them down.
* Logging is Logcat-only (also in release builds); messages are PII-free
  by convention, but a `:core:telemetry` sink pipeline is still future work.

## Third-pass audit — Dec 9, 2026

Fresh full read-through (all sources, build files, manifests, tests;
baseline re-verified by forced execution: 26/26 JVM tests). Prior fixes
and the privacy/DAG contracts re-verified clean. New findings, all fixed:

1. **Import cancellation leaked the promoted file**
   (`MediaRepositoryImpl.importPicked`): cancellation between the private
   copy and the row insert propagated without deleting the promoted file,
   and the once-per-process startup sweep might already have run — the
   orphan persisted until process restart. The register call now cleans
   up under `NonCancellable` (mirroring `CapturePhotoUseCase`), and
   `register()` rolls back the row if the insert committed just before
   cancellation landed. New `:data` JVM suite (fake DAO/file store)
   covers success, register failure, cancellation, and unreadable stream.
2. **Detail delete had no in-flight guard** (`MediaDetailViewModel`):
   double-confirming raced a second delete into `ERR_MEDIA_NOT_FOUND`
   after `deleted=true`. Added the synchronous guard the other VMs use;
   JVM tests cover double-confirm and failure-then-retry.
3. **Camera config taps could compose from stale state**
   (`CameraViewModel`): the prefs collector overwrote the synchronously
   requested config with stale echoes (rapid flips), applied configs to
   the camera a second time bypassing the use case, and `applyConfig`
   silently discarded persist/apply failures while the requested config
   had already advanced past the truth. The collector now only seeds the
   initial config and updates UI state; applying is owned solely by
   `UpdateCameraConfigUseCase`; failures surface an error and revert to
   the persisted config; taps before the first prefs emission are ignored
   instead of composing from defaults. JVM tests added.
4. **CameraX calls were not main-confined** (`AndroidCameraController`):
   `bindToLifecycle`/`unbindAll` ran on the caller's dispatcher, and
   binding fields were read cross-thread without `volatile`. Binds and
   detaches now run under `withContext(main)`; binding fields are
   `@Volatile`.
5. **DataStore prefs degradation was partial**
   (`CameraPreferencesDataSource`): only `IOException` fell back to
   defaults despite the documented intent; other read failures crashed
   collectors. Any non-cancellation read failure now degrades.
6. **`promoteTempFile` trusted the caller's mimeType**: undecodable temp
   bytes were promoted into the permanent library as `image/jpeg`.
   Promotion now rejects non-image bytes like `saveImageStream` does.
7. **Hardcoded `"Retry"` default** removed from ui-kit `AppErrorCard`
   (sole caller already passed a localised label).

Verification: JVM suites 34/34 pass (foundation 5, domain 11,
permissions 4, camera 2, data 4 new, feature 8 incl. 4 new);
`:app:assembleDebug`, `:app:assembleRelease`, `:app:lintDebug` clean;
all `assembleDebugAndroidTest` targets compile. Instrumented suites
were compile-verified only (no device attached in this environment);
re-run on hardware before release.

## Fourth-pass audit — Dec 9, 2026

Fresh full read-through (baseline re-verified: 34/34 JVM tests, lint
clean, debug/release assembles). New findings, all fixed:

1. **Register rollback window** (`MediaRepositoryImpl.register`): the
   rollback id was recorded *after* `dao.insert`, so a cancellation
   landing as the transaction committed left a row pointing at the file
   the caller deletes. The id is now recorded before the insert
   (regression test: commit-then-throw fake DAO).
2. **Flip-then-capture used stale persisted config**
   (`CameraViewModel`/`CapturePhotoUseCase`): capture re-read DataStore
   prefs, which may lag a just-tapped flip. The VM now passes its
   synchronously tracked `lastRequestedConfig` (prefs read only before
   the first emission). Regression test with held prefs emission added.
3. **Startup sweep consumed before running**
   (`MediaRepositoryImpl.cleanupStaleTempFilesOnce`): the once-per-process
   flag was set before the work, so a first collection cancelled
   mid-sweep leaked orphans/temp files until process restart. The flag
   is now reset on cancellation/sweep failure.
4. **Camera config coherence:** the prefs collector no longer regresses
   UI config to stale echoes after a user request; permission-check
   failures surface an error instead of being silently dropped;
   Capture is disabled only in `Failed` state (early taps while binding
   still work — the E2E initially caught a `Bound`-only gate here);
   `targetRotation` is now set inside the main-confined capture block.
5. **Non-terminal observe flows:** `observeLibrary` and permission
   `observe()` retry transient failures (3 attempts, exponential
   backoff) before emitting `Failure`; the detail screen distinguishes
   load-failure (Retry offered, new `loadFailed` state + `retry()`)
   from "photo gone".
6. **Corrupt-row quarantine:** one invalid `media_items` row no longer
   fails the whole library; bad rows are skipped and logged.
7. **Cleanup/prune hardening:** remaining failure-path file deletes run
   under `NonCancellable`; prune failures in both use cases are logged
   (new `Logger` params, default `NoOpLogger`) instead of discarded;
   home import gained the synchronous in-flight guard the other VMs use.
8. **Architecture narrowing + dead code:** the feature layer now depends
   on the new `:core:camera` `PreviewController` interface instead of
   the concrete `AndroidCameraController` (concrete class remains only
   in `:app` wiring); dead `CameraPort.release()` removed (zero call
   sites; controller is a documented process-lifetime singleton);
   `AndroidPermissionPort` seeds flows without querying on the caller's
   thread and writes prefs on IO; `LogcatLogger` verbose/debug/info are
   gated on `FLAG_DEBUGGABLE` (release-quiet); unused `Green600`,
   `AppThemeTokens`, and catalog `coil3-core` removed.

Verification: JVM suites 41/41 pass (foundation 5, domain 12,
permissions 4, camera 2, data 7, feature 11 — 7 new tests);
`:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease` clean;
all `assembleDebugAndroidTest` targets compile. **On-device re-run**
(SM-A015F, API 31, device awake): `:core:files` 8/8, `:data` 6/6,
`:feature:media` 1/1, `:app` E2E journey 1/1.

Still deferred (unchanged): R8 enablement for `:app` release (needs
keep-rule verification on device), release signing, a `getById` observe
port for `:feature:media` detail (whole-library observation retained),
HEIC import on API 26–27, boundary enforcement in CI, `:ui-kit`
snapshot tests. The repo now has a baseline commit (`88410e2`) plus
this pass's commit.

## Fifth-pass audit — Dec 9, 2026 (full fix pass)

Fresh three-angle audit (camera/files/data, feature/UI/nav, domain/build)
plus on-device verification of every fix on SM-A015F (API 31). All findings
below were fixed; several pass-4 "fixed" claims were downgraded to *partial*
(detach identity, sweep re-read, NonCancellable coverage, undecodable-byte
rejection, DataStore degradation) and completed here.

### P1 — High (all fixed)

1. **Nav3 ViewModels were Activity-scoped** (the biggest miss of passes 1–4):
   `NavDisplay` had no `entryDecorators`, so `koinViewModel()` resolved to the
   Activity store — detail B after A showed A's state, the `deleted` latch
   popped every later detail, camera state replayed across entries. Fixed with
   `rememberViewModelStoreNavEntryDecorator()` (saveable decorator kept
   explicit). Verified on device: A(3:08:07 PM)→B(3:08:30 PM) metadata correct
   per entry; delete A → open B stays displayed.
2. **Capture atomicity:** `capture()` now CAS-acquires busy first, then binds
   (if needed) + shoots while holding `bindMutex` — flips/detaches/back queue
   behind the shot instead of unbinding it or shooting stale config. Attach/
   detach carry a generation token (same-view/new-owner race closed). Flash-only
   changes mutate `ImageCapture.flashMode` in place (no rebind flicker).
   Provider acquisition has a 10 s timeout (no more mutex wedge); cancel/timeout
   deletes are executor-ordered after CameraX's write task. Capture failures
   restore `Bound` when still bound (Capture no longer dead until a toggle).
   ~12 MP resolution selector caps stills under the 25 MiB ceiling.
3. **Domain exception containment:** Capture/Import/Delete/Observe/
   UpdateConfig use cases contain port throwables as typed `Failure`s (only
   cancellation propagates); registration failure returns the repository's
   original error (code/key preserved); cleanup deletes are guarded+logged
   under `NonCancellable` and cannot mask the original error; prune failures
   never fail a capture/import. `UpdateCameraConfigUseCase` rolls persistence
   (+live apply) back when applying fails.
4. **DataStore self-healing:** `ReplaceFileCorruptionHandler` — corrupted
   camera prefs are replaced and the store keeps emitting/accepting writes
   (verified on device with a garbage prefs file: defaults rendered, flash
   write + capture succeeded afterwards).
5. **Permission correctness:** dialog GRANT clears the "requested" flag
   (grant→revoke in Settings now maps to askable `NotDetermined`, verified on
   device); refreshes serialized on a port mutex + VM mutex (resume vs dialog
   result can no longer interleave); last-known rationale reused when no
   Activity is resumed; prefs lazy-loaded + IO-warmed (no main-thread disk);
   `close()` unregisters lifecycle callbacks; VM exposes
   `permissionResolved`/`permissionFailed` + `retryPermission()` — no more
   purpose-screen flash for granted users, terminal observe failures retryable
   in place.
6. **Orphan sweep:** whole snapshot+delete under `mutationMutex` (TOCTOU with
   concurrent register closed); `Failure` *results* (temp cleanup, listing,
   per-file deletes) reset the once-flag and log codes; sweep refs are those of
   *valid* rows only (quarantined corrupt rows' files become sweepable).
   `register` maps/validates before insert; delete/prune post-row file removal
   runs under `NonCancellable`; unknown `source` quarantines instead of
   mislabelling as PICKED; prune takes an explicit `sacredId`.
7. **Release build shippable:** R8 + resource shrinking enabled for `:app`
   only, real keep rules (`app/proguard-rules.pro`: kotlinx.serialization/Nav3
   routes, Room `_Impl`, Koin, name-based enums, singletons), signing via
   env/`key.properties` (both gitignored *before* the keystore existed; the
   local keystore lives outside the repo). The six dangling library
   `proguard-rules.pro` references and every library `release{}` block were
   removed. Signed minified APK (2.7 MB) verified end-to-end on device
   (capture → detail → force-stop persistence → delete), signature checked
   with `apksigner`.

### P2 — Medium (all fixed)

Double-tap navigation guards (top-of-stack checks, identity-checked pops);
`BackHandler` + disabled toolbar back during capture/delete; one-shot errors
reworked in all VMs (`errorSeq` + clear-before-show — no rotation replay, no
coalescing of identical consecutive errors); unguarded picker/permission/
Settings launches wrapped (in-flight flags + try/catch → snackbar); image
validation now sampled-decodes (bounds-only accepted truncated/corrupt
bytes), with pixel cap (64 MP) and 25 MiB cap enforced on the promote path,
promotion-time mtime for the orphan grace, and explicit bounded Coil requests
for grid thumbnails; picker copy closes the stream on cancellation via a
cancellable continuation (+ `read == 0` guard); strict model validation
(case-insensitive well-formed MIME, positive sizes, paired dimensions,
unpadded ids, epoch-bounded dates); camera-busy/timeout get distinct
localised errors instead of the generic collapse; resume-rebind retry in
`CameraPreview`; foundation kernel: `correlationId` moved out of data-class
equality, `fromThrowable` message sanitized to class name (+ `Locale.ROOT`),
helpers catch `Exception` not `Throwable`, transform-throw contract documented.

### P3 — hygiene (fixed unless noted)

A11y: FlowRow camera controls (font-scale 2.0 per-character wrap found on
device and fixed), `sizeIn` capture button, per-item date-time thumbnail
descriptions + `onClickLabel`, scrimmed camera-error overlay with Retry,
scrollable permission purpose content, loading semantics label, distinct
empty-dimensions handling, remembered date/size formatting, `!!` removed.
Tests: `:core:persistence` DAO suite added (was zero), controller
rebind-policy unit tests, throwing-fake fault-injection suites in
domain/data/VM tests, full permission matrix, model validation matrix,
sweep-Failure/race tests, AppFileStore truncated/oversized/empty/symlink
cases (+ `@After` isolation), E2E made state-tolerant (relative thumbnail
counts, KB/MB/GB sizes). Repo/build: `verifyModuleDag` Gradle task enforces
the blueprint DAG in CI; `lint { abortOnError = true }` everywhere; GitHub
Actions workflow; wrapper `distributionSha256Sum` pinned; dead deps pruned
(espresso, turbine, room-testing, koin-core, ui-kit foundation/core-ktx,
persistence core-ktx, app direct serialization-json); foundation exposes
coroutines via `api`; uncaught-handler logs throwable only in debuggable
builds; `LogcatLogger` defaults quiet; Gradle/Kotlin daemon heap capped
(1536m/1024m, workers=2, idle-exit) for small VMs; README added.

Deferred (unchanged or consciously traded): convention plugin (AGP 9
built-in-Kotlin extension instability — duplication removed where it mattered
instead), Detekt (DAG task + lint instead), dependency lockfiles, `getById`
observe port for detail (whole-library observation retained), HEIC import on
API 26–27, `:ui-kit` snapshot tests, torch mode, targetSdk-37 behaviour
(device matrix is API 31; no API 36/37 emulator run).

Verification: JVM suites 64/64 (foundation 9, domain 21, permissions 5,
camera 3, data 12, feature 14); `verifyModuleDag` OK; `lintDebug` clean;
`:app:assembleDebug` + signed `:app:assembleRelease` (R8) succeed.
On-device (SM-A015F): `:core:files` 12/12, `:core:persistence` 5/5,
`:data` 6/6, `:feature:media` 1/1, `:app` E2E 1/1 (run twice: before and
after the FlowRow/description fix). Manual matrix: Nav3 A/B detail scoping,
delete-latch, double-tap nav, back-at-root exits, back-during-capture (photo
saved, `tmp/` empty, no crashes), landscape capture (3264×2448, flash
persists), font-scale 2.0 controls (wrap fix re-verified), permission
deny×2 → permanent → Settings → re-grant preview, dialog-grant→revoke →
askable purpose, DataStore corruption recovery, Photo Picker valid import
(MediaStore count unchanged by the app) + truncated import rejected,
process-death persistence, privacy (`0600` private files, no public
`/sdcard/Android/media/com.template.app`). Minified release APK additionally
driven end-to-end on device (capture/detail/force-stop/delete).
