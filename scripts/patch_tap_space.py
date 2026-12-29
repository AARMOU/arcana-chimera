#!/usr/bin/env python3
"""Owner, Dec 28: "Make sure all options in a popup have ample space to tap." See ChimeraTapSpace.kt.

Fail-closed: every anchor must match exactly the expected number of times.
"""
import re
import sys
from pathlib import Path

NAME = Path(__file__).stem
src = Path(sys.argv[1]) / "src/main/java/com/arcanatable"


def sub(name, old, new, count=1):
    p = src / name
    s = p.read_text(encoding="utf-8")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{NAME}: {name}: expected {count} match(es), found {s.count(old)}:\n{old[:200]}")
    p.write_text(s.replace(old, new), encoding="utf-8")


W = "StudioWidgets.kt"
s = (src / W).read_text(encoding="utf-8")
for kind in ("Button", "TextButton", "OutlinedButton"):
    old = f"    androidx.compose.material3.{kind}(onClick={{w?.click() ?: onClick()}},modifier=modifier.studioWidget(w),"
    sub(W, old, old.replace("modifier.studioWidget(w)", "modifier.studioWidget(w).then(if(LocalPopupTap.current)Modifier.popupTap() else Modifier)"))
s = (src / W).read_text(encoding="utf-8")
i = s.index("internal fun StudioTextButton("); j = s.index("shape=sh,colors=c,elevation=elevation,border=edge,", i)
if "LocalPopupOutline" not in s:
    s = s[:j] + "shape=if(LocalPopupOutline.current && sh==ButtonDefaults.shape)ChimeraTapSpace.SHAPE else sh,colors=c,elevation=elevation,border=edge ?: if(LocalPopupOutline.current)ChimeraTapSpace.outline(enabled) else null," + s[j + len("shape=sh,colors=c,elevation=elevation,border=edge,"):]
    (src / W).write_text(s, encoding="utf-8")
sub(W, "        onClick={w?.click() ?: onClick()},modifier=modifier.studioWidget(w),\n        leadingIcon=",
    "        onClick={w?.click() ?: onClick()},modifier=modifier.studioWidget(w).menuTap(),\n        leadingIcon=")

# Question and menu pop-ups. Full-screen pages and boards (StudioDialog without the platform width) keep their own layout.
G = "StudioDialogGuards.kt"
sub(G, "    Dialog(onDismissRequest=onDismissRequest,properties=properties) {StudioScreen(screen){content()}}\n",
    "    Dialog(onDismissRequest=onDismissRequest,properties=properties) {StudioScreen(screen){\n"
    "        CompositionLocalProvider(LocalPopupTap provides properties.usePlatformDefaultWidth){content()}}}\n")
# Material's AlertDialog overlaps its buttons when they wrap: ChimeraAlertDialog lays them out (ChimeraPopupLayout.kt).
g = (src / G).read_text(encoding="utf-8")
if "ChimeraAlertContent" not in g:
    i = g.index("            Surface(modifier.widthIn(min=280.dp,max=560.dp)"); j = g.index("        }\n        return\n    }\n    StudioScreen(screen) {", i)
    g = g[:i] + ("            ChimeraAlertContent(confirmButton,modifier,dismissButton,icon,title,text,containerColor,iconContentColor,titleContentColor,textContentColor,tonalElevation)\n") + g[j:]
    (src / G).write_text(g, encoding="utf-8")
for p in sorted(src.glob("*.kt")):
    if p.name == "ChimeraPopupLayout.kt":
        continue
    s = p.read_text(encoding="utf-8")
    t = re.sub(r"(?<![\w.])AlertDialog\(", "ChimeraAlertDialog(", s)
    if t != s:
        p.write_text(t, encoding="utf-8")
sub(G, "{StudioScreen(screen){body()}}", "{StudioScreen(screen){CompositionLocalProvider(LocalPopupTap provides !fullWidth){body()}}}")

# Plain Material menu items and pop-up buttons.
for p in sorted(src.glob("*.kt")):
    if p.name in ("StudioWidgets.kt", "ChimeraTapSpace.kt"):
        continue
    s = p.read_text(encoding="utf-8")
    t = re.sub(r"(?<![\w.])(?:androidx\.compose\.material3\.)?DropdownMenuItem\(", "ChimeraMenuItem(", s)
    if t != s:
        p.write_text(t, encoding="utf-8")
for name, count in (("TableOverlays.kt", 3), ("TableOverlaysB.kt", 3)):
    sub(name, "androidx.compose.material3.TextButton(", "ChimeraTextButton(", count)
sub("TablePaletteOptions.kt", "confirmButton = { TextButton(", "confirmButton = { ChimeraTextButton(")

# Rows that are themselves the option: dead space between them, outside the tappable part.
O = "TableOverlays.kt"
sub(O, "                                Row(Modifier.fillMaxWidth().clickable {\n                                    argentumDecisionColors =",
    "                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {\n                                    argentumDecisionColors =")
sub(O, "Row(Modifier.fillMaxWidth().studioClickable(\"TableOverlays.clickable.1\"", "Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).studioClickable(\"TableOverlays.clickable.1\"")
U = "ArgentumUi.kt"
sub(U, "Row(Modifier.fillMaxWidth().clickable { onChange(i, ", "Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onChange(i, ")
sub(U, "Row(Modifier.fillMaxWidth().clickable { onChange(fromIndex, i) }", "Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onChange(fromIndex, i) }")
A = "ArgentumScreens.kt"
sub(A, "Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp))\n                        .background(if (unsupported == null && affordable) PanelLight else Panel)",
    "Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp))\n                        .background(if (unsupported == null && affordable) PanelLight else Panel)")
sub(A, "Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {\n                        if (copies > 5)",
    "Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {\n                        if (copies > 5)")
sub(A, "Row(Modifier.fillMaxWidth().hintedHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {\n                    manaChoices.forEach",
    "Row(Modifier.fillMaxWidth().hintedHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {\n                    manaChoices.forEach")
sub("TableDialogs.kt", "Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(8.dp)).background(PanelLight)",
    "Modifier.weight(1f).padding(vertical = 5.dp).clip(RoundedCornerShape(8.dp)).background(PanelLight)")
# The question's answers pack onto shared lines instead of a column each.
for kind in ('"YesNoDecision" -> ', '"BatchYesNoDecision" -> ', 'if (kind == "YesNoDecision") ', 'if (kind == "BatchYesNoDecision") '):
    sub("TableOverlays.kt", kind + "Column(horizontalAlignment = Alignment.End) {", kind + "ChimeraButtonGroup {")
H = "HomeScreen.kt"
sub(H, "FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {",
    "FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {",
    (src / H).read_text(encoding="utf-8").count("FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {"))
print(f"{NAME}: ok")
