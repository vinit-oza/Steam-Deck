package com.deskdeck.app

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.test.core.app.ApplicationProvider
import com.deskdeck.app.data.LayoutRepository
import com.deskdeck.app.model.PcHotkey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** UI tests on Robolectric (a simulated Android runtime), run once for API 26 and once for API 37. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 37], qualifiers = "w891dp-h411dp-land-xxhdpi")
class DashboardTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<DeskDeckApp>()

    @Before fun resetLayout() {
        app.layouts.resetToDefaults()
        app.layouts.awaitWrites()
    }

    /** Page 0 is PC stats, page 1 is Home (clock + media, shown first); the tiles start on page 2. */
    private fun goToTiles() {
        compose.onNodeWithTag("page-dot-2").performClick()
        compose.waitForIdle()
    }

    private fun installSettingsApp() {
        val pm = shadowOf(app.packageManager)
        val component = ComponentName("com.android.settings", "com.android.settings.Settings")
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    @Test fun showsClockSixTilesAndPcStatus() {
        compose.onNodeWithTag("clock-time").assertIsDisplayed()
        compose.onNodeWithTag("media-card").assertIsDisplayed()
        goToTiles()
        (0 until 6).forEach { compose.onNodeWithTag("tile-$it").assertIsDisplayed() }
        compose.onNodeWithTag("pc-status").assertTextContains("not paired", substring = true)
    }

    @Test fun clockFollows24HourSetting() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        compose.activity.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        compose.waitForIdle()
        compose.onNodeWithTag("clock-ampm").assertDoesNotExist()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        compose.activity.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        compose.waitForIdle()
        compose.onNodeWithTag("clock-ampm").assertIsDisplayed()
    }

    @Test fun phoneTileOpensInstalledAppWithoutPc() {
        goToTiles()
        installSettingsApp()
        compose.onNodeWithTag("tile-0").performClick()
        val started = shadowOf(app).nextStartedActivity
        assertNotNull("an activity should have been started", started)
        assertEquals("com.android.settings", started.component?.packageName ?: started.`package`)
        compose.onNodeWithTag("feedback").assertTextContains("Opened Settings", substring = true)
    }

    @Test fun missingPhoneAppShowsClearError() {
        goToTiles()
        // Settings is not installed in this simulated phone.
        compose.onNodeWithTag("tile-0").performClick()
        compose.onNodeWithTag("feedback").assertTextContains("isn't installed", substring = true)
    }

    @Test fun pcTileWhileUnpairedIsNotSent() {
        goToTiles()
        compose.onNodeWithTag("tile-3").performClick()
        compose.onNodeWithTag("feedback").assertTextContains("Nothing was sent", substring = true)
    }

    @Test fun editTileToCustomHotkeyAndItSurvivesRestart() {
        goToTiles()
        compose.onNodeWithTag("edit-toggle").performClick()
        compose.onNodeWithTag("tile-5").performClick()
        compose.onNodeWithTag("kind-PC_HOTKEY").performClick()
        compose.onNodeWithTag("mod-Shift").performClick()
        compose.onNodeWithTag("key-field").performTextInput("m")
        compose.onNodeWithText("Will send: Ctrl+Shift+M").assertIsDisplayed()
        compose.onNodeWithTag("label-field").performTextInput("Teams mute")
        compose.onNodeWithTag("editor-save").performClick()
        compose.onNodeWithTag("edit-toggle").performClick()

        app.layouts.awaitWrites()
        // A fresh repository reading the same file is what the app sees after a restart.
        val reloaded = LayoutRepository(File(app.filesDir, "layout.json")).layout.value
        assertEquals("Teams mute", reloaded.tile(0, 5).label)
        assertEquals(PcHotkey("Ctrl+Shift+M"), reloaded.tile(0, 5).action)
    }

    @Test fun clockStylesAndSkyCanBeChanged() {
        // Outside Edit mode a tap on the clock does nothing.
        compose.onNodeWithTag("clock-area").performClick()
        compose.onNodeWithTag("clock-options").assertDoesNotExist()
        compose.onNodeWithTag("edit-toggle").performClick()
        compose.onNodeWithTag("clock-edit").assertIsDisplayed()
        compose.onNodeWithTag("clock-area").performClick()
        compose.onNodeWithTag("clock-options").assertIsDisplayed()
        compose.onNodeWithTag("clock-preview").assertIsDisplayed()
        compose.onNodeWithTag("style-ANALOG").performClick()
        compose.onNodeWithTag("style-FLIP").performClick()
        compose.onNodeWithTag("font-ROUNDED").performScrollTo().performClick()
        compose.onNodeWithTag("color-GREEN").performScrollTo().performClick()
        compose.onNodeWithTag("digits-SLIDE").performScrollTo().performClick()
        compose.onNodeWithTag("toggle-seconds").performScrollTo().performClick()
        compose.onNodeWithTag("toggle-sky").performScrollTo().performClick()
        val s = app.display.settings.value
        assertEquals(com.deskdeck.app.data.ClockStyle.FLIP, s.clockStyle)
        assertEquals(com.deskdeck.app.model.ClockFont.ROUNDED, s.clockFont)
        assertEquals(com.deskdeck.app.model.ClockColor.GREEN, s.clockColor)
        assertEquals(com.deskdeck.app.model.DigitMotion.SLIDE, s.digitMotion)
        assertEquals(true, s.showSeconds)
        assertEquals(false, s.showSky)
        compose.onNodeWithTag("clock-done").performClick()
        compose.onNodeWithTag("clock-options").assertDoesNotExist()
        // Survives a restart: a fresh repository reads the same saved values.
        assertEquals(s, com.deskdeck.app.data.DisplaySettingsRepository(app).settings.value)
        app.display.update { com.deskdeck.app.data.DisplaySettings() }
    }

    @Test fun clearAndReorderTiles() {
        goToTiles()
        compose.onNodeWithTag("edit-toggle").performClick()
        compose.onNodeWithTag("tile-0").performClick()
        compose.onNodeWithText("Move later").performClick()
        compose.onNodeWithTag("editor-save").performClick()
        assertEquals(listOf("t2", "t1"), app.layouts.layout.value.page(0).tiles.take(2).map { it.id })
        compose.onNodeWithTag("tile-1").performClick()
        compose.onNodeWithTag("editor-clear").performClick()
        assertTrue(app.layouts.layout.value.tile(0, 1).isEmpty)
    }

    @Test fun dragATileOntoAnotherSwapsThem() {
        goToTiles()
        compose.onNodeWithTag("edit-toggle").performClick()
        val from = compose.onNodeWithTag("tile-1").fetchSemanticsNode().boundsInRoot
        val to = compose.onNodeWithTag("tile-4").fetchSemanticsNode().boundsInRoot
        val step = (to.center - from.center) / 4f
        compose.onNodeWithTag("tile-1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150)
            repeat(4) { moveBy(step) }
        }
        compose.onNodeWithTag("drop-target").assertExists()
        compose.onNodeWithTag("tile-1").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf("t1", "t5", "t3", "t4", "t2", "t6"), app.layouts.layout.value.page(0).tiles.map { it.id })
        // A short press still opens the editor rather than starting a drag.
        compose.onNodeWithTag("tile-0").performClick()
        compose.onNodeWithTag("editor-save").assertIsDisplayed()
    }

    @Test fun gridSizeAndPagesFromEditMode() {
        goToTiles()
        compose.onNodeWithTag("edit-toggle").performClick()
        compose.onNodeWithTag("edit-grid").performClick()
        compose.onNodeWithTag("grid-3x4").performClick()
        assertEquals(com.deskdeck.app.model.GridSize(3, 4), app.layouts.layout.value.grid)
        compose.onNodeWithTag("add-page").performClick()
        compose.waitForIdle()
        assertEquals(2, app.layouts.layout.value.pageCount)
        compose.onNodeWithTag("delete-page").performClick()
        compose.onNodeWithTag("confirm-delete-page").performClick()
        assertEquals(1, app.layouts.layout.value.pageCount)
        app.layouts.update { com.deskdeck.app.model.Defaults.layout() }
    }

    @Test fun tappingAnEmptyTileOpensTheEditor() {
        goToTiles()
        app.layouts.update { it.replace(0, 2, com.deskdeck.app.model.Tile("empty")) }
        compose.onNodeWithTag("tile-2").performClick()
        compose.onNodeWithTag("editor-save").assertIsDisplayed()
        app.layouts.update { com.deskdeck.app.model.Defaults.layout() }
    }

    @Test fun statsPageIsLeftOfHome() {
        compose.onNodeWithTag("media-card").assertIsDisplayed()
        compose.onNodeWithTag("page-dot-0").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("stats-page").assertIsDisplayed()
        compose.onNodeWithTag("page-name").assertTextEquals("PC stats")
    }

    @Test fun clipboardSyncIsOffUntilTurnedOn() {
        assertEquals(false, app.display.settings.value.clipboardSync)
        compose.onNodeWithTag("clipboard-button").performClick()
        compose.onNodeWithTag("clipboard-sheet").assertIsDisplayed()
        compose.onNodeWithTag("clipboard-switch").performClick()
        compose.waitForIdle()
        assertEquals(true, app.display.settings.value.clipboardSync)
        compose.onNodeWithTag("clipboard-switch").performClick()
        compose.waitForIdle()
        assertEquals(false, app.display.settings.value.clipboardSync)
    }

    @Test fun filesNeedAConnectedPc() {
        compose.onNodeWithTag("files-button").performClick()
        compose.onNodeWithTag("files-sheet").assertIsDisplayed()
        compose.onNodeWithText("Connect to your PC first.").assertIsDisplayed()
    }

    @Test fun rotateButtonSwitchesBetweenLandscapeAndPortrait() {
        compose.onNodeWithTag("rotate-button").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertTrue(app.display.settings.value.portrait)
        org.junit.Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, compose.activity.requestedOrientation)
        compose.onNodeWithTag("rotate-button").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertFalse(app.display.settings.value.portrait)
        org.junit.Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation)
    }
}
