import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.aboutlibraries.android)
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(localPropertiesFile.inputStream())
}

fun String.asBuildConfigString(): String =
    "\"${
        replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }\""

// Vibra: no hosted data server is operated for this fork; the gatekeeper feature stays disabled.
val fallbackDataServerUrl = ""
val dataServerUrl =
    rootProject
        .file("DataServer.txt")
        .takeIf { it.isFile }
        ?.readText()
        ?.trim()
        ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        ?: fallbackDataServerUrl
val apiBearerToken = System.getenv("API_BEARER_TOKEN")?.trim()
    ?: localProperties.getProperty("API_BEARER_TOKEN")?.trim()
    ?: ""

// Vibra: where the app looks for its updates (app.vibra.update). Release builds read the
// latest GitHub release; the other builds only check when VIBRA_UPDATE_URL is given.
val vibraUpdateUrl =
    System.getenv("VIBRA_UPDATE_URL")?.trim()?.takeIf { it.isNotEmpty() }
        ?: localProperties.getProperty("VIBRA_UPDATE_URL")?.trim()?.takeIf { it.isNotEmpty() }
// Vibra (custom-algo, personal testing only): -PvibraBeta=true builds the optimized release as a separate
// "vibra beta" app (own id, no self-update). Never published.
val vibraBeta = providers.gradleProperty("vibraBeta").orNull == "true"
val vibraBetaVersionCode =
    providers.gradleProperty("vibraBetaVersionCode").orNull?.trim()?.toIntOrNull()?.takeIf { it > 0 }
val vibraReleaseUpdateUrl = "https://api.github.com/repos/progettarsi/vibra-music/releases/latest"

// Vibra: signing material belongs to the user and never lives in versioned configuration.
fun signingValue(environment: String, property: String): String? =
    System.getenv(environment)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(property)?.takeIf { it.isNotBlank() }
val releaseKeystoreFile = signingValue("VIBRA_KEYSTORE_PATH", "signing.storeFile")?.let(rootProject::file)
val releaseStorePassword = signingValue("VIBRA_STORE_PASSWORD", "signing.storePassword")
val releaseKeyAlias = signingValue("VIBRA_KEY_ALIAS", "signing.keyAlias")
val releaseKeyPassword = signingValue("VIBRA_KEY_PASSWORD", "signing.keyPassword")
val hasReleaseSigningConfig = releaseKeystoreFile?.isFile == true &&
    releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null
android {
    namespace = "moe.rukamori.archivetune"
    compileSdk = 37
    ndkVersion = "30.0.16248370"
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "vibra.music.com"
        buildConfigField("boolean", "STARTUP_PROGRESSIVE", "true")
        buildConfigField("boolean", "STARTUP_CACHE", "true")
        buildConfigField("boolean", "STARTUP_DEFERRED", "true")
        minSdk = 26
        targetSdk = 37
        versionCode = if (vibraBeta && vibraBetaVersionCode != null) vibraBetaVersionCode else 33
        versionName = if (vibraBeta) "2.2.1-beta" else "2.2.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        val lastfmApiKey =
            localProperties.getProperty("LASTFM_API_KEY")
                ?: System.getenv("LASTFM_API_KEY")
                ?: ""
        val lastfmSecret =
            localProperties.getProperty("LASTFM_SECRET")
                ?: System.getenv("LASTFM_SECRET")
                ?: ""
        buildConfigField("String", "LASTFM_API_KEY", "\"$lastfmApiKey\"")
        buildConfigField("String", "LASTFM_SECRET", "\"$lastfmSecret\"")

        buildConfigField("String", "DATA_SERVER_URL", dataServerUrl.asBuildConfigString())
        buildConfigField("String", "API_BEARER_TOKEN", apiBearerToken.asBuildConfigString())
        buildConfigField("boolean", "GATEKEEPER_ENABLED", "false")
        buildConfigField("boolean", "LEAK_CANARY_TOGGLE_AVAILABLE", "false")
        buildConfigField("boolean", "UI_TUNER_ENABLED", "false")

        val nightlyBuildHash =
            (
                localProperties.getProperty("NIGHTLY_BUILD_HASH")
                    ?: System.getenv("NIGHTLY_BUILD_HASH")
                    ?: ""
                ).trim()
        buildConfigField("String", "NIGHTLY_BUILD_HASH", "\"$nightlyBuildHash\"")

        val nightlyVersionName =
            providers.gradleProperty("nightlyVersionName").orNull?.trim().orEmpty()
        if (nightlyVersionName.isNotEmpty()) {
            versionName = nightlyVersionName
        }
        buildConfigField("String", "DISTRIBUTION", "\"gms\"")
        buildConfigField("boolean", "UPDATER_AVAILABLE", "false")

        val githubOwner =
            System.getenv("GITHUB_OWNER")?.trim()
                ?: localProperties.getProperty("GITHUB_OWNER")?.trim()
                ?: ""
        val githubRepo =
            System.getenv("GITHUB_REPO")?.trim()
                ?: localProperties.getProperty("GITHUB_REPO")?.trim()
                ?: ""
        buildConfigField("String", "GITHUB_OWNER", githubOwner.asBuildConfigString())
        buildConfigField("String", "GITHUB_REPO", githubRepo.asBuildConfigString())
        buildConfigField("boolean", "IS_NIGHTLY_BUILD", "false")

        val releaseGithubOwner =
            System.getenv("RELEASE_GITHUB_OWNER")?.trim()
                ?: localProperties.getProperty("RELEASE_GITHUB_OWNER")?.trim()
                ?: githubOwner
        val releaseGithubRepo =
            System.getenv("RELEASE_GITHUB_REPO")?.trim()
                ?: localProperties.getProperty("RELEASE_GITHUB_REPO")?.trim()
                ?: githubRepo
        buildConfigField("String", "RELEASE_GITHUB_OWNER", releaseGithubOwner.asBuildConfigString())
        buildConfigField("String", "RELEASE_GITHUB_REPO", releaseGithubRepo.asBuildConfigString())
        buildConfigField("String", "VIBRA_UPDATE_URL", (vibraUpdateUrl ?: "").asBuildConfigString())
    }

    flavorDimensions += listOf("distribution", "device", "abi")
    productFlavors {
        create("gms") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("String", "DISTRIBUTION", "\"gms\"")
            buildConfigField("boolean", "UPDATER_AVAILABLE", "false")
        }
        create("foss") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION", "\"foss\"")
            buildConfigField("boolean", "UPDATER_AVAILABLE", "false")
        }
        create("mobile") {
            dimension = "device"
            buildConfigField("String", "DEVICE", "\"mobile\"")
        }
        create("tv") {
            dimension = "device"
            buildConfigField("String", "DEVICE", "\"tv\"")
        }
        create("automotive") {
            dimension = "device"
            minSdk = 28
            buildConfigField("String", "DEVICE", "\"automotive\"")
        }
        create("universal") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            }
            buildConfigField("String", "ARCHITECTURE", "\"universal\"")
        }
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters += "arm64-v8a" }
            buildConfigField("String", "ARCHITECTURE", "\"arm64\"")
        }
        create("armeabi") {
            dimension = "abi"
            ndk { abiFilters += "armeabi-v7a" }
            buildConfigField("String", "ARCHITECTURE", "\"armeabi\"")
        }
        create("x86") {
            dimension = "abi"
            ndk { abiFilters += "x86" }
            buildConfigField("String", "ARCHITECTURE", "\"x86\"")
        }
        create("x86_64") {
            dimension = "abi"
            ndk { abiFilters += "x86_64" }
            buildConfigField("String", "ARCHITECTURE", "\"x86_64\"")
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigningConfig) {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    // The deterministic motion journey is available in debug and optimized benchmark builds only.
    sourceSets {
        maybeCreate("benchmark").assets.srcDir("src/motionQa/assets")
    }

    if (vibraBeta) sourceSets.getByName("release").res.srcDir("src/betaLabel/res")

    buildTypes {
        release {
            if (vibraBeta) applicationIdSuffix = ".beta"
            buildConfigField("boolean", "UI_TUNER_ENABLED", "false")
            buildConfigField("String", "VIBRA_UPDATE_URL", (if (vibraBeta) "" else (vibraUpdateUrl ?: vibraReleaseUpdateUrl)).asBuildConfigString())
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            buildConfigField("boolean", "GATEKEEPER_ENABLED", "false")
            buildConfigField("boolean", "UI_TUNER_ENABLED", "true")
            applicationIdSuffix = ".debug"
            isDebuggable = true
        }
        create("uiFast") {
            initWith(getByName("release"))
            applicationIdSuffix = ".uifast"
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "UI_TUNER_ENABLED", "true")
            buildConfigField("String", "VIBRA_UPDATE_URL", "\"\"")
            matchingFallbacks += listOf("release", "debug")
        }
        create("benchmark") {
            initWith(getByName("release"))
            val experiment = providers.gradleProperty("startupExperiment").orElse("combined").get()
            require(experiment in setOf("baseline", "progressive", "cache", "deferred", "combined"))
            buildConfigField("boolean", "STARTUP_PROGRESSIVE", (experiment != "baseline").toString())
            buildConfigField("boolean", "STARTUP_CACHE", (experiment in setOf("cache", "combined")).toString())
            buildConfigField("boolean", "STARTUP_DEFERRED", (experiment in setOf("deferred", "combined")).toString())
            applicationIdSuffix = ".benchmark"
            buildConfigField("String", "VIBRA_UPDATE_URL", "\"\"")
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += listOf("release")
        }
        create("nonMinifiedBenchmark") {
            initWith(getByName("benchmark"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
        create("nightly") {
            applicationIdSuffix = ".nightly"
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("boolean", "LEAK_CANARY_TOGGLE_AVAILABLE", "true")
            buildConfigField("boolean", "IS_NIGHTLY_BUILD", "true")
            matchingFallbacks += listOf("release")

            val nightlyReleaseOwner =
                System.getenv("NIGHTLY_RELEASE_GITHUB_OWNER")?.trim()
                    ?: localProperties.getProperty("NIGHTLY_RELEASE_GITHUB_OWNER")?.trim()
                    ?: ""
            val nightlyReleaseRepo =
                System.getenv("NIGHTLY_RELEASE_GITHUB_REPO")?.trim()
                    ?: localProperties.getProperty("NIGHTLY_RELEASE_GITHUB_REPO")?.trim()
                    ?: ""
            buildConfigField("String", "RELEASE_GITHUB_OWNER", nightlyReleaseOwner.asBuildConfigString())
            buildConfigField("String", "RELEASE_GITHUB_REPO", nightlyReleaseRepo.asBuildConfigString())
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    sourceSets {
        listOf("benchmark", "nonMinifiedBenchmark").forEach { name ->
            getByName(name) {
                kotlin.srcDir("src/benchmarkShared/kotlin")
            }
        }
        listOf("debug", "uiFast").forEach { name ->
            getByName(name) {
                kotlin.srcDir("src/uiTunerEnabled/kotlin")
            }
        }
        listOf("release", "benchmark", "nonMinifiedBenchmark", "nightly").forEach { name ->
            getByName(name) {
                kotlin.srcDir("src/uiTunerDisabled/kotlin")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        lintConfig = file("lint.xml")
        baseline = file("lint-baseline.xml")
        warningsAsErrors = false
        // Vibra: CI turns this on. Local and release builds keep lint informative.
        abortOnError = providers.gradleProperty("vibra.lintGate").isPresent
        checkDependencies = false
    }

    androidResources {
        generateLocaleConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
            keepDebugSymbols += listOf(
                "**/libandroidx.graphics.path.so",
                "**/libdatastore_shared_counter.so"
            )
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/CONTRIBUTORS.md"
            excludes += "META-INF/LICENSE.md"
        }
    }

}

kotlin {
    jvmToolchain(21)
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_compiler_config.conf"))
    if (providers.gradleProperty("enableComposeCompilerReports").orNull == "true") {
        reportsDestination.set(layout.buildDirectory.dir("compose_compiler"))
        metricsDestination.set(layout.buildDirectory.dir("compose_compiler"))
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation(libs.guava)
    implementation(libs.coroutines.guava)
    implementation(libs.concurrent.futures)

    implementation(libs.activity)
    implementation(libs.navigation)
    implementation(libs.hilt.navigation)
    implementation(libs.datastore)
    implementation(libs.work.runtime)
    implementation("androidx.browser:browser:1.10.0")

    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.util)
    compileOnly("androidx.compose.ui:ui-tooling-preview:${libs.versions.compose.get()}")
    debugImplementation("androidx.compose.ui:ui-tooling-preview:${libs.versions.compose.get()}")
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.leakcanary.android)
    add("nightlyImplementation", libs.leakcanary.android)
    implementation(libs.compose.animation)
    implementation(libs.compose.reorderable)

    implementation(libs.viewmodel)
    implementation(libs.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)

    implementation(libs.material3)
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.palette)
    implementation(libs.androidsvg)
    implementation(libs.aboutlibraries.core)
    implementation(libs.markwon.core)
    implementation(libs.markwon.ext.strikethrough)
    implementation(libs.markwon.ext.tables)
    implementation(libs.markwon.ext.tasklist)
    implementation(libs.markwon.html)
    implementation(libs.markwon.image)
    implementation(libs.markwon.linkify)
    implementation(libs.markwon.simple.ext)

    implementation(libs.coil)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)

    implementation(libs.shimmer)

    implementation(libs.media3)
    implementation("androidx.media3:media3-exoplayer-hls:${libs.versions.media3.get()}")
    implementation("androidx.media3:media3-exoplayer-dash:${libs.versions.media3.get()}")
    implementation(libs.media3.session)
    implementation(libs.car.app)
    implementation(libs.media3.okhttp)
    implementation("androidx.media3:media3-ui:${libs.versions.media3.get()}")
    add("gmsImplementation", libs.media3.cast)
    add("gmsImplementation", libs.mediarouter)
    add("gmsImplementation", "com.google.android.gms:play-services-auth:22.0.0")


    implementation(libs.room.runtime)
    implementation(libs.kuromoji.ipadic)
    ksp(libs.room.compiler)
    implementation(libs.room.ktx)

    implementation(libs.apache.lang3)

    implementation(libs.hilt)
    annotationProcessor(libs.kotlin.metadata.jvm)
    ksp(libs.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)

    implementation(project(":core"))
    implementation(project(":lyrics:kugou"))
    implementation(project(":lyrics:lrclib"))
    implementation(project(":lyrics:simpmusic"))
    implementation(project(":lyrics:betterlyrics"))
    implementation(project(":lyrics:unison"))
    implementation(project(":lyrics:youlyplus"))
    implementation(project(":lastfm"))
    implementation(project(":shazamkit"))
    implementation(project(":spotifycore"))
    implementation(project(":morideobfuscator"))
    implementation(project(":module-bridge"))
    implementation(libs.quickjs.kt)
    implementation("com.materialkolor:material-kolor:5.0.1")

    implementation(libs.webkit)
    // Cast serves local media through a small embedded server.
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.websockets)

    implementation(libs.timber)
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation(libs.junit)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation("org.xerial:sqlite-jdbc:3.47.2.0")
    implementation(libs.translator)
    implementation("androidx.lifecycle:lifecycle-process:2.11.0")
    implementation("androidx.compose.material3.adaptive:adaptive:1.4.0-alpha03")
    implementation(libs.accompanist.lyrics.ui)
    implementation(libs.accompanist.lyrics.core)
    implementation(libs.haze)
    implementation(libs.haze.blur)
}

androidComponents {
    onVariants(selector().all()) { variant ->
        if (variant.productFlavors.any { (_, flavor) -> flavor == "automotive" }) return@onVariants
        val capitalizedVariantName =
            variant.name.replaceFirstChar { character ->
                if (character.isLowerCase()) character.titlecase() else character.toString()
            }
        val generateIconPack =
            tasks.register<GenerateIconPackTask>("generate${capitalizedVariantName}IconPack") {
                metadataFile.set(rootProject.layout.projectDirectory.file("branding/iconpack/metadata.json"))
                svgDirectory.set(rootProject.layout.projectDirectory.dir("branding/iconpack/svg"))
                applicationId.set(variant.applicationId)
                targetActivityClassName.set("moe.rukamori.archivetune.MainActivity")
                resourceOutputDirectory.set(
                    layout.buildDirectory.dir("generated/iconPack/${variant.name}/res"),
                )
                assetOutputDirectory.set(
                    layout.buildDirectory.dir("generated/iconPack/${variant.name}/assets"),
                )
                manifestOutputFile.set(
                    layout.buildDirectory.file(
                        "generated/iconPack/${variant.name}/AndroidManifest.xml",
                    ),
                )
            }

        variant.sources.res?.addGeneratedSourceDirectory(
            generateIconPack,
            GenerateIconPackTask::resourceOutputDirectory,
        )
        variant.sources.assets?.addGeneratedSourceDirectory(
            generateIconPack,
            GenerateIconPackTask::assetOutputDirectory,
        )
        variant.sources.manifests.addGeneratedManifestFile(
            generateIconPack,
            GenerateIconPackTask::manifestOutputFile,
        )
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
        freeCompilerArgs.addAll(
            "-opt-in=kotlin.RequiresOptIn"
        )
        suppressWarnings.set(false)
    }
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        when (requested.group) {
            "androidx.compose.runtime",
            "androidx.compose.foundation",
            "androidx.compose.ui",
            "androidx.compose.animation" -> {
                useVersion(libs.versions.compose.get())
                because("Keep Compose aligned with the RectList alignment-placement fix")
            }
        }
    }
    resolutionStrategy.force(
        "org.jetbrains.kotlin:kotlin-metadata-jvm:${libs.versions.kotlinMetadata.get()}",
    )
}

// Fail explicitly, including for implicit release packaging requested by another task.
tasks.configureEach {
    if (name.startsWith("validateSigning") && name.endsWith("Release")) {
        doFirst {
            check(hasReleaseSigningConfig) {
                "Vibra release signing is missing. Configure VIBRA_KEYSTORE_PATH, VIBRA_STORE_PASSWORD, " +
                    "VIBRA_KEY_ALIAS and VIBRA_KEY_PASSWORD, or signing.* in local.properties. See docs/SETUP.md."
            }
        }
    }
}
