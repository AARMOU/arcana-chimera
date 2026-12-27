#!/usr/bin/env python3
"""Allow one blocker to cover several attackers without expanding a stack of tokens."""
from pathlib import Path
import sys


def patch(app: Path):
    src = app / "src/main/java/com/arcanatable"
    board = src / "CombatStackBoard.kt"
    text = board.read_text()

    def sub(old, new):
        nonlocal text
        if text.count(old) != 1:
            raise ValueError(f"Expected one CombatStackBoard match for {old!r}")
        text = text.replace(old, new)

    # A multi-blocker needs its own assignments even when another copy has the same stats.
    sub('val blockerStacks = stacksOf(plan.blockers, piece) { b -> ',
        '''val blockerStacks = stacksOf(plan.blockers, piece) { b ->
        if ((plan.maxBlocks[b] ?: 1) > 1) "individual:$b" else ''')
    sub('    val focusStack = attackerStacks.firstOrNull { it.rep == focus }',
        '''    val focusStack = attackerStacks.firstOrNull { it.rep == focus }
    val focusedIds = focusStack?.ids.orEmpty().toHashSet()''')
    sub('val here = focusStack?.let { stackBlocking(selection, stack, it) } ?: 0',
        '''val cap = plan.maxBlocks[stack.rep] ?: 1
                val assigned = selection[stack.rep].orEmpty()
                val here = if (cap > 1) assigned.count { it in focusedIds }
                    else focusStack?.let { stackBlocking(selection, stack, it) } ?: 0''')
    sub('focusStack == null || a !in focusStack.ids', 'a !in focusedIds')
    sub('val problem = focusStack?.let { f -> blockProblem(piece(f.rep).card, p.card) }',
        '''val problem = if (cap > 1 && here == 0 && assigned.size >= cap) "At block limit"
                    else focusStack?.let { f -> blockProblem(piece(f.rep).card, p.card) }''')
    sub('''                            stack.size > 1 -> picking = stack
                            here > 0 ->''',
        '''                            stack.size > 1 || (cap > 1 && f.size > 1) -> picking = stack
                            here > 0 ->''')

    # The existing picker normally counts blockers. For one Wall and several Bears, count attackers.
    sub('''        val f = pickingFocus
        val here = stackBlocking(selection, stack, f)''',
        '''        val f = pickingFocus
        val b = stack.rep
        val cap = plan.maxBlocks[b] ?: 1
        if (cap > 1) {
            val assigned = selection[b].orEmpty()
            val outside = assigned.filterNot { it in focusedIds }
            val here = assigned.filter { it in focusedIds }
            val limit = minOf(f.size, cap - outside.size)
            StudioScreen("Stack") { StackPickerDialog(
                piece = piece(f.rep), stackSize = f.size, limit = limit,
                question = "How many should " + piece(b).name + " block?",
                confirmVerb = "BLOCK",
                rows = listOf(PickerRow(f.rep, piece(f.rep).name, null, limit, here.size)),
                onDone = { picked ->
                    // Keep required and existing blocks first, then cover the least-blocked attackers.
                    val fixed = plan.mandatory[b].orEmpty().filter { it in focusedIds }
                    val want = (picked[f.rep] ?: 0).coerceIn(fixed.size, limit)
                    val chosen = LinkedHashSet<String>()
                    chosen.addAll(fixed)
                    chosen.addAll(here)
                    if (chosen.size < want) {
                        val candidates = if (want == f.size) f.ids else f.ids.sortedBy { counts[it] ?: 0 }
                        for (id in candidates) {
                            chosen.add(id)
                            if (chosen.size == want) break
                        }
                    }
                    val next = outside + chosen.take(want)
                    selection = if (next.isEmpty()) selection - b else selection + (b to next)
                    picking = null
                },
                onCancel = { picking = null },
            ) }
            return
        }
        val here = stackBlocking(selection, stack, f)''')
    # Large selections must not scan the whole list of attackers once per chosen target.
    actions = src / "ArgentumInteraction.kt"
    code = actions.read_text()
    start = 'val blocks = JSONObject()\n        selection.forEach { (blocker, chosen) ->'
    check = 'chosen.filter { it in attackers }.distinct().take(maxBlocks[blocker] ?: 1)'
    if code.count(start) != 1 or code.count(check) != 1:
        raise ValueError("Expected one ArgentumBlockPlan submission")
    code = code.replace(start, 'val attackerIds = attackers.toHashSet()\n        ' + start)
    actions.write_text(code.replace(check, check.replace('in attackers', 'in attackerIds')))
    board.write_text(text)


if __name__ == "__main__":
    patch(Path(sys.argv[1]))
