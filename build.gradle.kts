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
        // Strips // comments outside string/char literals and counts parens
        // only in Kotlin syntax, so URLs/parentheses inside strings cannot
        // desynchronize statement boundaries in the dependency scanner.
        class LineScanner {
            private var inRawString = false
            private var inString = false
            private var escaped = false
            private var inBlockComment = false

            fun scan(rawLine: String): Pair<String, Int> {
                val out = StringBuilder(rawLine.length)
                var parenDelta = 0
                var index = 0
                while (index < rawLine.length) {
                    if (inBlockComment) {
                        if (rawLine.startsWith("*/", index)) {
                            inBlockComment = false
                            index += 2
                        } else {
                            index++
                        }
                        continue
                    }
                    if (inRawString) {
                        if (rawLine.startsWith("\"\"\"", index)) {
                            inRawString = false
                            out.append("\"\"\"")
                            index += 3
                        } else {
                            out.append(rawLine[index])
                            index++
                        }
                        continue
                    }
                    if (inString) {
                        val char = rawLine[index++]
                        out.append(char)
                        if (escaped) {
                            escaped = false
                        } else if (char == '\\') {
                            escaped = true
                        } else if (char == '"') {
                            inString = false
                        }
                        continue
                    }
                    if (rawLine.startsWith("\"\"\"", index)) {
                        inRawString = true
                        out.append("\"\"\"")
                        index += 3
                        continue
                    }
                    val char = rawLine[index]
                    when {
                        char == '"' -> {
                            inString = true
                            out.append(char)
                            index++
                        }
                        char == '\'' -> {
                            // Character literal; copy it whole so parentheses
                            // inside (for example '(') stay inert.
                            out.append(char)
                            index++
                            if (index < rawLine.length) {
                                if (rawLine[index] == '\\' && index + 1 < rawLine.length) {
                                    out.append(rawLine[index])
                                    out.append(rawLine[index + 1])
                                    index += 2
                                } else {
                                    out.append(rawLine[index])
                                    index++
                                }
                            }
                            if (index < rawLine.length && rawLine[index] == '\'') {
                                out.append('\'')
                                index++
                            }
                        }
                        char == '/' && index + 1 < rawLine.length && rawLine[index + 1] == '/' -> {
                            break
                        }
                        char == '/' && index + 1 < rawLine.length && rawLine[index + 1] == '*' -> {
                            inBlockComment = true
                            index += 2
                        }
                        else -> {
                            if (char == '(') parenDelta++
                            else if (char == ')') parenDelta--
                            out.append(char)
                            index++
                        }
                    }
                }
                // Ordinary double-quoted strings cannot span lines in Kotlin.
                inString = false
                escaped = false
                return out.toString() to parenDelta
            }
        }

        // Positional and named-path forms, with either quote style. Trailing
        // arguments (project(":x", configuration = "default")) are accepted
        // as the same literal edge. Anything else project-shaped is caught
        // fail-closed by the non-literal check in scanDeps below.
        val projectDep = Regex("""project\(\s*(?:path\s*=\s*)?["']([^"']+)["']\s*(?:,[^)]*)?\)""")
        val projectCall = Regex("""\bproject\s*\(""")
        val quotedLiteral = Regex("\"[^\"]*\"|'[^']*'")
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
        val includeCalls = Regex("""include\((.*?)\)""", RegexOption.DOT_MATCHES_ALL)
            .findAll(settingsText)
            .toList()
        // Fail closed: include(someVar) would otherwise smuggle a module
        // past the scan entirely (its build file is never parsed).
        for (call in includeCalls) {
            if (!quotedModule.containsMatchIn(call.groupValues[1])) {
                violations += "settings.gradle.kts: non-literal include(...) argument: ${call.value.take(80)}"
            }
        }
        if (Regex("""\bincludeBuild\s*\(""").containsMatchIn(settingsText)) {
            violations += "settings.gradle.kts: includeBuild(...) is outside the module DAG scan"
        }
        if (Regex("""\bdependencySubstitution\b""").containsMatchIn(settingsText)) {
            violations += "settings.gradle.kts: dependencySubstitution is outside the module DAG scan"
        }
        val includedModules = includeCalls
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
                var literalCalls = 0
                for (match in projectDep.findAll(text)) {
                    literalCalls++
                    (if (isTestEdge) testDeps else mainDeps) += match.groupValues[1]
                }
                // Fail closed (pass 63): a project(...) call that is not a
                // quoted literal (variable, concatenation, template) cannot
                // be classified by regex — reject the statement instead of
                // silently missing the edge. Quoted contents are blanked
                // first so "project(" inside a string cannot false-trip.
                val blanked = quotedLiteral.replace(text, "\"\"")
                val totalCalls = projectCall.findAll(blanked).count()
                if (totalCalls > literalCalls) {
                    violations += "$module: non-literal project(...) dependency: ${text.take(120).trim()}"
                }
                // Dependency forms with no project edge and no lockfile
                // coverage are outside the DAG contract entirely.
                if (Regex("""\bfiles\s*\(""").containsMatchIn(blanked) ||
                    Regex("""\bflatDir\b""").containsMatchIn(blanked) ||
                    Regex("""\bmavenLocal\s*\(""").containsMatchIn(blanked)
                ) {
                    violations += "$module: unscanned dependency form (files(/flatDir/mavenLocal): ${text.take(120).trim()}"
                }
            }
            // Scan complete parenthesized statements, not isolated lines.
            // In particular, `testImplementation(` followed by
            // `project(":x")` on the next line must retain its test-only
            // classification; looking only for an unclosed `project(` loses
            // the configuration keyword and misclassifies it as a main edge.
            var pending: String? = null
            var parenDepth = 0
            val lineScanner = LineScanner()
            for (rawLine in buildFile.readLines()) {
                // Strip // comments with quote awareness so URLs such as
                // "https://" do not truncate the line and desynchronize
                // parenthesis tracking below.
                val (stripped, parenDelta) = lineScanner.scan(rawLine)
                val text = pending?.let { "$it $stripped" } ?: stripped
                parenDepth += parenDelta
                if (pending != null || parenDepth > 0) {
                    pending = text
                    if (parenDepth > 0) continue
                    scanDeps(text)
                    pending = null
                    parenDepth = 0
                } else {
                    scanDeps(text)
                    parenDepth = 0
                }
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
        // Whole-file scan (pass 63): per-line substring matching missed
        // line-split qualified names, was truncated by "//" inside string
        // literals, and ignored Java sources. String CONTENTS are blanked
        // first (so URLs/comments inside strings cannot truncate or hide
        // code), then // and /* */ comments are stripped, then a
        // whitespace-tolerant (multiline) pattern runs over the result.
        // Reflection into Material types is banned outright: there is no
        // legitimate Class.forName in a feature/app UI source.
        val forbidden = Regex("""androidx\s*\.\s*compose\s*\.\s*material3\s*\.|""" +
            """androidx\s*\.\s*compose\s*\.\s*material\s*\.\s*icons\s*\.|""" +
            """\bClass\s*\.\s*forName\s*\(""")
        // Linear scanner (regex blanking stack-overflowed on whole files):
        // blanks string/char literal contents and strips both comment
        // kinds in one pass, preserving newlines for line reporting.
        fun stripStringsAndComments(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            fun skipQuoted(quote: Char, raw: Boolean) {
                if (raw) {
                    val end = text.indexOf("\"\"\"", i + 3)
                    i = if (end < 0) text.length else end + 3
                } else {
                    i++
                    while (i < text.length) {
                        val c = text[i]
                        if (c == '\\') {
                            i += 2
                        } else if (c == quote) {
                            i++
                            break
                        } else if (c == '\n') {
                            break
                        } else {
                            i++
                        }
                    }
                }
                out.append("\"\"")
            }
            while (i < text.length) {
                when {
                    text.startsWith("\"\"\"", i) -> skipQuoted('"', raw = true)
                    text[i] == '"' -> skipQuoted('"', raw = false)
                    text[i] == '\'' -> skipQuoted('\'', raw = false)
                    text.startsWith("//", i) -> {
                        while (i < text.length && text[i] != '\n') i++
                    }
                    text.startsWith("/*", i) -> {
                        i += 2
                        while (i < text.length && !text.startsWith("*/", i)) {
                            if (text[i] == '\n') out.append('\n')
                            i++
                        }
                        i = (i + 2).coerceAtMost(text.length)
                    }
                    else -> {
                        out.append(text[i])
                        i++
                    }
                }
            }
            return out.toString()
        }
        val mainRoots = mutableListOf(file("app/src/main"))
        file("feature").listFiles()?.filter { it.isDirectory }?.forEach { featureDir ->
            mainRoots += File(featureDir, "src/main")
        }
        val violations = mutableListOf<String>()
        for (root in mainRoots) {
            if (!root.exists()) continue
            for (source in root.walkTopDown().filter {
                it.isFile && (it.extension == "kt" || it.extension == "java")
            }) {
                val raw = source.readText()
                val code = stripStringsAndComments(raw)
                val rel = source.path.removePrefix(rootProject.projectDir.path + "/")
                for (match in forbidden.findAll(code)) {
                    val lineNo = code.substring(0, match.range.first).count { it == '\n' } + 1
                    violations += "$rel:$lineNo: ${match.value.replace(Regex("""\s+"""), " ").take(100)}"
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
 *    bundled Breeze specs) — including for new brand token sheets,
 *    whose definitions belong in `:ui-kit` theme code; `:app` registers
 *    them without quoting raw hex (pass-63 comment correction: the
 *    consumer scan below bans hex in `:app` with no exception).
 * Run in CI: `./gradlew verifyDesignTokens`.
 */
tasks.register("verifyDesignTokens") {
    group = "verification"
    description = "Fails on raw hex/dp/Palette/MaterialTheme usage outside the design tokens."
    notCompatibleWithConfigurationCache("Reads source files at execution time.")

    doLast {
        val violations = mutableListOf<String>()
        // Pass-63 widening: uppercase 0X, space before '(', spaced/paren
        // dp forms ("16 .dp", "(16).dp"), the Dp(...) constructor, and any
        // bare Palette reference (alias `Palette as P` still flags the
        // import line). String contents are blanked before brace counting
        // so a "{" literal cannot latch preview suppression (below).
        val hex = Regex("""\bColor\s*\(\s*0[xX]""")
        val dpLiteral = Regex("""\b\d+(\.\d+)?\s*\.\s*(dp|sp)\b|\(\s*\d+(\.\d+)?\s*\)\s*\.\s*(dp|sp)\b|\bDp\s*\(""")
        val palette = Regex("""\bPalette\b""")
        val stringLiteral = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])'")
        val equalsBody = Regex("""\)\s*="""")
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
                var previewBaseParen = 0
                var previewEntered = false
                var previewSawEquals = false
                var braceDepth = 0
                var parenDepth = 0
                source.readLines().forEachIndexed { index, rawLine ->
                    val line = rawLine.substringBefore("//")
                    // Brace/paren tracking runs on the string-blanked line:
                    // a "{" inside a string literal must not keep the
                    // preview scope open for the rest of the file.
                    val codeLine = stringLiteral.replace(line, "\"\"")
                    if (line.contains("@Preview")) {
                        inPreview = true
                        previewBaseDepth = braceDepth
                        previewBaseParen = parenDepth
                        previewEntered = false
                        previewSawEquals = equalsBody.containsMatchIn(codeLine)
                    } else if (inPreview && equalsBody.containsMatchIn(codeLine)) {
                        previewSawEquals = true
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
                    braceDepth += codeLine.count { it == '{' } - codeLine.count { it == '}' }
                    parenDepth += codeLine.count { it == '(' } - codeLine.count { it == ')' }
                    if (inPreview) {
                        if (braceDepth > previewBaseDepth) {
                            previewEntered = true
                        } else if (braceDepth <= previewBaseDepth &&
                            (previewEntered ||
                                (previewSawEquals && parenDepth <= previewBaseParen))
                        ) {
                            // Block-body previews end when braces unwind.
                            // Expression-body previews (no braces ever) end
                            // via the equals-body + paren-balance condition —
                            // without it the old latch stayed open forever.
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
