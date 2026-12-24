package com.harithkavish.store.ui

import android.app.Application
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.harithkavish.store.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LookTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val looks = listOf(false, true).flatMap { dark -> listOf(false, true).map { Look(dark, it) } }

    /** Every text on what it is drawn on, over the worst wallpapers there are: white and black. */
    @Test
    fun `every text can be read in every look`() {
        val panel = listOf(R.attr.storeSurface)
        val openCard = listOf(R.attr.storeSurface, R.attr.storeSurfaceRaised)
        val island = listOf(R.attr.storeIsland)
        val pairs = listOf(
            R.attr.storeText to emptyList(), R.attr.storeText to panel, R.attr.storeText to openCard,
            R.attr.storeTextMuted to panel, R.attr.storeTextMuted to openCard, R.attr.storeTextMuted to island,
            R.attr.storeTextFaint to panel, R.attr.storeTextFaint to openCard,
            R.attr.storeUpdate to panel, R.attr.storeUpdate to openCard,
            R.attr.storeOnChosen to island + R.attr.storeChosen,
            R.attr.storeText to panel + R.attr.storeSurfaceHigh,
            R.attr.storeTextMuted to panel + R.attr.storeUpdateSoft,
            R.attr.storeOnAccent to listOf(R.attr.storeAccent),
            R.attr.storeOnUpdate to listOf(R.attr.storeUpdate),
            R.attr.storeOnUpdateContainer to listOf(R.attr.storeUpdateContainer),
            R.attr.storeOnUpdateContainer to listOf(R.attr.storeUpdateContainer, R.attr.storeUpdateProgress),
            R.attr.storeText to listOf(R.attr.storeDialog)
        )
        val problems = mutableListOf<String>()
        for (look in looks) {
            val context = ContextThemeWrapper(app, look.theme)
            val behinds = if (!look.glassy) listOf(context.lookColor(R.attr.storePage))
            else listOf(R.attr.storePage, R.attr.storePageThick).flatMap { veil ->
                listOf(WHITE, BLACK).map { ColorUtils.compositeColors(context.lookColor(veil), it) }
            }
            for (behind in behinds) for ((text, layers) in pairs) {
                val ground = layers.fold(behind) { under, layer -> ColorUtils.compositeColors(context.lookColor(layer), under) }
                val contrast = ColorUtils.calculateContrast(context.lookColor(text), ground)
                if (contrast < 4.5) {
                    val name = app.resources::getResourceEntryName
                    problems += "$look: ${name(text)} on ${layers.map(name)} is ${"%.2f".format(contrast)}"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun `System follows the phone, the other two do not`() {
        assertEquals(Look(dark = false, glassy = false), Look.chosen(app))
        Look.setMode(app, Look.Mode.DARK)
        Look.setFinish(app, Look.Finish.GLASSY)
        assertEquals(Look(dark = true, glassy = true), Look.chosen(app))
    }

    @Test
    @Config(qualifiers = "night")
    fun `at night System is dark and Light stays light`() {
        assertTrue(Look.chosen(app).dark)
        Look.setMode(app, Look.Mode.LIGHT)
        assertEquals(false, Look.chosen(app).dark)
    }

    private companion object {
        const val WHITE = -0x1
        const val BLACK = -0x1000000
    }
}
