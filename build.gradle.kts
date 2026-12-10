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
        ":data" to setOf(":core:foundation", ":domain", ":core:persistence"),
        ":feature:media" to setOf(":core:foundation", ":domain", ":ui-kit", ":core:camera"),
        ":app" to setOf(
            ":core:foundation", ":domain", ":ui-kit", ":core:permissions",
            ":core:files", ":core:persistence", ":core:camera", ":data", ":feature:media",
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
