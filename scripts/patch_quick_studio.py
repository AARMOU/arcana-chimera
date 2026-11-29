#!/usr/bin/env python3
"""Chimera-only: Quick Studio during games with other people (owner, Nov 29).

Arcana refuses Studio in Wi-Fi, room and online games ("Arcana Studio is available after this game") because the
full editor takes over the screen and the other players would be kept waiting. Opening Studio there now shows a small
panel over the table instead (ChimeraQuickStudio.kt): Show on screen, sizes, hand drawer opacity and the turn label.
Those save straight onto the applied layout (and onto any unapplied draft, so a later APPLY keeps them). The panel
closes by itself when the game needs this player. The full editor still waits until the game ends.

Fail-closed: every anchor must match exactly once; nothing is written unless all match.
Apply to an ephemeral staged Arcana donor, NEVER to arcana_table.
"""
from pathlib import Path
import sys

MARK = "Chimera (owner, Nov 29): Quick Studio"

LOOK = '''StudioLookHost({StudioLook(cardSizeScale,boardSpacingScale,footerButtonScale,handCardScale)}) {l->
                        cardSizeScale=l.cardSize.coerceIn(.75f,1.4f);boardSpacingScale=l.spacing.coerceIn(.5f,2f)
                        footerButtonScale=l.buttons.coerceIn(.78f,1.3f);handCardScale=l.handCards.coerceIn(.7f,1.4f)
                        optionPrefs.edit().putFloat("card_size_scale",cardSizeScale).putFloat("layout_card_size_$layoutOrientationSuffix",cardSizeScale)
                            .putFloat("layout_board_spacing_$layoutOrientationSuffix",boardSpacingScale)
                            .putFloat("layout_footer_button_scale_$layoutOrientationSuffix",footerButtonScale)
                            .putFloat("layout_hand_card_scale_$layoutOrientationSuffix",handCardScale).apply()
                    }'''

EDITS = {
    "StudioControls.kt": [
        ('''    fun saveDraft(project:StudioControlProject){prefs.edit().putString("${key}_draft",project.json()).apply()}
''', '''    fun saveDraft(project:StudioControlProject){prefs.edit().putString("${key}_draft",project.json()).apply()}
    /** Chimera (owner, Nov 29): Quick Studio saves as applied without touching an unapplied draft. */
    fun applyKeepingDraft(project:StudioControlProject){StudioControlProject.parse(project.json())
        check(prefs.edit().putString("${key}_backup",load().json()).putString(key,project.json()).commit()){"Could not save controls."}}
'''),
        ('''    fun store()=StudioControlStore(prefs,orientation,profile)
''', '''    fun store()=StudioControlStore(prefs,orientation,profile)
    /**
     * Chimera (owner, Nov 29): Quick Studio in games with other people. [update] is saved straight onto the applied
     * layout (no APPLY step) and onto any unapplied draft as well, so the next APPLY keeps it. Never while editing.
     */
    fun quickChange(update:(StudioControlProject)->StudioControlProject){
        if(editing)return
        val next=keepRequiredVisible(update(applied));if(next==applied)return
        val s=store();val pending=s.draft()
        s.applyKeepingDraft(next);pending?.let{s.saveDraft(keepRequiredVisible(update(it)))}
        logChange(applied,next,null,null);StudioLog.add("Quick Studio (in game) saved")
        applied=next;draft=next;revision++
    }
'''),
    ],
    "MainActivity.kt": [
        ('''if(studioLiveGame)message="Arcana Studio is available after this game."''',
         '''if(studioLiveGame)ChimeraQuickStudio.open=true // Chimera (owner, Nov 29): Quick Studio; the full editor waits'''),
        ('''                if(studio.editing && !studioClassic) StudioEditorShell(studio,studioDestinations,
''', '''                // Chimera (owner, Nov 29): Quick Studio over the table in games with other people. It closes when the game
                // needs you: your priority or choice, unless "Pass to my turn" is passing for you.
                LaunchedEffect(studioLiveGame){if(!studioLiveGame)ChimeraQuickStudio.open=false}
                if(studioLiveGame && ChimeraQuickStudio.open && !studio.editing) ChimeraQuickStudioSheet(studio,
                    ''' + LOOK + ''',
                    needsYou=passToMyTurnFrom==null && argentumSnapshot?.let{s->!s.gameOver && s.priorityPlayer>=0 &&
                        s.priorityPlayer==s.viewingPlayer && s.legalActions.isNotEmpty()}==true)
                if(studio.editing && !studioClassic) StudioEditorShell(studio,studioDestinations,
'''),
    ],
}


def patch(app: Path) -> None:
    src = app / "src/main/java/com/arcanatable"
    if MARK in (src / "StudioControls.kt").read_text(encoding="utf-8"):
        raise ValueError("quick-studio patch already applied")
    if not (src / "ChimeraQuickStudio.kt").is_file():
        raise ValueError("ChimeraQuickStudio.kt must be copied before this patch")
    staged = {}
    for name, edits in EDITS.items():
        text = (src / name).read_text(encoding="utf-8")
        for old, new in edits:
            count = text.count(old)
            if count != 1:
                raise ValueError(f"{name}: quick-studio anchor found {count} times, expected 1: {old[:70]!r}")
            text = text.replace(old, new)
        staged[name] = text
    for name, text in staged.items():
        (src / name).write_text(text, encoding="utf-8")
    print("Quick Studio in games with other people")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch_quick_studio.py STAGED_ANDROID_APP")
    patch(Path(sys.argv[1]))
