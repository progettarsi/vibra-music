/*
 * Vibra (2026) - GPL-3.0 License.
 * Derived from ArchiveTune c Rukamori (github.com/rukamori).
 */
package app.vibra.benchmark

import android.os.SystemClock
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TargetPackage = "vibra.music.com.benchmark"

private val HomeReadyPattern = Pattern.compile("Search|Cerca|Account|Settings|Impostazioni|Open player|Apri il player")
private val AccountPattern = Pattern.compile("Account|Settings|Impostazioni|Open your profile")
private val SearchPattern = Pattern.compile("Search|Cerca")
private val OpenPlayerPattern = Pattern.compile("Open player|Apri il player")
private val NextTrackPattern = Pattern.compile("Next track|Brano successivo")
private val BackPattern = Pattern.compile("Back|Indietro|Close search|Chiudi ricerca")

/** Ensures onboarding is skipped in the isolated `.benchmark` package without touching user apps. */
private fun bootstrapBenchmarkState(device: UiDevice) {
    device.executeShellCommand(
        "am start -W -n $TargetPackage/app.vibra.startup.StartupBenchmarkSetupActivity " +
            "--es experiment combined --ez bootstrap true",
    )
    device.wait(Until.gone(By.text("Preparing benchmark")), 5_000L)
    device.waitForIdle()
    device.executeShellCommand("am force-stop $TargetPackage")
    device.pressHome()
}

private fun MacrobenchmarkScope.waitForHomeReady(timeoutMs: Long = 15_000L) {
    val ready = device.wait(Until.hasObject(By.desc(HomeReadyPattern)), timeoutMs)
    check(ready) { "Home dock never became visible in $TargetPackage within ${timeoutMs}ms" }
}

private fun MacrobenchmarkScope.safeClick(
    selector: BySelector,
    timeoutMs: Long = 0L,
): Boolean {
    repeat(2) {
        val target =
            if (timeoutMs > 0L) {
                device.wait(Until.findObject(selector), timeoutMs)
            } else {
                device.findObject(selector)
            } ?: return false
        try {
            target.click()
            return true
        } catch (_: StaleObjectException) {
            device.waitForIdle()
        }
    }
    return false
}

/**
 * Full v2+redesign critical user journey for Baseline Profile collection:
 * Home scroll/fling -> Profile/Library -> Search -> Player (if queue active) + skip.
 */
private fun MacrobenchmarkScope.vibraCriticalUserJourney() {
    pressHome()
    startActivityAndWait()
    waitForHomeReady()

    val width = device.displayWidth
    val height = device.displayHeight

    // 1. Home scroll & fling (exercises Home blocks, VibraHomeHeaderGrid, Modifier.Node cards, shared blur).
    repeat(3) {
        device.swipe(width / 2, (height * 0.76f).toInt(), width / 2, (height * 0.28f).toInt(), 18)
        device.waitForIdle()
    }
    device.swipe(width / 2, (height * 0.30f).toInt(), width / 2, (height * 0.78f).toInt(), 18)
    device.waitForIdle()

    // 2. Account -> Profile & integrated Library scroll -> Back transition.
    if (safeClick(By.desc(AccountPattern))) {
        device.waitForIdle()
        repeat(2) {
            device.swipe(width / 2, (height * 0.74f).toInt(), width / 2, (height * 0.30f).toInt(), 20)
            device.waitForIdle()
        }
        device.pressBack()
        device.waitForIdle()
    }

    // 3. Search overlay + Mood cards + query input + close.
    if (safeClick(By.desc(SearchPattern))) {
        device.waitForIdle()
        try {
            device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000)?.let { field ->
                field.text = "Miles Davis"
                device.pressEnter()
                device.waitForIdle()
            }
        } catch (_: StaleObjectException) {
            device.waitForIdle()
        }
        if (!safeClick(By.desc(BackPattern))) {
            device.pressBack()
        }
        device.waitForIdle()
    }

    // 4. Full Player open/close & rapid skip journey (when a queue is seeded).
    if (safeClick(By.desc(OpenPlayerPattern), timeoutMs = 3_000L)) {
        device.waitForIdle()
        if (safeClick(By.desc(NextTrackPattern), timeoutMs = 3_000L)) {
            device.waitForIdle()
        }
        device.pressBack()
        device.waitForIdle()
    }
}

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun startupHome() {
        assumeTrue(BuildConfig.GENERATE_PROFILE)
        bootstrapBenchmarkState(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()))
        rule.collect(packageName = TargetPackage, includeInStartupProfile = true, maxIterations = 5) {
            pressHome()
            startActivityAndWait()
            waitForHomeReady()
        }
    }

    @Test
    fun startupHomePlayerSearch() {
        assumeTrue(BuildConfig.GENERATE_PROFILE)
        bootstrapBenchmarkState(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()))
        rule.collect(packageName = TargetPackage, includeInStartupProfile = false, maxIterations = 5) {
            vibraCriticalUserJourney()
        }
    }
}

@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun coldWithoutProfile() = measure(CompilationMode.None(), StartupMode.COLD)

    @Test fun coldWithProfile() = measure(CompilationMode.Partial(BaselineProfileMode.Require), StartupMode.COLD)

    @Test fun warmWithProfile() = measure(CompilationMode.Partial(BaselineProfileMode.Require), StartupMode.WARM)

    private fun measure(
        compilation: CompilationMode,
        startup: StartupMode,
    ) {
        assumeFalse(BuildConfig.GENERATE_PROFILE)
        // The setup activity can finish before its first draw. Only measure the launcher activity.
        var prepared = false
        rule.measureRepeated(
            packageName = TargetPackage,
            metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
            compilationMode = compilation,
            startupMode = startup,
            iterations = 10,
            setupBlock = {
                if (!prepared) {
                    bootstrapBenchmarkState(device)
                    prepared = true
                }
                pressHome()
            },
        ) {
            startActivityAndWait()
            waitForHomeReady()
        }
    }
}

/** Run on the same populated benchmark library for both APKs, with no screen recording. */
@RunWith(AndroidJUnit4::class)
class HomeScrollBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test
    fun scrollRoundTrip() {
        assumeFalse(BuildConfig.GENERATE_PROFILE)
        bootstrapBenchmarkState(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()))
        rule.measureRepeated(
            packageName = TargetPackage,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
            iterations = 8,
            setupBlock = {
                startActivityAndWait()
                waitForHomeReady()
                check(device.wait(Until.hasObject(By.scrollable(true)), 10_000)) { "Home feed missing" }
                device.waitForIdle(2_000)
            },
        ) {
            val x = device.displayWidth / 2
            val top = device.displayHeight * 30 / 100
            val bottom = device.displayHeight * 74 / 100
            repeat(4) { step ->
                val down = step >= 2
                check(device.swipe(x, if (down) top else bottom, x, if (down) bottom else top, 36))
                SystemClock.sleep(650)
            }
            device.waitForIdle(2_000)
            check(device.currentPackageName == TargetPackage)
        }
    }
}
