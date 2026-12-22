/* Vibra (2026) - GPL-3.0. Derived from ArchiveTune c Rukamori. */
import java.io.File

plugins { id("com.android.test") }

val baselineDistribution = providers.gradleProperty("baselineDistribution").orElse("foss").get()
val baselineAbi = providers.gradleProperty("baselineAbi").orElse("arm64").get()
val baselineBuildDirProp = providers.gradleProperty("baselineBuildDir").orNull
if (!baselineBuildDirProp.isNullOrBlank()) {
    layout.buildDirectory.set(file(baselineBuildDirProp))
}

android {
    namespace = "app.vibra.benchmark"
    compileSdk = 37
    compileSdkMinor = 2
    targetProjectPath = ":app"
    // Macrobenchmarks must be able to kill/relaunch the target process.
    experimentalProperties["android.experimental.self-instrumenting"] = true
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        missingDimensionStrategy("distribution", baselineDistribution)
        missingDimensionStrategy("device", "mobile")
        missingDimensionStrategy("abi", baselineAbi)
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        create("benchmark") {
            initWith(getByName("debug"))
            isDebuggable = true
            buildConfigField("boolean", "GENERATE_PROFILE", "false")
            matchingFallbacks += listOf("release")
        }
        create("nonMinifiedBenchmark") {
            initWith(getByName("debug"))
            isDebuggable = true
            buildConfigField("boolean", "GENERATE_PROFILE", "true")
            matchingFallbacks += listOf("release")
        }
    }
}
androidComponents {
    beforeVariants(selector().all()) { it.enable = it.buildType != "debug" }
}
dependencies {
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
}

/**
 * Merges freshly collected Macrobenchmark HRF baseline profiles from connected test outputs into
 * `app/src/main/baseline-prof.txt` while preserving Vibra's core anchor rules, deduplicating
 * entries, and enforcing LF line endings.
 */
tasks.register("syncBaselineProfile") {
    group = "verification"
    description = "Merge generated :baselineprofile HRF output into app/src/main/baseline-prof.txt (LF normalized)."

    val outputsDir = layout.buildDirectory.dir("outputs/connected_android_test_additional_output")
    val targetBaselineFile = rootProject.file("app/src/main/baseline-prof.txt")
    val targetStartupFile = rootProject.file("app/src/main/startup-prof.txt")

    doLast {
        val searchRoot = outputsDir.get().asFile
        if (!searchRoot.isDirectory) {
            throw GradleException(
                "No connected test outputs found in ${searchRoot.absolutePath}. " +
                    "Run :baselineprofile:connectedNonMinifiedBenchmarkAndroidTest first.",
            )
        }

        val generatedBaselineFiles =
            searchRoot
                .walkTopDown()
                .filter { it.isFile && it.name.endsWith("-baseline-prof.txt") }
                .sortedBy { it.lastModified() }
                .toList()

        if (generatedBaselineFiles.isEmpty()) {
            throw GradleException(
                "No *-baseline-prof.txt files found under ${searchRoot.absolutePath}. " +
                    "Ensure BaselineProfileGenerator ran on nonMinifiedBenchmark.",
            )
        }

        val anchorRules =
            listOf(
                "HSPLapp/vibra/ui/**;->**(**)**",
                "HSPLapp/vibra/playback/**;->**(**)**",
                "HSPLapp/vibra/home/**;->**(**)**",
                "HSPLapp/vibra/algo/**;->**(**)**",
                "HSPLmoe/rukamori/archivetune/**;->**(**)**",
                "Lmoe/rukamori/archivetune/App;",
                "Lmoe/rukamori/archivetune/MainActivity;",
                "Lmoe/rukamori/archivetune/playback/MusicService;",
                "Lmoe/rukamori/archivetune/playback/PlayerConnection;",
            )

        val isExcludedBenchmarkRule: (String) -> Boolean = { line ->
            line.contains("StartupBenchmarkSetupActivity") || line.contains("app/vibra/benchmark/")
        }

        val collectedRules = LinkedHashSet<String>()
        anchorRules.forEach { collectedRules.add(it) }
        generatedBaselineFiles.forEach { file ->
            file.readLines(Charsets.UTF_8).forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isNotEmpty() && !line.startsWith("#") && !isExcludedBenchmarkRule(line)) {
                    collectedRules.add(line)
                }
            }
        }

        val sortedRules = collectedRules.sorted()
        val header =
            listOf(
                "# Vibra Release Baseline Profile (HRF)",
                "# Regenerated via :baselineprofile:syncBaselineProfile — do not edit manually without re-verifying compileReleaseArtProfile.",
                "",
            )
        val content = (header + sortedRules).joinToString(separator = "\n", postfix = "\n")
        targetBaselineFile.parentFile.mkdirs()
        targetBaselineFile.writeText(content, Charsets.UTF_8)
        logger.lifecycle(
            "Synced ${sortedRules.size} HRF rules from ${generatedBaselineFiles.size} file(s) -> ${targetBaselineFile.path}",
        )

        val generatedStartupFiles =
            searchRoot
                .walkTopDown()
                .filter { it.isFile && it.name.endsWith("-startup-prof.txt") }
                .sortedBy { it.lastModified() }
                .toList()
        if (generatedStartupFiles.isNotEmpty()) {
            val startupRules = LinkedHashSet<String>()
            generatedStartupFiles.forEach { file ->
                file.readLines(Charsets.UTF_8).forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isNotEmpty() && !line.startsWith("#") && !isExcludedBenchmarkRule(line)) {
                        startupRules.add(line)
                    }
                }
            }
            if (startupRules.isNotEmpty()) {
                val startupContent =
                    (listOf("# Vibra Startup Profile (HRF)", "") + startupRules.sorted())
                        .joinToString(separator = "\n", postfix = "\n")
                targetStartupFile.writeText(startupContent, Charsets.UTF_8)
                logger.lifecycle("Synced ${startupRules.size} startup HRF rules -> ${targetStartupFile.path}")
            }
        }
    }
}
