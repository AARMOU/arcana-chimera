package com.arcanatable.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.arcanatable.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Owner, Dec 29: the lessons were written for the Grid hand, and the hand opens in Catalogue. Every step of every lesson
 * that points at the hand, with the app's own lesson text, highlight, drawer and progress rules: what is highlighted must
 * be the card the text names, and one touch in the middle of the highlight must do what the step asks. In Catalogue and
 * Grid, in the standard drawer and in a hand design, with the wanted card first and last in the hand.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w372dp-h862dp-port-420dpi")
class ChimeraLessonScreensTest {
    @get:Rule val rule: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity> = createAndroidComposeRule<ComponentActivity>()

    private val lessons = studioTutorialLessons(parseTutorialLessons(File("src/main/assets/tutorials/catalog.json").readText()))
    // the practice boards' hands (ChimeraTutorialBoards)
    private val hands = mapOf(
        "first-turn" to listOf("Forest", "Elvish Mystic", "Grizzly Bears", "Forest", "Forest", "Forest", "Forest"),
        "stack" to listOf("Giant Growth", "Elvish Mystic", "Forest", "Forest", "Forest", "Forest"))
    private val tour = listOf("Forest", "Elvish Mystic", "Giant Growth", "Forest", "Forest")

    private var hand by mutableStateOf(emptyList<GameCard>())
    private var style by mutableStateOf("catalogue")
    private var inDesign by mutableStateOf(false)
    private val opened = mutableListOf<String>()
    private val held = mutableListOf<String>()

    @After fun done() { TutorialCoachState.model = null; TutorialActions.onGesture = null }

    private fun show() = rule.setContent {
        val screen = LocalConfiguration.current
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.52f).background(darkTableColors.panel).verticalScroll(rememberScrollState())) {
                HandSheet(hand, false, (screen.screenHeightDp * 0.52f).dp, null, false, true, true, false, emptyList(), 0,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, { opened += it.name }, { _, _ -> }, argentumMode = true, argentumPrimaryLabel = "PASS PRIORITY", legalActionCount = 4,
                    onUndo = {}, arrangement = ChimeraHandView.arrangement(style), onPreview = { held += it.name }, turnContext = "Turn 1 · Precombat main · your turn",
                    libraryCount = 30, chimeraOnView = { style = it },
                    studioLayout = if (inDesign) ChimeraHandStock.layout(screen.screenWidthDp.toFloat(), screen.screenHeightDp.toFloat(), 1f, style, 0.52f) else null)
            }
            TutorialLayer(base = true)
        }
    }

    private fun highlight(step: ArcanaLessonStep, where: String): Rect {
        rule.waitForIdle()
        val id = TutorialTargets.resolve(checkNotNull(step.target), rule.activity.window.decorView.rootView)
        assertNotNull("$where: nothing is highlighted", id)
        return TutorialTargets.bounds.getValue(id!!)
    }

    private fun walk(lesson: ArcanaLesson, order: List<String>, where: String): Int {
        val practice = lesson.id in hands
        val run = TutorialRun(lesson, practice)
        TutorialActions.onGesture = { target, kind -> run.signal(kind, target) }
        hand = order.mapIndexed { i, n -> GameCard(i + 1, n, if (n == "Forest") "Basic Land" else "Creature", Color.DarkGray) }
        var checked = 0
        while (!run.finished) {
            val step = run.step!!; val at = run.index; val here = "$where ${lesson.id}/${step.id}"
            val target = step.target.orEmpty()
            if (!target.startsWith("hand-card:") && target !in setOf("hand-grid", "hand-view", "hand-drawer-grip")) {
                if (step.actionKind == "event") run.signal("event", step.event!!) else run.next()
                continue
            }
            checked++
            rule.runOnIdle { TutorialCoachState.model = TutorialCoachModel(lesson, at, practice, { run.next() }, {}) }
            val hole = highlight(step, here)
            assertTrue("$here: the highlight is ${hole.width} x ${hole.height}", hole.width > 8f && hole.height > 8f)
            if (checked == 1) shootLesson(where, lesson.id)
            opened.clear(); held.clear()
            if (target.startsWith("hand-card:")) {
                val name = target.removePrefix("hand-card:")
                val hold = step.actionKind == "hold"
                rule.onRoot().performTouchInput { if (hold) longClick(hole.center) else click(hole.center) }
                rule.waitForIdle()
                val touched = if (hold) held else opened
                assertEquals("$here: one touch, one card: $touched", 1, touched.size)
                if (name != "any") assertEquals(here, name, touched[0])
                when (step.actionKind) {
                    "event" -> { // the game does it: the card leaves the hand
                        val gone = hand.first { it.name == touched[0] }
                        rule.runOnIdle { hand = hand - gone; TutorialCoachState.model = null; run.signal("event", step.event!!) }
                    }
                    "next" -> run.next()
                    else -> assertTrue("$here: the touch did not finish the step", run.finished || run.index > at)
                }
            } else {
                if (target == "hand-view") {
                    val before = style
                    repeat(2) { rule.onRoot().performTouchInput { click(highlightCentre(step, here)) }; rule.waitForIdle(); if (it == 0) assertTrue(here, style != before) }
                    assertEquals(here, before, style)
                }
                run.next()
            }
        }
        rule.runOnIdle { TutorialCoachState.model = null }
        return checked
    }
    private fun highlightCentre(step: ArcanaLessonStep, where: String) = highlight(step, where).center

    private fun shootLesson(where: String, id: String) {
        if (!where.contains("first")) return
        val name = "lesson-$id-" + where.replace(Regex("[^a-z]+"), "-")
        val png = UiTestSupport.screenshot(rule.activity, name)
        File(png.parentFile, "$name.jpg").outputStream().use { out ->
            android.graphics.BitmapFactory.decodeFile(png.path).let { android.graphics.Bitmap.createScaledBitmap(it, it.width / 2, it.height / 2, true) }
                .compress(android.graphics.Bitmap.CompressFormat.JPEG, 60, out)
        }
    }

    private fun every(view: String, design: Boolean) {
        style = view; inDesign = design; show()
        var checked = 0
        for (lesson in lessons) {
            val order = hands[lesson.id] ?: tour
            for ((name, cards) in listOf("first" to order, "last" to order.reversed()))
                checked += walk(lesson, cards, "$view ${if (design) "design" else "drawer"} $name")
        }
        println("PINCH lessons $view design=$design: $checked hand steps")
        assertTrue("only $checked steps point at the hand", checked >= 24)
    }

    @Test fun catalogue() = every("catalogue", false)
    @Test fun grid() = every("grid", false)
    @Test fun catalogueInADesign() = every("catalogue", true)
    @Test fun gridInADesign() = every("grid", true)
}
