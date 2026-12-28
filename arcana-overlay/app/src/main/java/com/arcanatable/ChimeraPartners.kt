package com.arcanatable

import java.util.Locale

/**
 * Two-commander decks (owner, Dec 27): which two cards may lead a deck together, and which of a deck's two is second.
 *
 * The pairing rule is Forge's own (CardRules.canBePartnerCommanders), read from the rules text in the card catalog:
 * Partner, "Partner with <name>", "Partner—<group>" (Friends forever, Survivors, ...), Choose a Background with a
 * Background, and Doctor's companion with a Doctor. Compared with Forge over every pair of such cards on Dec 27.
 */
internal object ChimeraPartners {
    const val CANNOT_PAIR = "These two can't share command: both need Partner, the same “Partner—” group or matching “Partner with”, or be a Background or Doctor's companion pair."

    /** What a card's text says about sharing command. */
    internal data class Rule(
        val partner: Boolean = false,
        val with: String? = null,
        val group: String? = null,
        val choosesBackground: Boolean = false,
        val companion: Boolean = false,
    )

    private val DASHES = charArrayOf('—', '–')

    internal fun rule(oracle: String?): Rule {
        var r = Rule()
        oracle.orEmpty().lowercase(Locale.ROOT).replace('’', '\'').lines().forEach { raw ->
            val line = raw.substringBefore('(').trim().trimEnd('.')
            when {
                line == "friends forever" -> r = r.copy(group = line)
                line == "choose a background" -> r = r.copy(choosesBackground = true)
                line == "doctor's companion" -> r = r.copy(companion = true)
                line.startsWith("partner with ") -> r = r.copy(with = line.removePrefix("partner with ").trim())
                line.startsWith("partner") && line.removePrefix("partner").trimStart().firstOrNull().let { it != null && it in DASHES } ->
                    r = r.copy(group = line.removePrefix("partner").trimStart().trimStart(*DASHES).trim())
                line.split(',').any { it.trim() == "partner" } -> r = r.copy(partner = true)
            }
        }
        return r
    }

    private fun front(text: String) = text.substringBefore(" // ").trim()

    fun isBackground(card: SupportedCard): Boolean = front(card.typeLine).lowercase(Locale.ROOT).let { "legendary" in it && "background" in it }

    private fun isDoctor(card: SupportedCard): Boolean {
        val type = front(card.typeLine).lowercase(Locale.ROOT)
        val dash = type.indexOfAny(DASHES)
        return dash >= 0 && type.substring(dash + 1).trim().split(Regex("\\s+")).sorted() == listOf("doctor", "lord", "time")
    }

    /** Whether [a] and [b] may be one deck's two commanders, in either order. */
    fun canPair(a: SupportedCard?, b: SupportedCard?): Boolean {
        if (a == null || b == null || a.name.equals(b.name, true)) return false
        val ra = rule(a.oracleText)
        val rb = rule(b.oracleText)
        if (CardLibrary.isCommanderEligible(a) && ra.choosesBackground && isBackground(b)) return true
        if (CardLibrary.isCommanderEligible(b) && rb.choosesBackground && isBackground(a)) return true
        if (!CardLibrary.isCommanderEligible(a) || !CardLibrary.isCommanderEligible(b)) return false
        if (ra.partner && rb.partner) return true
        if (ra.with != null && rb.with != null && ra.with == key(b.name) && rb.with == key(a.name)) return true
        if (ra.group != null && ra.group == rb.group) return true
        return ra.companion && isDoctor(b) || rb.companion && isDoctor(a)
    }

    private fun key(name: String) = front(name).lowercase(Locale.ROOT).replace('’', '\'')

    fun same(a: String, b: String): Boolean = a.trim().equals(b.trim(), true) || key(a) == key(b)

    /** The second commander of a parsed deck whose first is [first]; null unless the deck names exactly two. */
    fun secondOf(parsed: ParsedDeckList, first: String?): String? {
        val names = parsed.commanders.flatMap { e -> List(e.count) { e.name } }
        if (names.size != 2 || first == null) return null
        return if (same(names[0], first)) names[1] else if (same(names[1], first)) names[0] else null
    }

    /** Why this pair can't be played, or null. An unknown card is left to the engine, which names cards it lacks. */
    fun problem(first: String?, second: String?, catalog: SupportedCardCatalog?): String? {
        if (first == null || second == null) return null
        if (same(first, second)) return CANNOT_PAIR
        val a = catalog?.find(first) ?: return null
        val b = catalog.find(second) ?: return null
        return if (canPair(a, b)) null else CANNOT_PAIR
    }

    /** [names] without one copy of [card], by full or front-face name. */
    fun without(names: List<String>, card: String?): List<String> {
        val at = if (card == null) -1 else names.indexOfFirst { same(it, card) }
        return if (at < 0) names else names.filterIndexed { i, _ -> i != at }
    }

    /** "Tymna the Weaver + Thrasios, Triton Hero"; one name when there is one commander. */
    fun full(first: String?, second: String?): String? = if (first != null && second != null) "$first + $second" else first

    /** "Tymna the Weaver & Thrasios", for a player's name. */
    fun short(first: String?, second: String?): String? =
        listOfNotNull(first, second).map { front(it).substringBefore(',').trim() }.filter(String::isNotEmpty).joinToString(" & ").ifBlank { null }
}
