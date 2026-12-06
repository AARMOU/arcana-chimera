package com.arcanatable

import java.util.Locale

/**
 * Owner, Dec 5: Rulebreaker (Mystery Booster Commander Edition). "All rules and checks need to be updated to
 * accommodate any rulebreaker keyword. Whtz allows any size deck and others allow cards outside the commander
 * identity."
 *
 * Rulebreaker only matters while building a deck, and only when the card is a commander. It is read from the
 * commander's own text ("Rulebreaker — …"), so a new card worded like the existing ones works without a change
 * here; wording this reader doesn't know is reported, never guessed and never blocking. The eight in Forge 2.0.16:
 *
 *  - Whtz, the Bibliophile: no maximum deck size.
 *  - Grizzlegom, Hurloon Hero: any land cards.
 *  - Seluma (Angel), The Everforger (artifact creature, Equipment), Maular (creature with mana value 7 or greater),
 *    Valko Indorian (Phyrexian), The Unluckiest Planeswalker (Aura): those cards of any color identity, and any
 *    basic land cards.
 *  - Tolabow, Loch Rascal: instants and sorceries can include one color of your choice outside the commander's
 *    identity, and any basic land cards.
 *
 * Singleton and the 100-card minimum still apply unless the text names them.
 */
internal object ChimeraRulebreaker {

    /** A card group allowed in any color identity: every word must be one of the card's types ("artifact creature"). */
    data class Group(val words: List<String>, val minManaValue: Int? = null) {
        val label: String get() = (words.joinToString(" ") + " cards" + (minManaValue?.let { " with mana value $it or greater" } ?: "")).trim()
    }

    data class Rules(
        val noMaximum: Boolean = false,
        val anyLand: Boolean = false,
        val anyBasicLand: Boolean = false,
        val groups: List<Group> = emptyList(),
        /** Card types ("instant", "sorcery") whose color identity may add [extraColors] colors of one choice. */
        val extraColorTypes: List<String> = emptyList(),
        val extraColors: Int = 0,
        /** Commanders whose Rulebreaker was read. */
        val sources: List<String> = emptyList(),
        /** "Commander: text" for Rulebreaker wording this reader doesn't know. */
        val unknown: List<String> = emptyList(),
    ) {
        val any: Boolean get() = sources.isNotEmpty() || unknown.isNotEmpty()
        operator fun plus(o: Rules) = Rules(noMaximum || o.noMaximum, anyLand || o.anyLand, anyBasicLand || o.anyBasicLand, groups + o.groups,
            (extraColorTypes + o.extraColorTypes).distinct(), maxOf(extraColors, o.extraColors), sources + o.sources, unknown + o.unknown)
    }

    private val RULE = Regex("rulebreaker\\s*[—–-]+\\s*([^\\n]+)", RegexOption.IGNORE_CASE)
    private val GROUP = Regex("can have (.+?) of any color identity")
    private val EXTRA = Regex("color identity of (.+?) cards in your deck can include (one|two|three|\\d+) colou?rs? of your choice")
    private val MANA_VALUE = Regex("with mana value (\\d+) or greater")
    /** Between card groups ("artifact creature and Equipment"); not "or", which is in "7 or greater". */
    private val SPLIT = Regex("\\s*(?:,\\s*and|,|\\band\\b)\\s*")
    /** Between card types ("instant and sorcery", "instant or sorcery"). */
    private val SPLIT_TYPES = Regex("\\s*(?:,\\s*and|,\\s*or|,|\\band\\b|\\bor\\b)\\s*")
    private val NUMBERS = mapOf("one" to 1, "two" to 2, "three" to 3)

    /** The rules one commander's text grants (none for a card without Rulebreaker). */
    fun read(commander: String, oracle: String?): Rules {
        var r = Rules()
        RULE.findAll(oracle.orEmpty().replace("\\n", "\n")).forEach { m ->
            val t = m.groupValues[1].trim().lowercase(Locale.ROOT).trimEnd('.')
            var known = false
            if ("no maximum deck size" in t) { r = r.copy(noMaximum = true); known = true }
            if ("can have any land cards" in t) { r = r.copy(anyLand = true); known = true }
            if ("any basic land cards" in t) { r = r.copy(anyBasicLand = true); known = true }
            GROUP.find(t)?.let { g ->
                g.groupValues[1].split(SPLIT).map(String::trim).filter(String::isNotEmpty).forEach { part ->
                    val mv = MANA_VALUE.find(part)?.groupValues?.get(1)?.toIntOrNull()
                    val words = part.replace(MANA_VALUE, " ").split(' ').map(String::trim).filter { it.isNotEmpty() && it != "cards" && it != "card" }
                    if (words.isNotEmpty() || mv != null) { r = r.copy(groups = r.groups + Group(words, mv)); known = true }
                }
            }
            EXTRA.find(t)?.let { e ->
                val types = e.groupValues[1].split(SPLIT_TYPES).map(String::trim).filter(String::isNotEmpty)
                val n = NUMBERS[e.groupValues[2]] ?: e.groupValues[2].toIntOrNull() ?: 1
                r = r.copy(extraColorTypes = (r.extraColorTypes + types).distinct(), extraColors = maxOf(r.extraColors, n)); known = true
            }
            r = if (known) r.copy(sources = (r.sources + commander).distinct()) else r.copy(unknown = r.unknown + "$commander: ${m.groupValues[1].trim()}")
        }
        return r
    }

    /** The rules of a deck's commanders together (Rulebreaker never applies from the 99). */
    fun rules(commanders: List<SupportedCard>): Rules = commanders.fold(Rules()) { acc, c -> acc + read(c.name, c.oracleText) }

    private fun typeWords(card: SupportedCard): Set<String> =
        card.typeLine.lowercase(Locale.ROOT).split(Regex("[^a-z]+")).filter(String::isNotEmpty).toSet()

    private fun isLand(card: SupportedCard) = "land" in typeWords(card)
    private fun isBasicLand(card: SupportedCard) = typeWords(card).let { "land" in it && "basic" in it } || card.kind == "basic"

    /** The group (by label) that lets [card] in regardless of color identity, or null. */
    fun exemption(rules: Rules, card: SupportedCard): String? {
        if (rules.anyLand && isLand(card)) return "any land cards"
        if (rules.anyBasicLand && isBasicLand(card)) return "any basic land cards"
        val words = typeWords(card)
        return rules.groups.firstOrNull { g -> g.words.all { it in words } && (g.minManaValue == null || card.manaValue >= g.minManaValue) }?.label
    }

    /** What Rulebreaker does to a deck's off-color cards. */
    data class Identity(val stillOff: List<String>, val allowed: Map<String, String>, val chosenColors: Set<Char>)

    /**
     * [offColor]: cards outside the commanders' [identity]. Exempt groups are allowed; then, with an extra-color
     * rule (Tolabow), the color(s) most of the remaining instants and sorceries need are chosen and those fitting
     * them are allowed.
     */
    fun identity(rules: Rules, offColor: List<SupportedCard>, identity: Set<Char>): Identity {
        val allowed = LinkedHashMap<String, String>()
        val rest = mutableListOf<SupportedCard>()
        offColor.forEach { c -> exemption(rules, c)?.let { allowed[c.name] = it } ?: rest.add(c) }
        var chosen = emptySet<Char>()
        if (rules.extraColors > 0 && rules.extraColorTypes.isNotEmpty()) {
            val eligible = rest.filter { c -> rules.extraColorTypes.any { it in typeWords(c) } && (c.colors - identity).size <= rules.extraColors }
            chosen = eligible.flatMap { (it.colors - identity).toList() }.groupingBy { it }.eachCount()
                .entries.sortedByDescending { it.value }.take(rules.extraColors).map { it.key }.toSet()
            eligible.filter { (it.colors - identity).all { c -> c in chosen } }.forEach { allowed[it.name] = "one extra color for ${rules.extraColorTypes.joinToString(" and ")}" }
        }
        return Identity(offColor.map { it.name }.filter { it !in allowed }, allowed, chosen)
    }

    /** Whether [card] can go in the deck as far as color identity goes (used by "fits commander" searches). */
    fun fits(rules: Rules, card: SupportedCard, identity: Set<Char>): Boolean =
        card.colors.all { it in identity } || exemption(rules, card) != null ||
            (rules.extraColors > 0 && rules.extraColorTypes.any { it in typeWords(card) } && (card.colors - identity).size <= rules.extraColors)

    /** "Whtz, the Bibliophile" for a commander whose text removes the maximum deck size, from its own text. */
    fun noMaximum(oracle: String?): Boolean = read("", oracle).noMaximum
}
