package com.camperhub.app

import android.os.SystemClock
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBackUnconditionally
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.Lifecycle
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class DashboardDeviceTest {
    @Test
    fun nativeContentAvoidsSystemBarsWithoutActionBar() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertNull(activity.supportActionBar)
                val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                val insets = ViewCompat.getRootWindowInsets(content)
                assertNotNull("Window insets not available", insets)
                val safeArea = insets!!.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
                assertEquals(safeArea.left, content.paddingLeft)
                assertEquals(safeArea.top, content.paddingTop)
                assertEquals(safeArea.right, content.paddingRight)
                assertEquals(safeArea.bottom, content.paddingBottom)
            }
        }
    }

    @Test
    fun thresholdSettingsTextHasContrastInLightAndDarkThemes() {
        val originalMode = AppCompatDelegate.getDefaultNightMode()
        try {
            for (mode in listOf(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES)) {
                AppCompatDelegate.setDefaultNightMode(mode)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    awaitStatus { it.getString("state") != "calculating" }
                    openSettings(scenario)
                    val result = AtomicReference<String>()
                    val latch = CountDownLatch(1)
                    scenario.onActivity { activity ->
                        findWebView(activity.window.decorView)!!.evaluateJavascript(
                            """JSON.stringify(["perfect","acceptable"].map(id => {
                                const input = document.getElementById(id);
                                const label = input.parentElement;
                                return [getComputedStyle(label).color, getComputedStyle(label.parentElement.parentElement).backgroundColor,
                                        getComputedStyle(input).color, getComputedStyle(input).backgroundColor];
                            }))"""
                        ) { value -> result.set(value); latch.countDown() }
                    }
                    assertTrue("Could not inspect settings page", latch.await(10, TimeUnit.SECONDS))
                    val encoded = JSONObject("{\"value\":${result.get()}}").getString("value")
                    val samples = JSONArray(encoded)
                    for (index in 0 until samples.length()) {
                        val colors = samples.getJSONArray(index)
                        for (offset in listOf(0, 2)) {
                            val contrast = ColorUtils.calculateContrast(cssColor(colors.getString(offset)), cssColor(colors.getString(offset + 1)))
                            assertTrue("Threshold text contrast was $contrast in mode $mode", contrast >= 4.5)
                        }
                    }
                }
            }
        } finally {
            AppCompatDelegate.setDefaultNightMode(originalMode)
        }
    }

    @Test
    fun backReturnsToDashboardFromSettingsAndLevelling() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openSettings(scenario)
            pressBackUnconditionally()
            awaitPage(scenario, "http://localhost:8080/")

            scenario.onActivity { activity ->
                findWebView(activity.window.decorView)!!.evaluateJavascript(
                    "document.getElementById('page-link').click()", null
                )
            }
            awaitPage(scenario, "http://localhost:8080/level")
            pressBackUnconditionally()
            awaitPage(scenario, "http://localhost:8080/")

            openSettings(scenario)
            scenario.onActivity { activity ->
                findWebView(activity.window.decorView)!!.evaluateJavascript(
                    "document.querySelector('a[href=\"/qr\"]').click()", null
                )
            }
            awaitPage(scenario, "http://localhost:8080/qr")
            pressBackUnconditionally()
            awaitPage(scenario, "http://localhost:8080/settings?host=1")
            pressBackUnconditionally()
            awaitPage(scenario, "http://localhost:8080/")

            scenario.onActivity { activity ->
                findWebView(activity.window.decorView)!!.evaluateJavascript(
                    "document.getElementById('page-link').click()", null
                )
            }
            awaitPage(scenario, "http://localhost:8080/level")
            scenario.onActivity { activity -> findWebView(activity.window.decorView)!!.clearHistory() }
            pressBackUnconditionally()
            awaitPage(scenario, "http://localhost:8080/")

            pressBackUnconditionally()
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (scenario.state == Lifecycle.State.RESUMED && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(50)
            }
            assertNotEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun cssColor(value: String): Int {
        val channels = Regex("\\d+").findAll(value).map { it.value.toInt() }.toList()
        require(channels.size >= 3) { "Unexpected CSS color: $value" }
        return Color.rgb(channels[0], channels[1], channels[2])
    }

    private fun openSettings(scenario: ActivityScenario<MainActivity>) {
        awaitPage(scenario, "http://localhost:8080/")
        scenario.onActivity { activity ->
            findWebView(activity.window.decorView)!!.evaluateJavascript(
                "document.querySelector('.settings-link').click()", null
            )
        }
        awaitPage(scenario, "http://localhost:8080/settings?host=1")
    }

    private fun awaitPage(scenario: ActivityScenario<MainActivity>, url: String) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var ready = false
        while (!ready && SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity { activity ->
                val webView = findWebView(activity.window.decorView)
                ready = webView?.url == url && webView.progress == 100
            }
            if (!ready) Thread.sleep(50)
        }
        assertTrue("Page did not load: $url", ready)
    }

    @Test
    fun mountSetupCanBeCancelledAndIsReflectedByApi() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val initial = awaitStatus { it.getString("state") != "calculating" }
            assertTrue(initial.getString("state") != "sensor_unavailable")
            openSettings(scenario)
            onView(withText(context.getString(R.string.setup_mount))).perform(click())
            onView(withText(context.getString(R.string.start_tracking))).perform(click())
            val tracking = awaitStatus { it.getString("state") == "mount_setup_in_progress" }
            assertTrue(tracking.isNull("pitch"))
            assertTrue(tracking.isNull("roll"))
            scenario.recreate()
            awaitStatus { it.getString("state") == "mount_setup_in_progress" }
            openSettings(scenario)
            onView(withText(context.getString(R.string.cancel_mount))).perform(click())
            val restored = awaitStatus {
                it.getString("state") != "mount_setup_in_progress" && it.getString("state") != "calculating"
            }
            val calibrated = setOf("perfect", "acceptable", "out_of_level")
            if (initial.getString("state") in calibrated) {
                assertTrue(restored.getString("state") in calibrated)
            } else {
                assertEquals(initial.getString("state"), restored.getString("state"))
            }
        }
    }

    private fun awaitStatus(predicate: (JSONObject) -> Boolean): JSONObject {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var last: JSONObject? = null
        var lastError: IOException? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            val connection = URL("http://localhost:8080/api/status").openConnection() as HttpURLConnection
            connection.connectTimeout = 2_000
            connection.readTimeout = 2_000
            try {
                last = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                if (predicate(last)) return last
            } catch (error: IOException) {
                lastError = error
            } finally {
                connection.disconnect()
            }
            Thread.sleep(50)
        }
        throw AssertionError("Unexpected status: $last; last connection error: $lastError")
    }
}
