// Top-level build file: plugin versions only (apply=false) + repo-wide
// verification tasks.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

/**
 * Enforces the blueprint §1 module DAG mechanically (the contract previously
 * held only by manual audit). Parses every module's `project("...")`
 * dependencies and fails on any edge outside the allowlist below.
 * Test-only edges are allowlisted separately (:data's androidTest uses the
 * real AppFileStore). Run in CI: `./gradlew verifyModuleDag`.
 */
tasks.register("verifyModuleDag") {
    group = "verification"
    description = "Fails when a module dependency violates the blueprint DAG allowlist."
    // Parses build scripts at execution time; not config-cache serializable.
    notCompatibleWithConfigurationCache("Reads and parses module build files at execution time.")

    val allowedMain = mapOf(
        ":core:foundation" to emptySet<String>(),
        ":domain" to setOf(":core:foundation"),
        ":ui-kit" to emptySet(),
        ":core:permissions" to setOf(":core:foundation", ":domain"),
        ":core:files" to setOf(":core:foundation", ":domain"),
        ":core:persistence" to setOf(":core:foundation", ":domain"),
        ":core:camera" to setOf(":core:foundation", ":domain"),
        // Presentation infra (toast/snackbar/dialog queue): features depend
        // on it exactly like :core:camera's preview widget — ViewModels need
        // to raise notifications without a Context or screen-local host.
        ":core:notifications" to setOf(":core:foundation"),
        ":core:clipboard" to setOf(":core:foundation"),
        // Device-state infra behind domain ports (like :core:permissions):
        // features/ViewModels observe Flow state, never ConnectivityManager/
        // LocationManager or a Context.
        ":core:network" to setOf(":core:foundation", ":domain"),
        ":core:location" to setOf(":core:foundation", ":domain"),
        // Logging pipeline: foundation port only, like :core:clipboard.
        ":core:telemetry" to setOf(":core:foundation"),
        // HTTP client layer (Retrofit/OkHttp) behind domain ports: consumes
        // NetworkPort + AccessTokenPort, never the other way round.
        ":core:remote" to setOf(":core:foundation", ":domain"),
        ":data" to setOf(":core:foundation", ":domain", ":core:persistence", ":core:remote"),
        ":feature:media" to setOf(":core:foundation", ":domain", ":ui-kit", ":core:camera", ":core:notifications", ":core:clipboard"),
        ":feature:fieldsync" to setOf(":core:foundation", ":domain", ":ui-kit", ":core:notifications", ":core:clipboard"),
        ":feature:settings" to setOf(":core:foundation", ":domain", ":ui-kit", ":core:notifications"),
        ":app" to setOf(
            ":core:foundation", ":domain", ":ui-kit", ":core:permissions",
            ":core:files", ":core:persistence", ":core:camera", ":core:notifications", ":core:clipboard",
            ":core:network", ":core:location", ":core:telemetry", ":core:remote",
            ":data", ":feature:media",
            ":feature:fieldsync", ":feature:settings",
        ),
    )
    // Test-classpath-only edges (documented, intentional).
    val allowedTestOnly = mapOf(":data" to setOf(":core:files"))

    doLast {
        // Positional and named-path forms, with either quote style.
        val projectDep = Regex("""project\(\s*(?:path\s*=\s*)?["']([^"']+)["']\s*\)""")
        // Only the two test configurations are test edges. Every other
        // configuration (including debug/release/testFixtures variants)
        // fails closed as a main edge instead of being silently ignored.
        val testConfiguration = Regex("""\b(androidTestImplementation|testImplementation)\b""")
        val violations = mutableListOf<String>()
        // Capture EVERY quoted module in EVERY include(...) call —
        // multi-arg `include(":a", ":b")` and multi-line calls included —
        // or a smuggled module would never enter includedModules and
        // its build file would never be scanned below.
        val settingsText = file("settings.gradle.kts").readLines()
            .joinToString("\n") { it.substringBefore("//") }
        val quotedModule = Regex("""["']([^"']+)["']""")
        val includedModules = Regex("""include\((.*?)\)""", RegexOption.DOT_MATCHES_ALL)
            .findAll(settingsText)
            .flatMap { quotedModule.findAll(it.groupValues[1]) }
            .map { it.groupValues[1] }
            .toSet()
        for (module in includedModules - allowedMain.keys) {
            violations += "$module is included but has no DAG allowlist entry"
        }
        for (module in allowedMain.keys - includedModules) {
            violations += "$module has a stale DAG allowlist entry but is not included"
        }
        for ((module, allowed) in allowedMain) {
            val buildFile = file(module.removePrefix(":").replace(':', '/') + "/build.gradle.kts")
            check(buildFile.exists()) { "Missing build file for $module: $buildFile" }
            val mainDeps = mutableSetOf<String>()
            val testDeps = mutableSetOf<String>()
            fun scanDeps(text: String) {
                val isTestEdge = testConfiguration.containsMatchIn(text)
                for (match in projectDep.findAll(text)) {
                    (if (isTestEdge) testDeps else mainDeps) += match.groupValues[1]
                }
            }
            // Per-line scan with a rolling buffer: a dependency split
            // across lines (`implementation(\n project(":x")\n)`) must not
            // slip past — accumulate until the closing paren lands, then
            // classify by the configuration keyword on the first line.
            var pending: String? = null
            for (rawLine in buildFile.readLines()) {
                // Strip // line comments first so a commented-out
                // dependency cannot false-positive (or mask real edges).
                val stripped = rawLine.substringBefore("//")
                val text = pending?.let { "$it $stripped" } ?: stripped
                val openIndex = text.indexOf("project(")
                if (openIndex >= 0 && text.indexOf(')', openIndex) < 0) {
                    pending = text
                    continue
                }
                pending = null
                scanDeps(text)
            }
            pending?.let(::scanDeps)
            for (dep in mainDeps - allowed) {
                violations += "$module -> $dep (not in DAG allowlist)"
            }
            val permittedTest = allowed + (allowedTestOnly[module] ?: emptySet())
            for (dep in testDeps - permittedTest) {
                violations += "$module -> $dep (test-only edge not in DAG allowlist)"
            }
        }
        check(violations.isEmpty()) {
            "Module DAG violations:\n" + violations.joinToString("\n")
        }
        println("verifyModuleDag: OK (${allowedMain.size} modules within blueprint DAG)")
    }
}

/**
 * Enforces the ":ui-kit is the only Compose component library" rule:
 * `:app` and every `:feature:*` module's MAIN sources must not import
 * Material3 or Material icons directly — all components come from the
 * opinionated wrappers (plain Material names) in `:ui-kit`. Foundation layout/modifier
 * APIs (`androidx.compose.foundation`, `androidx.compose.ui.*`) stay
 * allowed (idiomatic Compose, carries no visual design), as does
 * `:core:camera`'s `CameraPreview` (the documented CameraX exception).
 * Test sources are exempt (they assert on ui-test semantics, not design).
 * Run in CI: `./gradlew verifyUiKitOnly`.
 */
tasks.register("verifyUiKitOnly") {
    group = "verification"
    description = "Fails when app/feature main sources import Material3/icons outside :ui-kit."
    notCompatibleWithConfigurationCache("Reads source files at execution time.")

    doLast {
        val forbidden = Regex("""androidx\.compose\.material3\.|androidx\.compose\.material\.icons\.""")
        val mainRoots = mutableListOf(file("app/src/main"))
        file("feature").listFiles()?.filter { it.isDirectory }?.forEach { featureDir ->
            mainRoots += File(featureDir, "src/main")
        }
        val violations = mutableListOf<String>()
        for (root in mainRoots) {
            if (!root.exists()) continue
            for (source in root.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
                source.readLines().forEachIndexed { index, rawLine ->
                    val line = rawLine.substringBefore("//")
                    if (forbidden.containsMatchIn(line)) {
                        val rel = source.path.removePrefix(rootProject.projectDir.path + "/")
                        violations += "$rel:${index + 1}: ${line.trim()}"
                    }
                }
            }
        }
        check(violations.isEmpty()) {
            "Direct Material3/icons usage outside :ui-kit (use the :ui-kit components):\n" +
                violations.joinToString("\n")
        }
        println("verifyUiKitOnly: OK (no direct Material3/icons imports in app/feature main sources)")
    }
}

/**
 * Enforces the design-token contract behind "the theme can switch
 * without touching components or features":
 *  - `:app` / `:feature:*` / `:core:camera` main sources must not use
 *    raw hex colours, dp/sp literals, the raw `Palette`, raw
 *    composition locals, or `MaterialTheme` — all values come from
 *    `:ui-kit` tokens (`Theme.*`, component enums, `Spacing`).
 *  - `:ui-kit` components must not use raw hex, `Palette`, or
 *    `MaterialTheme.` directly; dp/sp literals are allowed only for
 *    the documented component-tier geometry in the allowlist below
 *    (border strokes, window-size breakpoints, placeholder/preview
 *    geometry, stitch-spec one-offs already commented at the site).
 *  - Hex may live only in `theme/Theme.kt` (the reference palette +
 *    bundled Breeze specs); new brand token sheets quote hex as
 *    `Color(0x…)` in `:app`, which is the composition root — feature
 *    code still may not.
 * Run in CI: `./gradlew verifyDesignTokens`.
 */
tasks.register("verifyDesignTokens") {
    group = "verification"
    description = "Fails on raw hex/dp/Palette/MaterialTheme usage outside the design tokens."
    notCompatibleWithConfigurationCache("Reads source files at execution time.")

    doLast {
        val violations = mutableListOf<String>()
        val hex = Regex("""\bColor\(0x""")
        val dpLiteral = Regex("""\b\d+(\.\d+)?\.(dp|sp)\b""")
        val palette = Regex("""\bPalette\.""")
        val materialTheme = Regex("""\bMaterialTheme\b""")
        val rawLocal = Regex("""\b(LocalSpacing|LocalStatusColors|LocalMotion)\b""")
        // Documented component-tier geometry (see site comments):
        // border/elevation strokes, Material window-size breakpoints,
        // the checkbox check-box radius, carousel caller-overridable
        // default widths, and stitch-spec one-offs in States/Display/
        // FieldInputs. Anything new must be tokenized instead.
        val componentDpAllowlist = listOf(
            Regex("""maxWidth < \d+\.dp ->"""),
            Regex("""BorderStroke\("""),
            Regex("""^\s*1\.dp,"""),
            Regex("""defaultElevation"""),
            Regex("""width = if \(.*\) \d+(\.\d+)?\.dp else"""),
            Regex("""width = 1\.5\.dp,"""),
            Regex("""RoundedCornerShape\(6\.dp\)"""),
            Regex("""(preferredItemWidth|itemWidth): Dp ="""),
            Regex("""targetValue = if \(visible\) 4\.dp else 0\.dp"""),
            Regex("""animatedBlurRadius > 0\.dp"""),
            Regex("""widthIn\(max = 280\.dp\)"""),
            Regex("""\.size\(44\.dp\)"""),
            Regex("""widthIn\(min = 140\.dp\)"""),
            Regex("""\.size\(32\.dp\)"""),
            Regex("""size\(height = 2\.dp, width = 0\.dp\)"""),
            Regex("""\.height\(38\.dp\)"""),
        )
        // Skeleton placeholder geometry is component-local by design.
        val dpAllowlistFiles = setOf("Skeleton.kt")

        fun scan(root: File, kind: String) {
            if (!root.exists()) return
            for (source in root.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
                val rel = source.path.removePrefix(rootProject.projectDir.path + "/")
                // Component files are scanned by the "component" pass;
                // the theme-definitions pass covers theme/ only.
                if (kind == "theme-definitions" && rel.contains("/component/")) continue
                // Preview scope is brace-tracked: suppression applies only
                // inside the @Preview function body. (The previous latch
                // never reset, silently disabling dp checks for the rest
                // of any file containing a preview.)
                var inPreview = false
                var previewBaseDepth = 0
                var previewEntered = false
                var braceDepth = 0
                source.readLines().forEachIndexed { index, rawLine ->
                    val line = rawLine.substringBefore("//")
                    if (line.contains("@Preview")) {
                        inPreview = true
                        previewBaseDepth = braceDepth
                        previewEntered = false
                    }
                    fun bad(rule: String) {
                        violations += "$rel:${index + 1} [$rule] ${line.trim()}"
                    }
                    when (kind) {
                        "theme-definitions" -> {
                            // Only Theme.kt (reference palette + Breeze
                            // specs) may quote hex/dp token values.
                            if (!rel.endsWith("theme/Theme.kt")) {
                                if (hex.containsMatchIn(line)) bad("raw hex outside Theme.kt")
                                if (dpLiteral.containsMatchIn(line) && !inPreview) bad("dp/sp literal")
                                if (palette.containsMatchIn(line)) bad("Palette")
                            }
                        }
                        "component" -> {
                            if (hex.containsMatchIn(line)) bad("raw hex in component")
                            if (palette.containsMatchIn(line)) bad("Palette in component")
                            if (Regex("""\bMaterialTheme\.""").containsMatchIn(line)) bad("MaterialTheme in component")
                            if (dpLiteral.containsMatchIn(line) && !inPreview &&
                                source.name !in dpAllowlistFiles &&
                                componentDpAllowlist.none { it.containsMatchIn(line) }
                            ) bad("dp/sp literal in component (tokenize it)")
                        }
                        else -> {
                            if (hex.containsMatchIn(line)) bad("raw hex")
                            if (palette.containsMatchIn(line)) bad("Palette")
                            if (materialTheme.containsMatchIn(line)) bad("MaterialTheme")
                            if (rawLocal.containsMatchIn(line)) bad("raw composition local")
                            if (dpLiteral.containsMatchIn(line) && !inPreview) bad("dp/sp literal")
                        }
                    }
                    braceDepth += line.count { it == '{' } - line.count { it == '}' }
                    if (inPreview) {
                        if (braceDepth > previewBaseDepth) {
                            previewEntered = true
                        } else if (previewEntered && braceDepth <= previewBaseDepth) {
                            inPreview = false
                        }
                    }
                }
            }
        }

        val consumerRoots = mutableListOf(file("app/src/main"), file("core/camera/src/main"))
        file("feature").listFiles()?.filter { it.isDirectory }?.forEach { featureDir ->
            consumerRoots += File(featureDir, "src/main")
        }
        consumerRoots.forEach { scan(it, "consumer") }
        scan(file("ui-kit/src/main/kotlin/com/template/uikit/component"), "component")
        scan(file("ui-kit/src/main"), "theme-definitions")

        check(violations.isEmpty()) {
            "Design-token violations (use Theme.* tokens / add a token in :ui-kit):\n" +
                violations.joinToString("\n")
        }
        println("verifyDesignTokens: OK (no raw hex/dp/Palette/MaterialTheme outside the tokens)")
    }
}

// Wire the architecture gates into every module's `check` so a local
// `./gradlew build` cannot silently skip them (CI also lists them
// explicitly as belt-and-braces). The tasks are marked
// notCompatibleWithConfigurationCache above; depending on them from
// `check` simply discards the configuration-cache entry for the build.
subprojects {
    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(
            rootProject.tasks.named("verifyModuleDag"),
            rootProject.tasks.named("verifyUiKitOnly"),
            rootProject.tasks.named("verifyDesignTokens"),
        )
    }
}

// Reproducible builds: lock every configuration in every module. The
// committed gradle.lockfile per project pins transitive resolutions
// (direct versions already live in the version catalog); regenerate
// with `./gradlew dependencies --write-locks` after catalog changes.
// Root/settings plugin classpaths are NOT lockfile-covered: the root
// project declares no resolvable configurations of its own and
// Gradle's settings locking writes only an empty catalog entry —
// both the version-catalog plugin versions and the settings foojay
// plugin are pinned by exact version instead. (settings-gradle
// .lockfile is gitignored so the empty generated file is never
// committed as fake coverage.)
subprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}
