package com.arcanatable.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.arcanatable.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val PHONE = "w372dp-h862dp-port-420dpi" // the owner's Fold, closed

private fun shoot(activity: android.app.Activity, name: String) {
    val png = UiTestSupport.screenshot(activity, name)
    File(png.parentFile, "$name.jpg").outputStream().use { BitmapFactory.decodeFile(png.path).let { b -> Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true) }.compress(Bitmap.CompressFormat.JPEG, 60, it) }
}

/** Owner, Dec 28: "YES · ALWAYS" and "No" were drawn over each other. The real app, the real questions, every pop-up button measured. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class ChimeraPopupScreensTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun question(type: String, prompt: String) = JSONObject().put("type", type).put("id", "q").put("prompt", prompt)

    private fun check(name: String, decision: JSONObject, maxHeight: Int, vararg wanted: String) {
        UiTestSupport.settle(rule, 800)
        rule.activity.runOnUiThread {
            val t = checkNotNull(rule.activity.tableController); t.homeOpen = false; t.argentumPendingDecision = decision
        }
        UiTestSupport.settle(rule, 1_200)
        shoot(rule.activity, name)
        val density = rule.density.density
        val popup = rule.onNodeWithTag("chimera-popup").fetchSemanticsNode()
        val buttons = rule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("chimera-popup"))).fetchSemanticsNodes()
            .map { (it.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "?") to it.boundsInRoot }
        println("POPUP $name ${popup.size.width / density} x ${popup.size.height / density} dp: " + buttons.joinToString { "${it.first} ${it.second}" })
        for (w in wanted) assertTrue("$name: no $w in ${buttons.map { it.first }}", buttons.any { it.first.equals(w, ignoreCase = true) })
        for (i in buttons.indices) for (j in i + 1 until buttons.size) {
            val (a, ra) = buttons[i]; val (b, rb) = buttons[j]
            val gap = maxOf(rb.left - ra.right, ra.left - rb.right, rb.top - ra.bottom, ra.top - rb.bottom) / density
            assertTrue("$name: \"$a\" and \"$b\" are ${gap}dp apart", gap >= 7.5f)
        }
        buttons.forEach { (n, r) -> assertTrue("$name: \"$n\" is ${r.height / density}dp tall", r.height / density >= 47f) }
        assertTrue("$name is ${popup.size.height / density}dp tall", popup.size.height / density <= maxHeight)
    }

    @Test fun payLife() = check("pay-life", question("YesNoDecision", "Do you want to pay 3 life?"), 200, "Yes", "No", "YES · ALWAYS THIS TURN", "VIEW TABLE")
    @Test fun trigger() = check("trigger", question("YesNoDecision", "Soul Warden: Gain 1 life?").put("alwaysAvailable", true), 260, "Yes", "No", "NO · ALWAYS THIS GAME")
    @Test fun batch() = check("batch", question("BatchYesNoDecision", "Use this ability for each of the 4 triggers?"), 340, "VIEW TABLE")
    @Test fun options() = check("options", question("ChooseOptionDecision", "Choose a creature type")
        .put("options", JSONArray(listOf("Artificer", "Construct", "Human", "Thopter"))), 460, "Artificer", "Thopter", "VIEW TABLE")
    @Test @Config(qualifiers = "w820dp-h700dp-420dpi") fun payLifeUnfolded() = check("pay-life-open", question("YesNoDecision", "Do you want to pay 3 life?"), 200, "Yes", "No", "VIEW TABLE")
}

/** Owner, Dec 28: "The pinch to zoom is capped?" Two fingers make cards as big as wanted, and the place scrolls. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class ChimeraPinchScreensTest {
    @get:Rule val rule: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity> = createAndroidComposeRule<ComponentActivity>()
    private val cards = (1..8).map { GameCard(it, "Card $it", "Creature", Color.DarkGray) }

    private fun cardWidth(n: Int) = rule.onAllNodesWithText("Card $n").fetchSemanticsNodes().first().size.width / rule.density.density

    private fun spread(tag: String, out: Boolean) {
        rule.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput {
            val near = 40f; val far = width * 0.45f
            val (from, to) = if (out) near to far else far to near
            val y = minOf(height * 0.3f, 300f)
            pinch(Offset(centerX - from, y), Offset(centerX - to, y), Offset(centerX + from, y), Offset(centerX + to, y))
        }
        rule.waitForIdle()
    }

    private fun resize(name: String, tag: String) {
        rule.waitForIdle(); shoot(rule.activity, "$name-1-fit")
        val fitted = cardWidth(1)
        spread(tag, out = true); shoot(rule.activity, "$name-2-big")
        val big = cardWidth(1)
        println("PINCH $name fitted $fitted big $big")
        assertTrue("$name: $fitted to $big", big > fitted * 1.6f)
        rule.onNodeWithTag("chimera-fit-cards", useUnmergedTree = true).performScrollTo()
        rule.waitForIdle(); shoot(rule.activity, "$name-3-end")
        rule.onNodeWithTag("chimera-fit-cards", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(fitted, cardWidth(1), 1f)
    }

    @Test fun hand() {
        rule.setContent { BoxWithConstraints(Modifier.fillMaxSize()) {
            val h = maxHeight * 0.6f
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                HandSheet(cards, false, h, null, false, true, true, false, emptyList(), 2,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, argentumMode = true, argentumPrimaryLabel = "PASS", legalActionCount = 3)
            }
        } }
        resize("hand", "hand-grid")
    }

    @Test fun table() {
        val zoom = mutableFloatStateOf(1f)
        rule.setContent { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PlayerOverview(player = TablePlayer(id = "p", name = "YOU", battlefield = cards), index = 0, modifier = Modifier.fillMaxWidth(), compact = true,
                turnNumber = 1, phaseName = "MAIN", turnTime = null, showTurnTimer = false, onToggleTimer = {}, onMoveUp = {}, onMoveDown = {}, onOpen = {},
                onZone = {}, onPreview = {}, onPublicPreview = {}, canReorder = false, tableZoom = zoom, onTableZoomEnd = {}, chimeraAutoExpand = true, chimeraFitHeightDp = 420f)
        } }
        resize("table", "table-card-zoom")
    }

    @Test fun logSearch() {
        val text = listOf("Turn 1 (You)", "You cast Sol Ring", "Turn 2 (Animar)", "Animar cast Grizzly Bears", "Grizzly Bears deals 2 damage to You", "You: 40 → 38 (−2), combat damage")
        rule.setContent { GameLogDialog(entries = text, ownership = listOf(null, true, null, false, false, true), turnMarkers = text.map { it.startsWith("Turn") },
            types = listOf("turnChanged", "stack_add", "turnChanged", "stack_add", "damage", "life"), previewableCards = emptyList(), onPreviewCard = { _, _ -> }, onDismiss = {}) }
        rule.waitForIdle(); shoot(rule.activity, "log-1-all")
        rule.onNodeWithTag("log-search").performTextInput("bears")
        rule.waitForIdle(); shoot(rule.activity, "log-2-bears")
        rule.onNodeWithText("Grizzly Bears deals", substring = true).assertExists()
        rule.onNodeWithText("Sol Ring", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Combat & damage").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Animar cast", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Grizzly Bears deals", substring = true).assertExists()
    }

    private val rich = GameCard(1, "Serra Angel", "Creature — Angel", Color(0xFFC9B98A), oracleText = "Flying, vigilance", power = "8", toughness = "8", basePower = 4, baseToughness = 4,
        counters = mapOf("+1/+1" to 2, "shield" to 1), damage = 3, attachments = listOf("Lightning Greaves (Equipment)"), facts = listOf("Goaded by AI · Bello: must attack, and not them if able"),
        added = listOf(CardAddition("Haste: This creature can attack and {T} as soon as it comes under your control.", "Lightning Greaves"), CardAddition("{T}: Add one mana of any color.", "Cryptolith Rite")))

    @Test fun cardDetails() {
        rule.setContent { ChimeraCardView(rich, {}) }
        rule.waitForIdle(); shoot(rule.activity, "card-1-view")
        for (t in listOf("Counters", "Added abilities", "from Cryptolith Rite", "Lightning Greaves (Equipment)")) rule.onAllNodesWithText(t, substring = true, useUnmergedTree = true).onFirst().performScrollTo().assertIsDisplayed()
        shoot(rule.activity, "card-2-end")
    }

    @Test fun actionSheetDetails() {
        rule.setContent { ArgentumActionSheet(card = rich, choices = StudioPreviews.actions(), hidManaAbilities = false, busy = false, onChoose = {}, onDismiss = {}) }
        rule.waitForIdle(); shoot(rule.activity, "card-3-sheet")
        // the actions are in sight without scrolling, and the details follow them
        val first = rule.onNodeWithTag("card-details", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val actions = rule.onNodeWithText("WHAT YOU CAN DO NOW", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(actions.top < first.top)
    }

    @Test fun plainCard() { rule.setContent { ChimeraCardView(cards[0].copy(oracleText = "Trample"), {}) }; rule.waitForIdle(); shoot(rule.activity, "card-4-plain") }

    /** Owner, Dec 29: what a player chose is a note that goes by itself; tapping it closes it sooner. */
    @Test fun notesCloseByThemselves() {
        ChimeraNotes.clear(); ChimeraNotes.add("AI · Hazel picked Squirrel"); ChimeraNotes.add("AI · Bello chose the color green"); ChimeraNotes.changeSeconds(4f)
        rule.mainClock.autoAdvance = false
        rule.setContent { Column(Modifier.fillMaxWidth()) { ChimeraNoteRows() } }
        rule.mainClock.advanceTimeBy(1_000); shoot(rule.activity, "notes")
        rule.onNodeWithText("AI · Hazel picked Squirrel").assertIsDisplayed().performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("AI · Hazel picked Squirrel").assertDoesNotExist()
        rule.onNodeWithText("AI · Bello chose the color green").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(4_000)
        rule.onNodeWithText("AI · Bello chose the color green").assertDoesNotExist()
        assertTrue(ChimeraNotes.timeMs("x".repeat(150), 4f) > 10_000)
    }

    @Test fun stackPileHides() {
        val stack = listOf("Cultivate", "Counterspell").map { ArgentumStackItem(it, it, "AI · Bello", false, null, emptyList()) }
        rule.setContent { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) { StackPile(stack) {} } }
        rule.waitForIdle(); shoot(rule.activity, "stack-1-open")
        rule.onNodeWithTag("stack-pile-hide", useUnmergedTree = true).performClick(); rule.waitForIdle(); shoot(rule.activity, "stack-2-hidden")
        rule.onNodeWithTag("stack-pile", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("stack-pile-tab", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onNodeWithTag("stack-pile", useUnmergedTree = true).assertExists()
    }

    /** Owner, Dec 29: a swipe in the opening hand was dropped whenever a card passed the middle. One slow drag across it. */
    private fun openingHand(name: String) {
        rule.setContent { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            ChimeraOpeningCatalogue(Modifier.fillMaxSize(), cards.take(7), false, emptySet(), {}, 0) } }
        rule.waitForIdle(); shoot(rule.activity, "$name-1")
        val row = rule.onNodeWithTag("opening-hand-row", useUnmergedTree = true)
        val size = row.fetchSemanticsNode().size
        val card = rule.onNodeWithTag("opening-hand-card", useUnmergedTree = true).fetchSemanticsNode().size
        val steps = 40; val dx = -size.width * 0.9f / steps
        row.performTouchInput { down(Offset(width * 0.95f, centerY)) }
        repeat(steps) {
            row.performTouchInput { moveBy(Offset(dx, 0f)) }
            rule.mainClock.advanceTimeByFrame()
            assertEquals("the row changed size mid-swipe", size, row.fetchSemanticsNode().size)
        }
        shoot(rule.activity, "$name-2-dragging")
        val moved = size.width * 0.9f / (card.width * 0.62f)
        rule.mainClock.advanceTimeBy(300)               // the finger rests, so there is no flick
        row.performTouchInput { advanceEventTime(300); up() }
        rule.waitForIdle(); shoot(rule.activity, "$name-3-settled")
        val at = (1..7).first { rule.onAllNodesWithText("$it of 7", substring = true).fetchSemanticsNodes().isNotEmpty() } - 1
        println("OPENING $name moved $moved cards by finger, settled on $at")
        assertEquals("$name: followed the finger", moved, at.toFloat(), 0.8f)
        row.performTouchInput { click(Offset(width * 0.97f, centerY)) }
        rule.waitForIdle()
        rule.onAllNodesWithText("${at + 1} of 7", substring = true).assertCountEquals(0) // tapping a side card moves to it
    }
    @Test fun openingHandClosed() = openingHand("opening-closed")
    @Test @Config(qualifiers = "w820dp-h700dp-420dpi") fun openingHandOpen() = openingHand("opening-open")

    @Test fun revealed() {
        val list = JSONArray(listOf("Forest", "Island", "Serra Angel").map { JSONObject().put("name", it).put("typeLine", "Card") })
        ChimeraRevealedCards.clear(); ChimeraRevealedCards.receive(JSONObject().put("title", "AI · Bello's library · Cultivate").put("cards", list))
        rule.setContent { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) { ChimeraRevealedPopup(null, 60f) } }
        rule.mainClock.advanceTimeBy(600); shoot(rule.activity, "reveal")
        rule.onNodeWithText("From AI · Bello's library", useUnmergedTree = true).assertIsDisplayed()
        ChimeraRevealedCards.clear()
    }
}
