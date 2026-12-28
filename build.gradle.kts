plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.aboutlibraries.android) apply false
    alias(libs.plugins.spotless)
}

spotless {
    kotlin {
        target("app/src/debug/**/*.kt", "app/src/nightly/**/*.kt")
        targetExclude("**/build/**", "**/.gradle/**")
        lineEndings = com.diffplug.spotless.LineEnding.UNIX
        ktfmt("0.54").googleStyle()
    }
}

tasks.named<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}

if (tasks.findByName("prepareKotlinBuildScriptModel") == null) {
    tasks.register("prepareKotlinBuildScriptModel") {}
}

subprojects {
    if (tasks.findByName("prepareKotlinBuildScriptModel") == null) {
        tasks.register("prepareKotlinBuildScriptModel") {}
    }
}

subprojects {
    tasks.matching { task ->
        task.name.startsWith("assemble") &&
            (task.name.endsWith("Debug") || task.name.endsWith("Nightly"))
    }.configureEach {
        dependsOn(rootProject.tasks.named("spotlessApply"))
    }
}

// Force Gradle to fetch fresh SNAPSHOTs instead of turning off the build cache
subprojects {
    configurations.configureEach {
        resolutionStrategy {
            cacheChangingModulesFor(0, "seconds")
        }
    }

    tasks.withType<Test>().configureEach {
        maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    }
}
