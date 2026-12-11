package io.github.r1x1.concertina

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class ImmersiveStatusBarTest {
    @get:Rule val ui=createEmptyComposeRule()

    @Test fun statusBarDefaultsVisibleAndPersistsAnImmersiveOptIn() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("rex",0)
        val key="immersive_status_bar"
        val saved=prefs.getBoolean(key,false).takeIf {prefs.contains(key)}
        prefs.edit().remove(key).commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitForStatusBar(scenario,visible=true)
                scenario.onActivity { activity ->
                    androidx.lifecycle.ViewModelProvider(activity)[RexModel::class.java].changeImmersiveStatusBar(true)
                }
                waitForStatusBar(scenario,visible=false)
                scenario.recreate()
                waitForStatusBar(scenario,visible=false)
            }
        } finally {
            prefs.edit().apply {if(saved==null) remove(key) else putBoolean(key,saved)}.commit()
        }
    }

    private fun waitForStatusBar(scenario: ActivityScenario<MainActivity>,visible: Boolean) {
        ui.waitUntil(8000) {
            var matches=false
            scenario.onActivity {activity->
                val view=activity.window.decorView
                val insets=ViewCompat.getRootWindowInsets(view)
                val behavior=WindowCompat.getInsetsController(activity.window,view).systemBarsBehavior
                val expected=if(visible) WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                    else WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                matches=insets!=null && insets.isVisible(WindowInsetsCompat.Type.statusBars())==visible &&
                    insets.isVisible(WindowInsetsCompat.Type.navigationBars()) && behavior==expected
            }
            matches
        }
    }
}
