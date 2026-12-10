package io.github.r1x1.concertina.macrobenchmark

import androidx.benchmark.macro.*
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val APP="io.github.r1x1.concertina.benchmark"
private fun MacrobenchmarkScope.clickWhenVisible(selector: BySelector) {
    checkNotNull(device.wait(Until.findObject(selector),5000)) {"Missing $selector"}.click()
}
private fun MacrobenchmarkScope.preview() {
    startActivityAndWait()
    check(device.currentPackageName==APP)
    clickWhenVisible(By.text("Try preview"))
    check(device.wait(Until.hasObject(By.desc("Search workspace")),5000))
    clickWhenVisible(By.text("Terminal"))
    check(device.wait(Until.hasObject(By.desc("Terminal actions")),5000))
    device.waitForIdle()
}
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule=BaselineProfileRule()
    @Test fun offlineTerminalJourney()=rule.collect(APP,includeInStartupProfile=true,maxIterations=5,stableIterations=2) {
        preview()
        check(device.currentPackageName==APP)
        clickWhenVisible(By.desc("Workspace browser"))
        clickWhenVisible(By.desc("Workspace menu"))
        clickWhenVisible(By.text("Preferences"))
        clickWhenVisible(By.text("Display"))
        clickWhenVisible(By.text("Appearance"))
        clickWhenVisible(By.text("Light"))
        device.waitForIdle()
    }
}
@RunWith(AndroidJUnit4::class)
class TerminalBenchmark {
    @get:Rule val rule=MacrobenchmarkRule()
    @Test fun coldStartupWithProfile()=rule.measureRepeated(APP,listOf(StartupTimingMetric()),
        compilationMode=CompilationMode.Partial(baselineProfileMode=BaselineProfileMode.Require),
        startupMode=StartupMode.COLD,iterations=5) {startActivityAndWait()}
    @Test fun coldStartupWithoutProfile()=rule.measureRepeated(APP,listOf(StartupTimingMetric()),
        compilationMode=CompilationMode.None(),startupMode=StartupMode.COLD,iterations=5) {startActivityAndWait()}
    @Test fun terminalGestures()=rule.measureRepeated(APP,listOf(FrameTimingMetric()),
        compilationMode=CompilationMode.Partial(baselineProfileMode=BaselineProfileMode.Require),iterations=5,
        setupBlock={killProcess();pressHome();preview()}) {
        check(device.currentPackageName==APP)
        val w=device.displayWidth;val h=device.displayHeight
        repeat(4){device.swipe(w*3/4,h/2,w/4,h/2,20);device.swipe(w/4,h/2,w*3/4,h/2,20)}
    }
}
