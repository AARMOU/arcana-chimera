package com.arcanatable

import com.arcanatable.engine.LocalArgentumHost
import com.arcanatable.engine.LocalSeat
import com.arcanatable.engine.OfflineCardLibrary
import org.arcanachimera.forgehost.ArcanaForgeHost
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Owner, Dec 29: the four hands-on lessons, played from the first step to the last on their practice boards with Forge
 * itself, by a learner who does only what each step says (Arcana's TutorialWalkthroughTest, for Forge). A step that can't
 * be done fails with the game's trace. How a finger does each step in the hand drawer is ChimeraLessonScreensTest's part.
 */
class ChimeraLessonPlayTest {
    private val lessons = parseTutorialLessons(File("src/main/assets/tutorials/catalog.json").readText())
    private val library = OfflineCardLibrary(open = { path -> File("src/main/assets/$path").takeIf(File::exists)?.inputStream() })
    /** Forge's own data, beside the app's sources in the build. */
    private val forgeDir = File("../../../forge/forge-gui")

    private fun host(seats: List<LocalSeat>, board: String?, emit: (JSONObject) -> Unit): ArcanaForgeHost {
        assertTrue("Forge's data is missing at ${forgeDir.absolutePath}", File(forgeDir, "res").isDirectory)
        ArcanaForgeHost.lazyCards = true
        val h = ArcanaForgeHost { emit(it) }
        h.aiStrength = ArcanaForgeHost.AiStrength.OFF
        board?.let { h.setPracticeBoard(it) }
        h.prepare(seats.map { ArcanaForgeHost.Seat(it.name, it.deck, it.commander, it.secondCommander) }) { forgeDir.canonicalPath + "/" }
        return h
    }


    private fun lesson(id: String) = lessons.first { it.id == id }

    /** A learner at the table: the host's messages in, actions out, the lesson watching. */
    private inner class Table(val run: TutorialRun, makeHost: ((JSONObject) -> Unit) -> ArcanaForgeHost) {
        private val inbox = LinkedBlockingQueue<JSONObject>()
        val host = makeHost { inbox.put(it) }
        val detector = TutorialEventDetector()
        var mulliganPending = false
        var snapshot: ArgentumTableSnapshot? = null
        var message: JSONObject? = null
        var mulligan: JSONObject? = null
        var bottom: JSONObject? = null
        val trace = mutableListOf<String>()
        /** Every step the learner was shown. */
        val seen = linkedSetOf<String>()

        /** Reads messages until Forge waits on the learner again. */
        fun settle(timeoutSeconds: Long = 120) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
            while (System.nanoTime() < deadline) {
                val m = inbox.poll(if (waiting()) 300 else 1000, TimeUnit.MILLISECONDS) ?: if (waiting()) return else continue
                when (m.optString("type")) {
                    "error" -> fail("Forge error during ${run.step?.id}: $m\n${trace.joinToString("\n")}")
                    "mulliganDecision" -> {
                        mulligan = m
                        if (mulliganPending) { mulliganPending = false; signal("event", "HandMulliganed") }
                    }
                    "chooseBottomCards" -> bottom = m
                    "stateUpdate" -> {
                        mulligan = null; bottom = null
                        val next = ArgentumTableSnapshot.parse(m.getJSONObject("state"), m.optJSONArray("legalActions") ?: JSONArray(), m.optString("interactionEpoch"))
                        val previous = snapshot
                        snapshot = next; message = m
                        trace += "  state ${next.stepKey} turn ${next.turnNumber} active=${next.activePlayer} stack=${next.stack.map { it.name }} legal=${next.legalActions.map { it.getJSONObject("action").optString("type") }.distinct()}"
                        detector.detect(previous, next, { run.step }) { signal("event", it) }
                    }
                }
            }
            if (!waiting()) fail("Timed out waiting for Forge during ${run.step?.id}\n${trace.joinToString("\n")}")
        }

        private fun waiting(): Boolean = mulligan != null || bottom != null ||
            (message?.optBoolean("interactive", true) == true && inbox.isEmpty())

        fun signal(kind: String, key: String) {
            val before = run.step?.id
            if (run.signal(kind, key)) trace += "    $kind $key: $before -> ${run.step?.id ?: "DONE"}"
        }

        fun legal(): List<JSONObject> = snapshot?.legalActions.orEmpty()
        fun actionOf(type: String, predicate: (JSONObject) -> Boolean = { true }) =
            legal().firstOrNull { it.getJSONObject("action").optString("type") == type && predicate(it.getJSONObject("action")) }

        fun serverId(card: GameCard) = snapshot!!.serverCardIds.getValue(card.id)
        val you get() = snapshot!!.players[snapshot!!.viewingPlayer]

        /** Sends a legal action the way the app does (PlayCardDecision wrapping included). */
        fun submit(action: JSONObject) {
            val m = message!!
            val decision = m.optJSONObject("pendingDecision")
            val type = action.optString("type")
            val outbound = if (decision?.optString("type") == "PlayCardDecision" && type in setOf("CastSpell", "PlayLand"))
                JSONObject().put("type", "SubmitDecision").put("playerId", decision.optString("playerId"))
                    .put("response", JSONObject().put("type", "PlayCardResponse").put("decisionId", decision.optString("id")).put("action", JSONObject(action.toString())))
            else action
            trace += "  learner: $type during ${run.step?.id}"
            if (type == "PassPriority") detector.passPending = true
            message = null // wait for the reply
            host.handleFrom(LocalArgentumHost.HUMAN_ID.value, JSONObject().put("type", "submitAction").put("interactionEpoch", m.getString("interactionEpoch")).put("action", outbound))
            settle()
        }

        fun pass() {
            val pass = actionOf("PassPriority") ?: return declareAttackers(all = false)
            submit(pass.getJSONObject("action"))
        }

        fun declareAttackers(all: Boolean) {
            val info = legal().firstOrNull { it.getJSONObject("action").optString("type") == "DeclareAttackers" }
                ?: throw AssertionError("No PassPriority or DeclareAttackers to continue during ${run.step?.id}\n${trace.joinToString("\n")}")
            val plan = ArgentumAttackPlan.from(info)!!
            submit(plan.buildAction(if (all) plan.options.associate { it.attackerId to it.targets.first() } else emptyMap()))
        }

        fun send(type: String, extra: JSONObject = JSONObject()) {
            trace += "  learner: $type during ${run.step?.id}"
            mulligan = null; bottom = null; message = null
            host.handleFrom(LocalArgentumHost.HUMAN_ID.value, JSONObject(extra.toString()).put("type", type))
            settle()
        }
    }

    /** Plays [lessonId] to the end, failing on the first step a learner can't complete. */
    private fun walk(lessonId: String, makeHost: ((JSONObject) -> Unit) -> ArcanaForgeHost, attack: Boolean) {
        val table = Table(TutorialRun(lesson(lessonId), practice = true), makeHost)
        try {
            table.host.handleFrom(LocalArgentumHost.HUMAN_ID.value, JSONObject().put("type", "createQuickGameLobby"))
            table.settle()
            var actions = 0
            while (!table.run.finished) {
                check(actions++ < 120) { "Lesson $lessonId never finished\n${table.trace.joinToString("\n")}" }
                val step = table.run.step!!
                table.seen += step.id
                val before = step.id
                table.trace += "STEP ${table.run.index + 1} ${step.id} (${step.actionKind}${step.event?.let { ":$it" }.orEmpty()})"
                when (step.actionKind) {
                    "next" -> table.run.next()
                    "tap" -> table.signal("tap", step.target ?: "")
                    "hold" -> {
                        val target = step.target ?: ""
                        val zone = target.substringBefore(':')
                        val any = table.you.let { if (zone == "hand-card") it.hand else it.battlefield }.firstOrNull()?.name
                        table.signal("hold", if (target.endsWith(":any") && any != null) "$zone:$any" else target)
                    }
                    // The game already did it (the lesson caught up): the coach shows NEXT.
                    "event" -> if (table.run.satisfied) table.run.next() else learnerActsFor(table, step, attack)
                }
                if (!table.run.finished && table.run.step?.id == before && step.actionKind != "next")
                    fail("Lesson $lessonId is stuck at step ${table.run.index + 1} \"${step.title}\" (${step.id}).\n${table.trace.joinToString("\n")}")
            }
            assertTrue(table.run.finished)
            // Following every instruction, nothing may be skipped: each explanation was on screen.
            val skipped = table.run.lesson.steps.map { it.id }.filterNot { it in table.seen }
            assertTrue("Lesson $lessonId skipped steps a learner should see: $skipped\n${table.trace.joinToString("\n")}", skipped.isEmpty())
            println("Lesson $lessonId completed:\n${table.trace.joinToString("\n")}")
        } finally {
            table.host.shutdown()
        }
    }

    /** What the coach text asks the learner to do for an event step. */
    private fun learnerActsFor(table: Table, step: ArcanaLessonStep, attack: Boolean) {
        when (step.event) {
            "LandPlayed" -> {
                val land = table.you.hand.first { "land" in it.type.lowercase() }
                val play = table.actionOf("PlayLand") { it.optString("cardId") == table.serverId(land) }
                    ?: return fail("No PlayLand for ${land.name}; offered ${table.legal().map { it.getJSONObject("action") }}")
                table.submit(play.getJSONObject("action"))
            }
            "ManaAdded" -> {
                val lands = table.you.battlefield.filter { "land" in it.type.lowercase() && !it.tapped }.map(table::serverId).toSet()
                val ability = table.legal().firstOrNull { info ->
                    val a = info.getJSONObject("action")
                    a.optString("type").contains("Activate") && (a.optString("sourceId") in lands || a.optString("cardId") in lands)
                } ?: return fail("Step \"${step.title}\": Forge offers no mana ability for an untapped land. Offered: " +
                    table.legal().map { it.getJSONObject("action").optString("type") } + "\n${table.trace.joinToString("\n")}")
                table.submit(ability.getJSONObject("action"))
            }
            "SpellCast" -> {
                val name = step.target?.removePrefix("hand-card:")
                val card = table.you.hand.firstOrNull { it.name == name } ?: return fail("No $name in hand ${table.you.hand.map { it.name to it.type }}, battlefield ${table.you.battlefield.map { it.name to it.type }}")
                val cast = table.actionOf("CastSpell") { it.optString("cardId") == table.serverId(card) }
                    ?: return fail("No CastSpell for $name during ${step.id}; offered ${table.legal().map { it.getJSONObject("action").optString("type") }}\n${table.trace.joinToString("\n")}")
                table.submit(cast.getJSONObject("action"))
                // "then pick your Grizzly Bears as the target": Forge asks once the spell is chosen
                val ask = table.message?.optJSONObject("pendingDecision")?.takeIf { it.optString("type") == "ChooseTargetsDecision" }
                if (ask != null) {
                    val bears = table.you.battlefield.firstOrNull { it.name == "Grizzly Bears" } ?: return fail("No Grizzly Bears on ${table.you.battlefield.map { it.name }}")
                    val id = table.serverId(bears)
                    assertTrue("Grizzly Bears can't be targeted: $ask", ask.getJSONObject("legalTargets").getJSONArray("0").let { l -> (0 until l.length()).any { l.getString(it) == id } })
                    table.submit(JSONObject().put("type", "SubmitDecision").put("playerId", ask.optString("playerId")).put("response", JSONObject().put("type", "TargetsResponse")
                        .put("decisionId", ask.optString("id")).put("selectedTargets", JSONObject().put("0", JSONArray().put(id)))))
                }
            }
            "AttackersDeclared" -> { // Pass to combat, choose attackers and confirm, then Pass once more, as the lesson says
                if (table.actionOf("DeclareAttackers") == null) table.pass()
                if (table.actionOf("DeclareAttackers") != null) { table.declareAttackers(all = attack); if (table.run.step?.id == step.id) table.pass() }
            }
            "HandMulliganed" -> { table.mulliganPending = true; table.send("mulligan") }
            "HandKept" -> {
                table.detector.keepPending = true
                table.send("keepHand")
                table.bottom?.let { b ->
                    val hand = b.getJSONArray("hand")
                    val ids = (0 until b.optInt("cardsToPutOnBottom")).map { hand.getString(it) }
                    table.send("chooseBottomCards", JSONObject().put("cardIds", JSONArray(ids)))
                }
            }
            else -> table.pass() // SpellResolved, PriorityPassed, TurnAdvanced, CombatDamageDealt
        }
    }

    private fun play(id: String, attack: Boolean) {
        val game = checkNotNull(ChimeraTutorialBoards.build(id, library)) { "No practice board for $id" }
        walk(id, { emit -> host(game.seats, game.checkpoint.getString("forgeBoard"), emit) }, attack)
    }

    @Test fun firstTurn() = play(TutorialPracticeScenarios.FIRST_TURN, attack = false)
    @Test fun combat() = play(TutorialPracticeScenarios.COMBAT, attack = true)
    @Test fun stack() = play(TutorialPracticeScenarios.STACK, attack = false)
    @Test fun openingHand() {
        val (seats, _) = TutorialPracticeScenarios.openingHand(library)
        walk(TutorialPracticeScenarios.MULLIGAN, { emit -> host(seats, null, emit) }, attack = false)
    }
}
