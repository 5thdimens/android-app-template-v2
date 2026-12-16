Here is a production-grade, platform-agnostic **Modular App Architecture Blueprint**. It is designed around **Clean Architecture**, **Hexagonal (Ports & Adapters) Principles**, **Feature-Sliced Isolation**, and **Unidirectional Data Flow (UDF)**.

While technology-agnostic, it directly addresses mobile/client constraints like background OS execution, offline-first persistence, and dynamic theming, and includes a stack-mapping guide at the end.

---

## 1. Architectural Topology & Dependency Graph

The cornerstone of maintainability is a **Strict Directed Acyclic Graph (DAG)**. Dependencies only point inward/downward toward pure abstractions. Circular dependencies are strictly prohibited.

```text
+-------------------------------------------------------------------------+
|                            :app (Composition Root)                      |
|   DI Wiring, Startup Orchestrator, Global Crash Traps, Navigation Host  |
+----+--------------------+------------------------+-----------------+----+
     |                    |                        |                 |
     v                    v                        v                 v
+------------+     +---------------+       +---------------+   +-----------+
| :feature:* |     |    :data      |       | :core:jobs    |   | :core:*   |
| (UI & UDF) |     | (Repos & Sync)|       | (Task Engine) |   | (Infra)   |
+---+----+---+     +--+----+---+---+       +-------+-------+   +-----+-----+
    |    |            |    |   |                   |                 |
    |    +--------+   |    |   +-------------------+-----------------+
    |             |   |    |                       |
    v             v   v    |                       |
+----------+    +----------+                       |
| :ui-kit  |    | :domain  | (Pure Business Logic) |
| (Themes/ |    | UseCases |                       |
| Widgets) |    | Entities |                       |
|          |    | Ports    |                       |
+----+-----+    +----+-----+                       |
     |               |                             |
     v               v                             v
+-------------------------------------------------------------------------+
|                        :core:foundation (Shared Kernel)                 |
|      Result<T, E>, AppError Taxonomy, Logger Port, Clock, Base Types    |
+-------------------------------------------------------------------------+
```

### The Golden Dependency Rules
1. **`:domain` depends ONLY on `:core:foundation`.** Zero UI frameworks, zero database drivers, zero HTTP libraries, zero OS APIs.
2. **`:ui-kit` depends ONLY on `:core:foundation` (and localization tokens).** Zero business logic, zero domain entities, zero network/DB access.
3. **`:feature:*` modules NEVER depend on other `:feature:*` modules, `:data`, or concrete `:core:*` infrastructure** (like SQLite or HTTP). They talk exclusively to `:domain` (via Use Cases) and `:ui-kit`.
4. **`:app` is the only module that sees everything**, acting as the Composition Root where Dependency Injection binds `:domain` ports to `:data` and `:core:*` implementations.

---

## 2. Module Breakdown

| Module | Layer | Single Responsibility |
| :--- | :--- | :--- |
| **`:core:foundation`** | Shared Kernel | `Result` monad, `AppError` hierarchy, `Logger` interface, `Clock` abstraction, UUID/Dispatcher primitives. |
| **`:domain`** | Business Logic | Domain entities, Value Objects, Business Validators, Use Cases / Interactors, Repository & Service Ports. |
| **`:ui-kit`** | Design System | Design Tokens, Dynamic Theme Engine, Atomic UI components, Typography, Animations, Accessibility helpers. |
| **`:feature:<name>`** | Presentation | Isolated feature UI screens, ViewModels/State holders, UI state mapping, feature-local navigation contracts. |
| **`:data`** | Data & Sync | Implements `:domain` repository ports; orchestrates Offline-First Single Source of Truth (SSOT) & sync logic. |
| **`:core:persistence`** | Storage | Relational DB (SQLite), Key-Value preferences, Encrypted Secure Vault, File/Blob cache, Migrations. |
| **`:core:network`** | Transport | HTTP/GraphQL/WebSocket client, Auth token refresh mutex, Retry/Circuit Breaker, TLS Pinning. |
| **`:core:telemetry`** | Observability | Concrete `Logger`, Crash Reporting, Error Breadcrumbs, PII Redaction, Local Log Rotation & Remote Sink. |
| **`:core:location`** | Geolocation | OS background location wrapper, noise/accuracy filtering, geofencing, battery-adaptive tracking profiles. |
| **`:core:jobs`** | Background Engine | Persistent task queue, OS scheduler bridge, constraint matching, exponential backoff, live job monitoring. |
| **`:core:security`** | Security | Biometrics, Encryption keys, Root/Jailbreak detection, Screen privacy/blur, GDPR data wipe. |
| **`:core:navigation`** | Routing | Decoupled route registry, Deep Link parser, Route Guards (Auth, Feature Flag, Maintenance). |
| **`:core:config`** | Configuration | Environment settings, Remote Config, Feature Flags / Kill Switches. |
| **`:app`** | Shell / Wiring | App entry point, DI Container assembly, Lifecycle hooks, Global uncaught exception handler. |

---

## 3. Core Requirement Blueprints

### 3.1. Business Logic Module (`:domain`)
Your entire competitive advantage and business rules live here. Because it contains no framework dependencies, tests run in milliseconds.

* **Entities & Value Objects:** Enforce invariants at construction time (e.g., `GeoCoordinate` validates `-90 <= lat <= 90`; `Money` prevents floating-point rounding errors).
* **Use Cases (Interactors):** Single-action classes representing business capabilities (e.g., `RecordLocationSampleUseCase`, `TriggerManualSyncUseCase`, `EvaluateGeofenceAlertUseCase`).
* **Ports (Interfaces):** `:domain` defines *what* it needs without knowing *how* it is implemented:
  * `LocationRepository` (save/query tracks)
  * `LocationTrackerPort` (start/stop OS tracking)
  * `JobSchedulerPort` / `JobMonitorPort` (enqueue and observe background work)
  * `ThemeRepository` (read/persist selected theme)

---

### 3.2. UI Components & Dynamic Theme Module (`:ui-kit`)
All reusable visuals live in `:ui-kit`. Components accept **pure primitives or UI-specific display models**—never `:domain` entities.

#### A. Three-Tier Design Token Architecture
Never hardcode hex colors or pixel sizes inside `:feature:*` modules.
1. **Reference Tokens (Raw values):** `palette.blue500 = #2563EB`, `spacing.md = 16`.
2. **Semantic Tokens (Intent-based):** `surface.primary`, `surface.elevated`, `text.primary`, `text.danger`, `border.focus`.
3. **Component Tokens (Overrides):** `button.primary.background = semantic.actionPrimary`.

#### B. Easy Theme Creation & Live Switching
Adding a new theme requires creating a single token sheet (or loading a remote JSON token map) without touching a single UI component.

```typescript
// Inside :ui-kit
interface ThemeTokens {
  id: string;
  isDark: boolean;
  colors: {
    surfacePrimary: Color;
    surfaceCard: Color;
    textPrimary: Color;
    textSecondary: Color;
    accent: Color;
    danger: Color;
    success: Color;
  };
  typography: TypographyScale;
  shapes: ShapeScale;
  spacing: SpacingScale;
}

class ThemeRegistry {
  private themes = new Map<string, ThemeTokens>();
  register(theme: ThemeTokens) { this.themes.set(theme.id, theme); }
  get(id: string): ThemeTokens { ... }
}

// Reactive controller wrapped at root of :app
class ThemeController {
  readonly currentTheme$: Observable<ThemeTokens>;
  
  switchTheme(themeId: string) {
    // 1. Updates reactive stream -> UI re-renders instantly
    // 2. Persists themeId asynchronously via Persistence/Domain
  }
}
```
* **Best Practice:** Include a standalone **`:ui-kit-catalog` (Storybook) micro-app** inside the repo. Designers and engineers can preview every component across Light, Dark, High-Contrast, and Dynamic Font Sizes without booting the full app.

---

### 3.3. UI / Presentation Decoupling (`:feature:*`)
Features implement **Unidirectional Data Flow (UDF / MVI)**. UI components are completely passive.

```text
+-------------------------------------------------------+
| :feature:dashboard                                    |
|                                                       |
|   +------------+   UiEvent    +--------------------+  |
|   |   Screen   | -----------> |     ViewModel /    |  |
|   | (UI-Kit    |              |     StateHolder    |  |
|   | Components)| <----------- |                    |  |
|   +------------+   UiState    +---------+----------+  |
|                    (Immutable)          |             |
+-----------------------------------------|-------------+
                                          | Invokes UseCases
                                          v
                                     [ :domain ]
```

* **Zero Business Math in UI:** The ViewModel never calculates taxes, geofence distances, or retry intervals. It delegates to `:domain` Use Cases and maps the `Result<Data, AppError>` into an immutable `UiState` (e.g., `Loading`, `Content`, `Empty`, `ErrorBanner`).
* **Feature Isolation:** If `:feature:map` needs to open `:feature:settings`, it calls `Navigator.navigate(Routes.Settings)` defined in `:core:navigation`—zero direct imports between features.

---

### 3.4. Unified Error Handling & Multi-Type Logging (`:core:foundation` + `:core:telemetry`)
Every error across the entire stack is normalized into a strict, strongly typed hierarchy in `:core:foundation`.

#### A. Error Taxonomy
```kotlin
sealed interface AppError {
    val code: String          // Machine-readable e.g. "NET_TIMEOUT", "BIZ_GEOFENCE_EXPIRED"
    val message: String       // Safe internal description
    val correlationId: String // Ties UI action -> UseCase -> Network -> Background Job
    val cause: Throwable?     // Original low-level exception
    val metadata: Map<String, Any>

    // 1. Business Errors (Rule violations, validation, domain state conflicts)
    data class Business(
        override val code: String,
        val userFacingKey: String, // Localization key for UI display
        val recoverable: Boolean,
        ...
    ) : AppError

    // 2. Network Errors (Timeouts, HTTP 4xx/5xx, Offline, TLS failures, Serialization)
    data class Network(
        val httpStatus: Int?,
        val endpoint: String,
        val isRetryable: Boolean,
        ...
    ) : AppError

    // 3. System Errors (DB corruption, Disk full, OS permission revoked, Uncaught crash)
    data class System(
        val subsystem: Subsystem, // PERSISTENCE, LOCATION, BACKGROUND_JOBS, OS_RUNTIME
        val isFatal: Boolean,
        ...
    ) : AppError
}
```

#### B. Observability & Sink Pipeline (`:core:telemetry`)
Every module logs through the `Logger` interface in `:core:foundation`. `:core:telemetry` routes logs through middleware before dispatching to sinks:
1. **PII Scrubber Middleware:** Automatically masks emails, JWT tokens, coordinates (if configured), and phone numbers via regex/field-key rules.
2. **Breadcrumb Buffer:** Keeps the last 100 user/system events in a ring buffer in memory so any crash or fatal error automatically attaches context.
3. **Pluggable Sinks:**
   * `ConsoleSink` (Debug builds only)
   * `EncryptedRotatingFileSink` (Allows users/QA to attach diagnostic logs to support tickets)
   * `RemoteCrashSink` (Sentry / Crashlytics — captures `System` & unhandled exceptions)
   * `StructuredTelemetrySink` (OpenTelemetry / Datadog — tracks `Network` latency/failures and `Business` error rates)
4. **Global Trap (`:app`):** Attaches hooks to the platform's uncaught exception handler and async/promise rejection handler, wrapping crashes into `AppError.System(isFatal = true)` and flushing sinks before exit.

---

### 3.5. Persistence Layer (`:core:persistence` + `:data`)
Designed around the **Offline-First Single Source of Truth (SSOT)** pattern.

1. **Relational Database (SQLite via Room / SQLDelight / Drift / WatermelonDB):**
   * Stores domain records, offline sync outbox, job queue state, and geolocation batches.
   * **WAL (Write-Ahead Logging) Mode enabled** so background geolocation and background jobs can write concurrently while UI threads read without lock contention.
   * **Reactive Queries:** Exposes observable streams. When a background job updates a record in SQLite, any open UI screen refreshes automatically.
   * **Versioned Migrations:** Automated migration scripts tested in CI.
2. **Key-Value Preferences:** Fast, async storage for user settings (selected `themeId`, last sync timestamp, onboarding flags).
3. **Secure Vault:** Hardware-backed encrypted storage (iOS Keychain / Android Keystore) for Auth Refresh Tokens, API secrets, and the **Database Encryption Key** (for SQLCipher at-rest encryption).
4. **File / Blob Cache:** Managed directory with deterministic LRU eviction and max-size caps.

---

### 3.6. Background Geolocation Engine (`:core:location`)
Background tracking is battery-sensitive and tightly restricted by modern OSes. It must operate independently of the UI lifecycle.

```text
[OS Location APIs] ---> [Noise & Sanity Filter] ---> [Batch Buffer] ---> [SQLite (:core:persistence)]
(Fused/CoreLocation)    (Drop low accuracy,          (Flush every N           |
                         impossible speeds,           points or T sec)        |
                         duplicate coords)                                    v
                                                                   [Triggers :core:jobs]
                                                                   (SyncLocationBatchJob)
```

* **Tracking Modes (Policy-driven from `:domain`):**
  * `PASSIVE`: Geofencing & significant location changes only (near-zero battery drain).
  * `BALANCED`: Periodic updates optimized for city-block accuracy.
  * `HIGH_ACCURACY`: Continuous GPS via OS Foreground Service (Android) / Background Location Mode (iOS) with persistent notification.
* **Resilience Mechanics:**
  * **Permission & Hardware State Machine:** Continuously tracks `PermissionStatus` (`Denied`, `ForegroundOnly`, `Always`, `PreciseDisabled`) and OS power states (Battery Saver / Low Power Mode) and surfaces actionable prompts to `:feature:*` via `:domain`.
  * **Zero Data Loss:** Locations are written straight to `:core:persistence` inside a headless service/isolate. Even if the user kills the app UI or loses internet for 3 days, coordinates accumulate safely offline until synced.

---

### 3.7. Background Task & Job Orchestrator (`:core:jobs`)
Creating, scheduling, and monitoring background work should feel declarative and observable.

#### A. Declarative Job Contract
```typescript
interface JobConstraints {
  requiresNetwork: "NONE" | "ANY" | "UNMETERED";
  requiresCharging: boolean;
  requiresBatteryNotLow: boolean;
}

interface RetryPolicy {
  strategy: "EXPONENTIAL_BACKOFF" | "LINEAR" | "NONE";
  initialDelayMs: number;
  maxAttempts: number;
}

interface JobDefinition<Payload> {
  readonly jobType: string;           // e.g., "SYNC_LOCATIONS", "PURGE_CACHE"
  readonly payload: Payload;
  readonly uniquenessPolicy: "KEEP_EXISTING" | "REPLACE" | "APPEND";
  readonly constraints: JobConstraints;
  readonly retryPolicy: RetryPolicy;
}
```

#### B. Execution & Persistence Architecture
1. **Persistent Job Store:** Every enqueued job is persisted in `:core:persistence` *before* handing off to the OS scheduler (WorkManager on Android, BGTaskScheduler on iOS, Service Worker/Queue on Web). Jobs survive device reboots and OS kills.
2. **Handler Registry (Wired in `:app` / `:data`):** Maps `jobType` strings to concrete `JobHandler` implementations that invoke `:domain` Use Cases.
3. **Dead-Letter Queue (DLQ):** If a job exceeds `maxAttempts` or hits a non-retryable error (e.g., `400 Bad Request` or `BusinessError`), it moves to `DEAD_LETTER` state and emits a structured `AppError` to `:core:telemetry`.

#### C. Real-Time Monitoring (`JobMonitor`)
Any screen (e.g., a Sync Status banner or a Diagnostics Job Inspector) can observe live execution without knowing how OS workers function:
```typescript
enum JobState { QUEUED, RUNNING, SUCCEEDED, RETRYING, FAILED, DEAD_LETTER }

interface JobSnapshot {
  jobId: string;
  jobType: string;
  state: JobState;
  progress: number;       // 0.0 to 1.0
  statusMessage?: string; // e.g., "Uploading 45/120 locations..."
  attemptCount: number;
  lastError?: AppError;
  nextScheduledRun?: Timestamp;
}

// Exposed through :domain port -> consumed by :feature:* ViewModels
interface JobMonitorPort {
  observeJob(jobId: string): Observable<JobSnapshot>;
  observeActiveJobs(): Observable<JobSnapshot[]>;
  observeHistory(limit: number): Observable<JobSnapshot[]>;
}
```

---

## 4. Essential Capabilities for a Modern Professional App

Beyond your explicit list, a robust production app needs these foundational modules to stay safe, fast, and flexible in the wild:

### 1. Offline-First Outbox & Conflict Resolution (`:data` + `:core:sync`)
* **Outbox Pattern:** User mutations (form submissions, edits) write immediately to the local DB with `syncStatus = PENDING` and an **Idempotency Key (UUID)**, then enqueue a sync job in `:core:jobs`.
* **Conflict Resolution Strategy:** Explicit policy per entity (`SERVER_WINS`, `CLIENT_WINS`, or `FIELD_LEVEL_MERGE` using timestamps/version vectors).

### 2. Resilient Networking (`:core:network`)
* **Token Refresh Mutex:** If 5 concurrent requests fail with `401 Unauthorized`, a single mutex pauses all 5, refreshes the OAuth token once, updates Secure Vault, and replays all 5 cleanly.
* **Certificate Pinning & Kill-Switch:** Configurable SSL pinning with backup pins and remote rotation capability.

### 3. Feature Flags & Remote Config (`:core:config`)
* **Decoupled Releases:** Ship dark code behind flags. Toggle features remotely for % rollouts or specific user cohorts.
* **Operational Kill Switches:** Ability to remotely throttle background geolocation frequency or disable a misbehaving background job if an emergency arises in production.

### 4. Security & Privacy Compliance (`:core:security`)
* **Biometric Gate:** Unified wrapper over FaceID/TouchID/BiometricPrompt.
* **App Switcher Privacy:** Automatically overlays a branded blur screen when backgrounded so sensitive user/location data isn't captured in OS multitasking snapshots.
* **Account Wipe Orchestration (`ClearSessionUseCase`):** Atomic wipe of Secure Vault, SQLite tables, file cache, active background jobs, and OS location listeners on logout.

### 5. Accessibility (a11y) & Internationalization (i18n)
* Enforced at the `:ui-kit` boundary: minimum touch targets (44x44pt / 48x48dp), dynamic text scaling up to 200%, RTL layout mirroring, and mandatory screen-reader semantic labels in component APIs.

### 6. Built-In Diagnostics & Developer Drawer (Debug/Internal Builds)
* Shake device or secret tap opens an internal diagnostics overlay wired to your core modules:
  * Live Theme Switcher & Token Inspector
  * Live Background Job Monitor & "Force Trigger Job" buttons
  * Mock Geolocation Injector (replay GPX routes)
  * Local Telemetry/Error Log Viewer & Export button

---

## 5. Maintainability, Governance & Testing Strategy

Architecture erodes without automated enforcement. Keep the codebase clean over years with these practices:

### A. Automated Boundary Enforcement (Architectural Fitness Functions)
Configure build-tool lint rules (e.g., Gradle module visibility / Detekt / ESLint `nx/enforce-module-boundaries` / Dart `custom_lint`) in CI to **fail the build** if:
* `:domain` imports anything from `:data`, `:ui-kit`, or OS SDKs.
* `:feature:A` imports `:feature:B`.
* `:feature:*` directly imports `:core:persistence` or `:core:network`.

### B. Testing Pyramid Mapped to Modules
| Module Layer | Test Type | Execution Speed | Coverage Target |
| :--- | :--- | :--- | :--- |
| **`:domain`** | Pure Unit Tests (Fake ports) | < 1ms / test | **90–100%** (All business rules & error cases) |
| **`:ui-kit`** | Visual Snapshot / Golden Tests (Light, Dark, RTL, Large Font) | Fast | **100%** of Design System components |
| **`:data` / `:core:*`** | Integration Tests (In-memory SQLite + Mock HTTP Server) | Medium | Critical sync, migration, & retry paths |
| **`:feature:*`** | ViewModel State Tests + Component Interaction Tests | Fast | All state transitions & error states |
| **`:app`** | End-to-End Smoke Tests (Critical user journeys) | Slow | Core happy paths (Login, Location, Sync) |

### C. Scaffolding & Boilerplate Elimination
Maintain a simple CLI template generator (`scripts/create-feature.sh` or Mason/Plop/Hygen) so creating a new `:feature:<name>` or `:core:jobs` handler takes 5 seconds and guarantees 100% consistency across the team.

---

## 6. Recommended Tech Stack Implementation Mapping

Here is how this exact blueprint maps cleanly onto today's leading app ecosystems:

| Blueprint Module | Kotlin / KMP (Android & iOS) | Flutter (Dart) | React Native / TypeScript | Swift (iOS Modular SPM) |
| :--- | :--- | :--- | :--- | :--- |
| **Monorepo / Modules** | Gradle Multi-module (`include(":domain")`) | Melos + Dart workspace packages | Turborepo / Nx + Yarn/pnpm workspaces | Swift Package Manager (Local packages) |
| **`:domain` / UDF** | Pure Kotlin + Coroutines `Flow` | Pure Dart + `Bloc` / `Riverpod` | Pure TS + `Zustand` / `Redux Toolkit` | Pure Swift + `AsyncSequence` / `TCA` |
| **`:ui-kit` & Themes** | Jetpack Compose + `CompositionLocal` | Flutter `ThemeExtension` + Widgetbook | Restyle / Tamagui + Storybook | SwiftUI + `@Environment` ThemeTokens |
| **`:core:persistence`** | SQLDelight / Room + DataStore + EncryptedPrefs | Drift (SQLite) + `flutter_secure_storage` | WatermelonDB / OP-SQLite + MMKV + Keychain | SwiftData / GRDB + KeychainAccess |
| **`:core:network`** | Ktor Client / Retrofit + OkHttp | Dio + Interceptors | Axios / TanStack Query + Fetch | URLSession / Alamofire |
| **`:core:location`** | FusedLocationProvider / CLLocationManager | `geolocator` / Native Channel + Foreground Svc | `react-native-background-geolocation` | `CLLocationManager` (Background mode) |
| **`:core:jobs`** | WorkManager (Android) / BGTask (iOS) | `workmanager` + Persistent Isolate | Native Headless JS / `react-native-background-fetch` | `BGTaskScheduler` |
| **`:core:telemetry`** | Timber + Sentry / Crashlytics + OTel | Sentry / Firebase Crashlytics + `talker` | Sentry + OpenTelemetry JS | SwiftLog + Sentry / Crashlytics |
| **DI (`:app`)** | Koin / Hilt / Kotlin-Inject | `get_it` + `injectable` / Riverpod | InversifyJS / TSyringe / Factory Root | Swift Dependency Container / Factory |

### Recommended First Implementation Steps
1. **Scaffold the Workspace & Enforce Rules:** Create `:core:foundation`, `:domain`, `:ui-kit`, and `:app` first, and set up module boundary checks in CI.
2. **Build the Design System & Error Taxonomy early:** Implement `AppError`, `Logger`, and `ThemeRegistry` before building features—retrofitting these later is expensive.
3. **Wire the SSOT + Job Pipeline with 1 Vertical Slice:** Implement background location capture -> SQLite storage -> Background Job upload -> UI Job Monitor for a single record type to validate the entire architecture end-to-end.

---

## 7. Implementation Status (Android template, Dec 2026)

Implemented in this repo, following §§1–3 with the Kotlin/Compose column:

| Module | Contents |
| :--- | :--- |
| `:core:foundation` | `Result`/`AppResult`, `AppError` taxonomy, `Logger`, `Clock`, `DispatcherProvider` (pure JVM) |
| `:domain` | Media/camera/permission/network/location/remote/settings/survey models, ports and use cases; zero Android types |
| `:core:permissions` | Runtime-permission status (CAMERA, foreground LOCATION_FINE/COARSE), rationale mapping matrix, resume-aware flows |
| `:core:files` | Private-storage file store (`filesDir/media`, `filesDir/survey`, `filesDir/tmp`), atomic promote, size caps, path guard |
| `:core:persistence` | Room (`media.db`, WAL, exported schema) + DataStore camera prefs and user preferences (theme mode/id, onboarding) |
| `:core:telemetry` | Concrete `Logger`: PII scrubber, breadcrumb ring buffer, console + bounded in-memory + rotating-file sinks under `filesDir/logs`; throwables recorded as class names only |
| `:core:remote` | HTTP client layer (Retrofit + OkHttp, kotlinx-serialization) behind the domain `RemoteFilePort`: offline fail-fast, bearer auth + single-flight 401 refresh, redacted logging, typed `AppError.Network` mapping, upload/download stream helpers — the template's only `INTERNET` holder |
| `:core:camera` | CameraX controller (domain `CameraPort`) + Compose `CameraPreview` widget |
| `:core:notifications` | App-wide notification queue: `UiText` (Res/PluralRes/Raw) copy model, `NotificationCenter` (bounded FIFO toast/snackbar/dialog queues, configurable actions with exactly-once callbacks, suspend or fire-and-forget APIs), platform `android.widget.Toast` presenter; rendered by `:app`'s `NotificationHost`. Features depend on it as with `:core:camera`'s widget (documented DAG exception) |
| `:core:clipboard` | Platform `ClipboardManager` behind the foundation `ClipboardPort` (plain-text copy/read/clear, exception-contained; port lives in `:core:foundation` with `Logger`/`Clock`) |
| `:core:network` | Connectivity observation only: `ConnectivityManager` default-network callbacks behind the domain `NetworkPort` (`NetworkState` Flow: connected/validated-internet/metered/transport) + `ObserveNetworkUseCase`; system-Settings deep-link is the only radio "control" Android allows. Sends nothing itself; `INTERNET` is held solely by `:core:remote` |
| `:core:location` | Foreground-only GPS via platform `LocationManager` (no Play Services) behind the domain `LocationPort` (`current`/`updates`/`lastKnown`/`isEnabled`, priority+timeout `LocationRequest`, typed `AppResult` failures) + `GetCurrentLocationUseCase`/`ObserveLocationUpdatesUseCase`; permission status via `:domain` `PermissionPort` (`LOCATION_FINE`/`COARSE`). No background location/FGS, nothing persisted by the port |
| `:data` | `MediaRepositoryImpl`: keeps Room rows and private files consistent (register/import/delete/prune); `RemoteFileRepository` over `:core:remote`; in-memory FieldSync session/survey slice behind domain ports |
| `:ui-kit` | Full Material3 design system: complete light/dark color schemes, typography + shape + spacing tokens, curated `Icons`, and opinionated wrappers for the Material3 catalog under their plain Material names (buttons/FABs/segmented, text fields, selection, chips, cards/surfaces, scaffold/top/bottom app bars, navigation bar/rail/drawer/tabs, dialogs/bottom sheet, snackbar, progress incl. expressive wavy/loading, menus/exposed dropdown, search bars, date/time pickers, carousel, pull-to-refresh, tooltips, swipe-to-dismiss), app states, Coil `Image`. Inside `:ui-kit` implementations refer to the real Material3 components via `Material*`-aliased imports. `:app`/`:feature:*` must not import Material3 or icons directly (enforced by `verifyUiKitOnly`; foundation layout APIs exempt) |
| `:feature:media` | Home grid (Photo Picker import), CameraX screen (permission state machine), Detail/delete; MVI/UDF. Routes registered in `:app`; FieldSync is the production entry, debug builds can start at media via the `EXTRA_START_AT_MEDIA` intent extra (E2E harness) |
| `:feature:fieldsync` | FieldSync pages (sign-in / surveys / new survey / detail / guidelines + alerts sheet) on `:ui-kit` only, over the in-memory `:data` slice; the current `:app` entry |
| `:feature:settings` | Settings page (persisted theme mode/id, onboarding flag) on `:ui-kit`; reached from the alerts sheet |
| `:app` | Composition root: Koin bindings, Navigation3 host, edge-to-edge shell, app-wide `NotificationHost` |

### Privacy contract (non-negotiable)

* **All app-generated files — photos included — live only in private internal
  storage** (`context.filesDir`). No external/public storage, no MediaStore
  writes, no `FileProvider`, no share/export intents. Users and other apps
  cannot access these files outside the app.
* `android:allowBackup="false"` **and** `dataExtractionRules` excluding every
  domain from cloud backup and device transfer.
* Runtime permissions: `CAMERA` and foreground location
  (`ACCESS_FINE/COARSE_LOCATION`, `:core:location` only — never background
  location); `ACCESS_NETWORK_STATE` is the normal install-time permission
  behind `:core:network` observation. `INTERNET` is held solely by
  `:core:remote` (cleartext refused app-wide by `network_security_config`);
  nothing transmits unless a caller explicitly invokes `RemoteFilePort`.
  Browsing/selecting images uses the
  system Photo Picker (`PickVisualMedia`, permission-free, `GetContent`
  fallback pre-API 33) and imported bytes are copied into private storage
  immediately; the original in the user's gallery is never referenced again.

### Documented deviation

Section 1 rule 3 ("features never depend on concrete `:core:*` infra") is
relaxed for presentation infrastructure only: `:feature:media` depends on
`:core:camera` to compose `CameraPreview` (a bound `PreviewView` cannot live
in `:ui-kit` without dragging CameraX into the design system), and features
depend on `:core:notifications` for the app-wide toast/snackbar/dialog queue
(a `NotificationCenter` port; rendering stays in `:app` + `:ui-kit`). All
capture operations still flow feature → ViewModel → use case → `:domain` port,
and `:domain`/`:data` never reference notification types (features map
`AppError` to `UiText`).

### Toolchain notes

* Gradle wrapper is pinned (9.9.3); AGP 9.5.3 requires it (9.3.1 fails with
  `NoClassDefFoundError: ProjectTypeBinding`).
* AGP 9.5 provides built-in Kotlin support — do **not** apply
  `org.jetbrains.kotlin.android`. Compose modules apply
  `org.jetbrains.kotlin.plugin.compose`.
* Pure-JVM modules pin `jvmToolchain(17)`; the Foojay resolver in
  `settings.gradle.kts` auto-provisions JDK 17 where absent.
* Compose BOM 2026.12 requires `compileSdkMinor = 1` (Android 37.1).