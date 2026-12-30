package com.arcanatable.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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

/** Owner, Dec 29: the list of ten requests. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class ChimeraRequestsScreensTest {
    @get:Rule val rule: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity> = createAndroidComposeRule<ComponentActivity>()
    private val cards = (1..8).map { GameCard(it, "Card $it", "Creature", Color.DarkGray) }
    private fun dp(px: Float) = px / rule.density.density
    private fun bounds(text: String, substring: Boolean = false) = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot

    /** The whole card, also where it is scrolled or slides out of view (and at the size it is drawn). */
    private fun card(n: Int): androidx.compose.ui.geometry.Rect = rule.onAllNodesWithText("Card $n").fetchSemanticsNodes().first().layoutInfo.coordinates.let { c ->
        var root = c; while (root.parentLayoutCoordinates != null) root = root.parentLayoutCoordinates!!
        root.localBoundingBoxOf(c, clipBounds = false)
    }

    private fun cardsArea() = listOf("hand-grid", "hand-catalogue").firstNotNullOf { rule.onAllNodesWithTag(it, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull() }

    /** The standard drawer ([design] null) or a hand design, in a drawer [fraction] of the screen high. */
    @androidx.compose.runtime.Composable
    private fun Drawer(fraction: Float, design: StudioLayout?, n: Int = 8, arrangement: HandArrangement = HandArrangement.parse(null), onView: ((String) -> Unit)? = null) {
        val screen = androidx.compose.ui.platform.LocalConfiguration.current
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(fraction).background(darkTableColors.panel).verticalScroll(rememberScrollState())) {
                HandSheet(cards.take(n), false, (screen.screenHeightDp * fraction).dp, null, false, true, true, false, emptyList(), 0,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, argentumMode = true, argentumPrimaryLabel = "PASS PRIORITY", legalActionCount = 4,
                    onUndo = {}, arrangement = arrangement, chimeraOnView = onView, playableIds = setOf(1, 2, 3), turnContext = "Turn 1 · Precombat main · your turn",
                    libraryCount = 91, studioLayout = design)
            }
        }
    }

    /** The cards take the room the drawer has, and the big one is in the middle, for the first, a middle and the last card. */
    @Test fun catalogueFillsTheDrawer() {
        val fraction = mutableFloatStateOf(0.52f); val count = androidx.compose.runtime.mutableIntStateOf(8)
        rule.setContent { Drawer(fraction.floatValue, null, count.intValue) }
        val heights = listOf(0.52f, 0.7f, 0.95f).mapIndexed { i, f ->
            fraction.floatValue = f; rule.waitForIdle(); shoot(rule.activity, "catalogue-${i + 1}")
            cardsArea().boundsInRoot.height
        }
        assertTrue("grows: $heights", heights[1] > heights[0] + 50f && heights[2] > heights[1] + 50f)
        for (n in listOf(8, 3, 2, 1)) {
            count.intValue = n; fraction.floatValue = 0.52f; rule.waitForIdle()
            repeat(n) { at ->
                val area = cardsArea().boundsInRoot
                val big = card(at + 1)
                val off = dp(big.center.x - area.center.x)
                println("PINCH centre card ${at + 1} of $n: $off")
                assertTrue("card ${at + 1} of $n is ${off}dp off the middle", kotlin.math.abs(off) < 2f)
                if (n == 8 && at in listOf(0, 3, 7)) shoot(rule.activity, "catalogue-card-${at + 1}")
                if (at < n - 1) { // tapping the card at the right brings it to the middle
                    rule.onRoot().performTouchInput { click(Offset(area.right - 12f, area.center.y)) }; rule.waitForIdle()
                }
            }
            // back to the first card for the next hand
            rule.onNodeWithTag("hand-grid", useUnmergedTree = true).performTouchInput { repeat(4) { swipeRight(durationMillis = 80) } }; rule.waitForIdle()
        }
    }

    /** Owner, Dec 29: dragging the drawer in Grid view made every card jump when the rows changed. No card may leap between two frames. */
    private fun gridGlides(name: String, design: StudioLayout?) {
        val fraction = mutableFloatStateOf(0.45f)
        rule.setContent { Drawer(fraction.floatValue, design, 6, HandArrangement.AUTO_FIT) }
        rule.waitForIdle()
        fun places() = (1..6).map { card(it) }
        fun perRow(p: List<androidx.compose.ui.geometry.Rect>) = p.count { kotlin.math.abs(it.top - p[0].top) < 2f }
        rule.mainClock.autoAdvance = false
        val seen = linkedSetOf<Int>(); var worst = 0f; var before = places(); var shot = 0
        for (f in (45..95).map { it / 100f } + (95 downTo 45).map { it / 100f }) {
            fraction.floatValue = f
            repeat(2) {
                rule.mainClock.advanceTimeByFrame()
                val now = places()
                // the drawer's own top moves with the finger; the cards are compared with it
                val top = cardsTop(now) - cardsTop(before)
                now.zip(before).forEach { (a, b) -> worst = maxOf(worst, dp(kotlin.math.abs(a.left - b.left)), dp(kotlin.math.abs(a.top - b.top - top)), dp(kotlin.math.abs(a.width - b.width))) }
                before = now
            }
            val p = places(); seen += perRow(p)
            if (perRow(p) !in listOf(1, 2, 3, 6) && shot++ < 2) shoot(rule.activity, "$name-moving-$shot")
        }
        rule.mainClock.autoAdvance = true; rule.waitForIdle()
        for (f in listOf(0.45f, 0.7f, 0.95f)) { fraction.floatValue = f; rule.waitForIdle(); shoot(rule.activity, "$name-${(f * 100).toInt()}"); val p = places()
            println("PINCH $name at $f: ${perRow(p)} per row, ${dp(p[0].width)} wide") }
        println("PINCH $name rows seen $seen, largest move in a frame $worst dp")
        assertTrue("the rows never changed: $seen", seen.count { it in listOf(2, 3) } == 2)
        assertTrue("$name: a card leapt $worst dp in one frame", worst < 60f)
    }
    private fun cardsTop(p: List<androidx.compose.ui.geometry.Rect>) = p.minOf { it.top }
    private fun design(cards: String) = ChimeraHandStock.layout(372f, 862f, 1f, cards, 0.6f)
    @Test fun gridGlidesInTheDrawer() = gridGlides("grid", null)
    @Test fun gridGlidesInADesign() = gridGlides("grid-design", design("grid"))

    /** Owner, Dec 29: one button in the drawer swaps Grid and Catalogue, in the standard drawer and in a hand design. */
    @Test fun gridCatalogueButton() {
        val inDesign = androidx.compose.runtime.mutableStateOf(false)
        val style = androidx.compose.runtime.mutableStateOf("catalogue")
        rule.setContent {
            if (inDesign.value) Drawer(0.6f, design(style.value)) { style.value = it }
            else Drawer(0.6f, null, arrangement = ChimeraHandView.arrangement(style.value)) { style.value = it }
        }
        for (d in listOf(false, true)) {
            inDesign.value = d; style.value = "catalogue"; rule.waitForIdle(); shoot(rule.activity, "view-${if (d) "design" else "drawer"}-1")
            rule.onNodeWithContentDescription("Show hand as a grid", useUnmergedTree = true).performClick(); rule.waitForIdle()
            assertEquals("grid", style.value); shoot(rule.activity, "view-${if (d) "design" else "drawer"}-2")
            rule.onAllNodesWithText("1/8", substring = true, useUnmergedTree = true).assertCountEquals(0) // Catalogue's caption
            rule.onNodeWithContentDescription("Show hand as Catalogue", useUnmergedTree = true).performClick(); rule.waitForIdle()
            assertEquals("catalogue", style.value)
            rule.onAllNodesWithText("1/8", substring = true, useUnmergedTree = true).assertCountEquals(1)
        }
    }

    /** The button's choice in a hand design is kept, and designs saved before the button get it in a free place. */
    @Test fun gridCatalogueButtonInSavedDesigns() {
        val prefs = rule.activity.getSharedPreferences("test-hand-view", 0).also { it.edit().clear().commit() }
        val store = StudioStore(prefs, "portrait")
        val old = design("grid").let { l -> l.copy(elements = l.elements.filter { it.binding != "view" }, chimera = 1) }
        store.apply(old)
        ChimeraHandView.choose(store, "catalogue")
        assertEquals("catalogue", store.load()!!.cards); assertEquals("catalogue", store.draft()!!.cards)
        val up = ChimeraHandDesign.upgrade(store.load()!!)
        assertEquals(1, up.elements.count { it.binding == "view" }); assertTrue(up.problems().toString(), up.problems().isEmpty())
        val busy = old.copy(elements = old.elements.map { if (it.binding == "status") it.copy(w = 300f) else it })
        assertEquals(0, ChimeraHandDesign.upgrade(busy).elements.count { it.binding == "view" }) // no room: it is in the ⋮ menu
        for (name in listOf("Duelist's Gauntlet", "Classic")) ChimeraHandLayouts.forPreset(name, 372f, 862f, false)?.let { p ->
            assertEquals(name, 1, p.elements.count { it.binding == "view" }); assertTrue("$name ${p.problems()}", p.problems().isEmpty()) }
    }

    /** 7: the standard drawer, Studio's hand page, and the design in play: every piece in the same place. */
    @Test fun studioStartsFromTheStandardDrawer() {
        val mode = androidx.compose.runtime.mutableIntStateOf(0)
        val f = 0.6f
        ChimeraHandLive.fraction = f; ChimeraHandLive.cards = "catalogue"; ChimeraHandLive.playable = setOf(1, 2, 3)
        ChimeraHandLive.labels = mapOf("pass" to "PASS PRIORITY", "undo" to "UNDO", "actions" to "ACTIONS · 4", "metric1" to "LIBRARY\n91",
            "metric2" to "GRAVEYARD\n0", "metric3" to "EXILE\n0", "commander" to "COMMANDER", "status" to "Hand 8 · Main 1 · 3 playable")
        ChimeraHandLive.enabled = setOf("pass", "undo", "actions", "log", "commander", "metric1", "metric2", "metric3")
        val prefs = rule.activity.getSharedPreferences("test-studio", 0).also { it.edit().clear().commit() }
        val runtime = StudioControlsRuntime(prefs, "portrait")
        rule.setContent {
            val screen = androidx.compose.ui.platform.LocalConfiguration.current
            val layout = StudioHandEditing.layout(runtime, screen.screenWidthDp.toFloat(), screen.screenHeightDp.toFloat())
            when (mode.intValue) {
                0 -> Drawer(f, null)
                1 -> StudioHandWorkspace(runtime, layout, cards, null, {}, true, false, false, bottomPad = 0.dp)
                else -> Drawer(f, layout)
            }
        }
        val names = listOf("Hand 8", "PASS PRIORITY", "UNDO", "ACTIONS · 4", "LOG", "COMMANDER", "LIBRARY\n91", "GRAVEYARD\n0", "EXILE\n0")
        val places = (0..2).map { m ->
            mode.intValue = m; rule.waitForIdle(); shoot(rule.activity, listOf("hand-standard", "hand-studio", "hand-design")[m])
            names.associateWith { bounds(it, it == "Hand 8").center } + ("cards" to cardsArea().boundsInRoot.let { Offset(it.width, it.height) })
        }
        places[0].forEach { (name, at) -> for (m in 1..2) {
            val d = places[m].getValue(name) - at
            println("PINCH studio $name standard $at difference ${dp(d.x)} ${dp(d.y)}")
            assertTrue("$name in ${listOf("", "Studio", "the design")[m]} is off by ${dp(d.x)} x ${dp(d.y)} dp", kotlin.math.abs(dp(d.x)) < 3f && kotlin.math.abs(dp(d.y)) < 3f)
        } }
    }

    /** 1 and 2: Home's labels, and the button that edits the loaded deck. */
    @Test fun home() {
        var edited = 0
        rule.setContent { ArcanaHomeScreen(wide = false, deck = DeckChoice("d", "Slivers", "Sliver Overlord", false), commanderArt = null, argentumActive = false,
            working = false, workingLabel = null, resumeAvailable = false, onResume = {}, onDismissResume = {}, onPlay = {}, onChangeDeck = {}, onImport = {}, onSettings = {},
            onReturnToTable = {}, onEditDeck = { edited++ }) }
        rule.waitForIdle(); shoot(rule.activity, "home")
        val labels = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        println("PINCH home $labels")
        assertTrue("$labels", labels.containsAll(listOf("CHANGE DECK", "IMPORT NEW", "EDIT DECK", "HISTORY")) && labels.all { it == it.uppercase() })
        rule.onNodeWithText("EDIT DECK").performScrollTo().performClick()
        assertEquals(1, edited)
    }

    /** 1: the loaded deck opens on its own card list, its stats include the shuffled games, and leaving goes Home. */
    @Test fun loadedDeckInTheEditor() {
        val saved = mutableListOf<SavedDeck>(); var closed = 0
        rule.activity.getSharedPreferences("arcana_options", 0).edit().putBoolean("deck_builder_intro_seen_v1", true).commit()
        val catalog = SupportedCardCatalog(listOf(SupportedCard("Forest", manaCost = "", typeLine = "Basic Land — Forest", imageUrl = null, custom = false), SupportedCard("Grizzly Bears", manaCost = "{1}{G}", typeLine = "Creature — Bear", imageUrl = null, custom = false)))
        ChimeraDeckEdit.open(ChimeraDeckEdit.Request(null, "Deck\n40 Forest\n20 Grizzly Bears\n", "Bears"))
        rule.setContent { DeckManagerDialog(emptyList(), { catalog }, { saved.addAll(it) }, {}, { closed++ }) }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Bears", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(2_000); rule.waitForIdle()
        assertTrue("a deck only looked at was saved: $saved", saved.isEmpty())
        rule.onNodeWithText("Stats").performClick()
        rule.waitUntil(20_000) { rule.mainClock.advanceTimeBy(400); rule.onAllNodesWithText("T1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        shoot(rule.activity, "editor-stats")
        rule.onNodeWithContentDescription("Back", substring = true).performClick(); rule.waitForIdle()
        assertEquals(1, closed)
    }

    /** 8: boards that open and close while the table scrolls to one of them; it must end at that board's top. */
    @Test fun tableStopsAtTheTopOfABoard() {
        val active = androidx.compose.runtime.mutableIntStateOf(0)
        lateinit var grid: androidx.compose.foundation.lazy.grid.LazyGridState
        rule.setContent {
            grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            androidx.compose.runtime.LaunchedEffect(active.intValue) { grid.animateScrollToItem(active.intValue); ChimeraFollow.settleAt(grid, active.intValue, 1) }
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Fixed(1), Modifier.fillMaxSize(), grid) {
                items(4) { i -> androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().animateContentSize().height(if (i == active.intValue) 1100.dp else 420.dp)) }
            }
        }
        for (next in listOf(2, 1, 2, 0, 1)) {
            active.intValue = next; rule.waitForIdle()
            println("PINCH table $next at ${grid.firstVisibleItemIndex} + ${grid.firstVisibleItemScrollOffset}")
            assertEquals("board", next, grid.firstVisibleItemIndex); assertEquals("top of board $next", 0, grid.firstVisibleItemScrollOffset)
        }
    }

    /** 9: the chip of whoever's turn it is, whole and clear of the arrows. */
    @Test fun chipsFollowTheTurn() {
        val turn = androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent { androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().studioRowScroll()) { repeat(4) { i ->
            androidx.compose.foundation.layout.Box(Modifier.chimeraTurnChip(i == turn.intValue % 4, turn.intValue).size(160.dp, 44.dp)) { androidx.compose.material3.Text("P$i") } } } }
        for (t in listOf(2, 3, 4, 1)) {
            turn.intValue = t; rule.waitForIdle()
            val left = dp(bounds("P${t % 4}").left)
            println("PINCH chip ${t % 4} at $left")
            assertTrue("chip ${t % 4} at $left", left >= -1f && left + 160f <= 374f)
        }
    }

    /** 10: a swipe on a board turns the page; a swipe on a row of cards never does, not even at the row's end. */
    @Test fun swipeBetweenPlayers() {
        lateinit var pager: androidx.compose.foundation.pager.PagerState
        rule.setContent {
            pager = androidx.compose.foundation.pager.rememberPagerState(1) { 4 }
            androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                Column(Modifier.fillMaxSize().nestedScroll(ChimeraKeepSwipe)) {
                    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().testTag("row$page").horizontalScroll(rememberScrollState())) {
                        androidx.compose.foundation.layout.Box(Modifier.size(500.dp, 200.dp)) }
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(300.dp).testTag("board$page"))
                }
            }
        }
        repeat(3) { rule.onNodeWithTag("row1").performTouchInput { swipeLeft() }; rule.waitForIdle() }
        assertEquals(1, pager.currentPage)
        rule.onNodeWithTag("board1").performTouchInput { swipeLeft() }; rule.waitForIdle()
        assertEquals(2, pager.currentPage)
        rule.onNodeWithTag("board2").performTouchInput { swipeRight() }; rule.waitForIdle()
        assertEquals(1, pager.currentPage)
    }
}
