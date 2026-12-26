package com.arcanatable

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's two frozen games of Dec 26 (Build 163): two opponents attacking one after the other. */
class ChimeraBlockGuardTest {
    private val step = "DECLARE_BLOCKERS"

    /** States v13-v15: no blocks on turn 9, passed, attacked again on turn 10 with no other step in between. */
    @Test fun nextOpponentsAttackOpensTheBlockScreen() {
        val guard = ArgentumBlockSubmissionGuard()
        guard.onStep(step, 9, offered = true)
        guard.markSent()
        guard.onStep(step, 9, offered = false)
        assertTrue(guard.submitted)
        guard.onStep(step, 10, offered = true)
        assertFalse(guard.submitted)
    }

    /** States v37-v39: blocked on turn 17, attacked on turn 19 by the player after next. */
    @Test fun attackTwoTurnsLaterOpensTheBlockScreen() {
        val guard = ArgentumBlockSubmissionGuard()
        guard.onStep(step, 17, offered = true)
        guard.markSent()
        guard.onStep(step, 17, offered = false)
        guard.onStep(step, 19, offered = true)
        assertFalse(guard.submitted)
    }

    @Test fun secondCombatInOneTurnWithNoStepInBetween() {
        val guard = ArgentumBlockSubmissionGuard()
        guard.onStep(step, 9, offered = true)
        guard.markSent()
        guard.onStep(step, 9, offered = false)
        guard.onStep(step, 9, offered = true)
        assertFalse(guard.submitted)
    }

    @Test fun sameDeclarationIsStillNotOfferedTwice() {
        val guard = ArgentumBlockSubmissionGuard()
        guard.onStep(step, 9, offered = true)
        guard.markSent()
        guard.onStep(step, 9, offered = true)
        assertTrue(guard.submitted)
        guard.release()
        assertFalse(guard.submitted)
    }
}
