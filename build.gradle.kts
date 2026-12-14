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
        ":data" to setOf(":core:foundation", ":domain", ":core:persistence"),
        ":feature:media" to setOf(":core:foundation", ":domain", ":ui-kit", ":core:camera", ":core:notifications", ":core:clipboard"),
        ":feature:fieldsync" to setOf(":core:foundation", ":domain", ":ui-kit", ":core:notifications", ":core:clipboard"),
        ":app" to setOf(
            ":core:foundation", ":domain", ":ui-kit", ":core:permissions",
            ":core:files", ":core:persistence", ":core:camera", ":core:notifications", ":core:clipboard",
            ":data", ":feature:media",
            ":feature:fieldsync",
        ),
    )
    // Test-classpath-only edges (documented, intentional).
    val allowedTestOnly = mapOf(":data" to setOf(":core:files"))

    doLast {
        // Single- or double-quoted project("...") / project('...') forms.
        val projectDep = Regex("""project\(\s*["']([^"']+)["']\s*\)""")
        val violations = mutableListOf<String>()
        for ((module, allowed) in allowedMain) {
            val buildFile = file(module.removePrefix(":").replace(':', '/') + "/build.gradle.kts")
            check(buildFile.exists()) { "Missing build file for $module: $buildFile" }
            // Strip // line comments first so a commented-out dependency
            // cannot false-positive (or mask the shape of real edges).
            val uncommented = buildFile.readLines().joinToString("\n") { line ->
                line.substringBefore("//")
            }
            val deps = projectDep.findAll(uncommented).map { it.groupValues[1] }.toSet()
            val permitted = allowed + (allowedTestOnly[module] ?: emptySet())
            for (dep in deps - permitted) {
                violations += "$module -> $dep (not in DAG allowlist)"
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
