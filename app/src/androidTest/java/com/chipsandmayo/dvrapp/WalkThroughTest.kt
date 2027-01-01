package com.chipsandmayo.dvrapp

import android.graphics.Bitmap
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses the app the way a person would, against tools/mock_server.py running on the computer. */
class WalkThroughTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun find(text: String, seconds: Long = 20): UiObject2 {
        val found = device.wait(Until.findObject(By.textContains(text)), seconds * 1000)
        if (found == null) shot("missing")
        assertNotNull("\"$text\" didn't appear", found)
        return found
    }
    private fun tap(text: String) = find(text).click()
    private fun shot(name: String) { device.executeShellCommand("screencap -p /sdcard/Download/$name.png") }
    private fun fields() = device.findObjects(By.clazz("android.widget.EditText"))

    private fun videos(): List<Bitmap> {
        val result = mutableListOf<Bitmap>()
        scenario.onActivity { activity ->
            fun look(v: View) { if (v is TextureView && v.isAvailable) v.getBitmap(64, 36)?.let { result += it } else if (v is ViewGroup) for (i in 0 until v.childCount) look(v.getChildAt(i)) }
            look(activity.window.decorView)
        }
        return result
    }
    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    /** Waits until every video shows a real picture, then checks that it's moving. */
    private fun assertPlaying(count: Int, what: String) {
        val end = System.currentTimeMillis() + 40_000
        while (true) {
            val before = videos().map { it.pixels() }
            Thread.sleep(700)
            val after = videos().map { it.pixels() }
            if (before.size == count && after.size == count && after.indices.all { after[it].distinct().size > 50 && !after[it].contentEquals(before[it]) }) return
            if (System.currentTimeMillis() > end) { shot("not-playing"); throw AssertionError("$what: ${after.size} videos, colours ${after.map { it.distinct().size }}") }
        }
    }

    @Test fun walkThrough() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val expected = InstrumentationRegistry.getArguments().getString("code")

        find("Connect to your server")
        fields()[0].text = "10.0.2.2:8443"
        shot("1-connect")
        device.findObject(By.text("Connect")).click()
        find("Is this your server?")
        assertEquals(expected, find(expected!!.take(4)).text)
        shot("2-check")
        tap("It matches")

        device.wait(Until.gone(By.text("It matches")), 5000)
        find("Use a different server")
        fields().let { it[0].text = "anna"; it[1].text = "wrong" }
        device.findObjects(By.text("Sign in")).last().click()
        find("Wrong name or password")
        fields()[1].text = "annas password"
        device.findObjects(By.text("Sign in")).last().click()

        find("Front door")
        find("Get an alert when something moves?")
        shot("3-offer")
        tap("Turn on alerts")
        // Android asks two things: whether to show notifications, and whether to stay on in the background.
        find("send you notifications")
        device.findObject(By.res("com.android.permissioncontroller:id/permission_allow_button")).click()
        find("run in background")
        device.findObject(By.res("android:id/button1")).click()
        device.wait(Until.gone(By.text("Turn on alerts")), 5000)

        assertPlaying(2, "camera list")
        val year = java.time.Year.now().toString()
        find("$year-")
        shot("3-live")

        // The alert, with its picture, while the app is closed.
        device.pressHome()
        Thread.sleep(6000)
        device.openNotification()
        find("Movement at Front door", 30)
        find("Motion alerts are on")
        Thread.sleep(2500)
        shot("8-alert")
        find("Movement at Front door").click()
        device.wait(Until.gone(By.textContains("Movement at")), 5000)
        find("Front door")
        assertPlaying(1, "camera opened from the alert")
        device.pressBack()
        find("Garage")
        assertPlaying(2, "camera list again")

        tap("Front door")
        device.wait(Until.gone(By.text("Settings")), 5000)
        assertPlaying(1, "H.264 camera")
        shot("4-camera")
        device.pressBack()
        tap("Garage")
        device.wait(Until.gone(By.text("Settings")), 5000)
        assertPlaying(1, "H.265 camera")
        device.pressBack()

        // Alerts and recording, off and on: for everything, from the reminder on the phone, and for one camera.
        find("Alerts ON")
        find("Recording ON")
        shot("9-on")
        tap("Alerts ON")
        find("Alerts OFF")
        find("Recording ON")
        tap("Recording ON")
        find("Recording PAUSED")
        find("Paused")
        shot("9-off")
        device.openNotification()
        find("Alerts are off and recording is paused")
        // Android may fold it up, so open it before looking for the button.
        if (device.wait(Until.hasObject(By.text("Resume recording")), 1500) != true) device.findObjects(By.desc("Expand")).firstOrNull()?.click()
        find("Resume recording")
        Thread.sleep(800)
        shot("9-reminder")
        tap("Resume recording")
        find("Motion alerts are off")
        tap("Turn alerts on")
        assertTrue("the reminder should go", device.wait(Until.gone(By.text("Motion alerts are off")), 8000))
        device.pressBack()
        find("Alerts ON")
        find("Recording ON")
        tap("Garage")
        tap("Recording ON")
        find("Recording PAUSED")
        find("Alerts ON")
        tap("Alerts ON")
        find("Alerts OFF")
        shot("9-camera")
        device.pressBack()
        find("Recording PAUSED on 1 of 2")
        find("Alerts OFF on 1 of 2")
        shot("9-some")
        tap("Alerts OFF on 1 of 2")
        find("Alerts ON")
        tap("Recording PAUSED on 1 of 2")
        find("Recording ON")

        // Leaving and coming back must bring the video back.
        find("Front door")
        device.pressHome()
        Thread.sleep(2000)
        InstrumentationRegistry.getInstrumentation().run { context.startActivity(targetContext.packageManager.getLaunchIntentForPackage(targetContext.packageName)) }
        assertPlaying(2, "after coming back")

        tap("Recordings")
        find("Choose a time below")
        tap("1 min 0 s")
        find("playing ")
        val first = find("playing ").text
        Thread.sleep(4000)
        assertTrue("playback should move on from $first", find("playing ").text != first)
        shot("5-recordings")

        // What the "See recording" button on an alert does.
        InstrumentationRegistry.getInstrumentation().run {
            context.startActivity(targetContext.packageManager.getLaunchIntentForPackage(targetContext.packageName)!!.putExtra("camera", "d.door").putExtra("time", System.currentTimeMillis() - 9 * 60_000 - 40_000))
        }
        Thread.sleep(4000)
        val opened = find("playing ").text
        assertTrue("should play from the time of the alert, not $opened", opened.contains("playing") && opened != first)
        shot("5b-from-alert")

        tap("Settings")
        find("Installed version")
        shot("6-settings")
        tap("Check for updates")
        Thread.sleep(4000)
        shot("7-update")
        device.findObject(By.scrollable(true))?.scroll(androidx.test.uiautomator.Direction.DOWN, 1f)
        tap("Sign out")
        find("Use a different server")
    }
}
