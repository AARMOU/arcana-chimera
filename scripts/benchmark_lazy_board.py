#!/usr/bin/env python3
"""Time whole Forge scenarios. Compare completed boards, prompt counts and steps before reporting."""
import argparse
import re
import statistics
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "org.arcanachimera.forgehost."
FLAGS = ("lazyCounts", "lazyBlocks", "lazyPrevention", "groupLifeUndo")
SCENES = ("rocco", "cats", "life", "haliya", "crusader", "heart")
RESULT = re.compile(r"^STORM RESULT storm resolved · after seed (\d+) ms · longest wait (\d+) ms · prompts (\d+)$", re.M)


def scenario(name):
    if name in ("crusader", "heart"):
        card = "Crusader of Odric" if name == "crusader" else "Defense of the Heart"
        args = ["-Dstorm.extra=" + card, "-Dstorm.expect=Cat Token*=1212"]
        if name == "crusader":
            args.append("-Dstorm.stats=" + card)
        return args, ["5", "2", "5"]
    if name in ("life", "haliya"):
        more = ";Haliya, Guided by Light" if name == "haliya" else ""
        return ["-Dstorm.extra=Prosperous Innkeeper" + more, "-Dstorm.expect=Cat Token*=1212"], ["5", "2", "5"]
    args = ["-Dstorm.ais=3", "-Dstorm.fullRound=true"]
    if name == "rocco":
        args += ["-Dstorm.extra=" + (ROOT / "scripts/rocco_turn41_extra.txt").read_text().strip(),
                 "-Dstorm.tokens=c_a_treasure_sac*60;c_a_food_sac*60;c_a_clue_draw*60;w_1_1_cat*100",
                 "-Dstorm.aiExtra=Grizzly Bears*4;Forest*6"]
    elif name == "cats":
        args += ["-Dstorm.tokens=w_1_1_cat*250",
                 "-Dstorm.aiExtra=Carnage Tyrant;Earthshaker Dreadmaw;Etali, Primal Conqueror;Grizzly Bears*6;Forest*10"]
    else:
        raise ValueError(name)
    return args, ["0", "0", "5"]


def read_run(text, scene):
    results = RESULT.findall(text)
    boards = re.findall(r"^STORM BOARD (.+)$", text, re.M)
    steps = re.findall(r"^STORM turn (.+?) · waited (\d+) ms", text, re.M)
    if "Forge AI strength LITE, heap 512 MB" not in text:
        raise ValueError("expected Lite AI and a 512 MB heap")
    if len(results) != 1 or len(boards) != 1 or not steps or "STORM CHECK PASS" not in text:
        raise ValueError("incomplete run")
    if ("STORM WARNING" in text or "STORM FORGE_HOST" in text or "Undo snapshot failed" in text
            or "AssertionError" in text or "STORM CHECK FAIL" in text):
        raise ValueError("probe reported a warning or error")
    board = boards[0].strip()
    required = {"rocco": ["Cat Token*=100", "Clue Token*=60", "Treasure Token*=60", "Food Token*=60",
                          "Displaced Dinosaurs=1", "Forge AI 3 life"],
                "cats": ["Cat Token*=250", "Forge AI 3 life"],
                "crusader": ["Cat Token*=1212", "Crusader of Odric P/T 1218/1218 |", "Human life 21 "],
                "heart": ["Cat Token*=1212", "Defense of the Heart=1", "Human life 21 "],
                "life": ["Cat Token*=1212", "Human life 2445 "],
                "haliya": ["Cat Token*=1212", "Haliya, Guided by Light=1", "Human life 4869 "]}[scene]
    if not all(x in board for x in required):
        raise ValueError(f"unexpected {scene} board: {board}")
    total, worst, prompts = map(int, results[0])
    waits = [int(x[1]) for x in steps]
    if total != sum(waits) or worst != max(waits):
        raise ValueError("probe timing summary differs from steps")
    return total, worst, (board, prompts, tuple(x[0] for x in steps))


def compare(folder):
    groups = {}
    files = sorted(folder.glob("pair_*.log"))
    if not files:
        raise ValueError("no matching logs")
    for path in files:
        m = re.fullmatch(r"pair_(\w+)_(\d+)_(before|after)\.log", path.name)
        if m is None:
            raise ValueError(f"unexpected filename {path}")
        name, num, mode = m.groups()
        groups.setdefault((name, int(num)), {})[mode] = read_run(path.read_text(), name)
    rows = {}
    for (name, num), pair in sorted(groups.items()):
        if set(pair) != {"before", "after"} or pair["before"][2] != pair["after"][2]:
            raise ValueError(f"{name} pair {num}: missing run or board, prompt or step mismatch")
        rows.setdefault(name, []).append((pair["before"][0], pair["after"][0], pair["before"][1], pair["after"][1]))
    for name, pairs in rows.items():
        old, new, worst0, worst1 = (statistics.mean(t) for t in zip(*pairs))
        print(f"{name:8} {len(pairs)} pairs   wait {old:.0f} -> {new:.0f} ms   "
              f"change {(new/old-1)*100:+.1f}%   mean longest pause {worst0:.0f} -> {worst1:.0f} ms")
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, help="fresh output folder or saved runs for --read")
    parser.add_argument("--read", action="store_true", help="validate saved logs without running Java")
    parser.add_argument("--forge", type=Path, default=ROOT / "third_party/forge")
    parser.add_argument("--classpath", help="absolute host class directory and Forge plus org.json JARs")
    parser.add_argument("--pairs", type=int, default=3)
    parser.add_argument("--scenes", nargs="+", choices=SCENES, default=SCENES)
    parser.add_argument("--enable", nargs="+", choices=FLAGS, default=FLAGS)
    args = parser.parse_args()
    folder = args.folder.resolve()
    if args.read:
        compare(folder)
        return
    if not args.classpath or args.pairs < 1:
        parser.error("a compiled --classpath and at least one pair are required")
    folder.mkdir(parents=True, exist_ok=False)
    gui = args.forge.resolve() / "forge-gui"
    home = folder / "home"
    (home / ".forge/preferences").mkdir(parents=True)
    (home / ".forge/preferences/forge.preferences").write_text("PLAYER_NAME=Human\n")
    vm = ["java", "-Xmx512m", "-XX:ActiveProcessorCount=4", "-Djava.awt.headless=true",
          "-Dchimera.stacks=true", "-Dchimera.ai=LITE", "-Dproof.seed=1", f"-Duser.home={home}"]
    for i in range(1, args.pairs + 1):
        for scene in args.scenes:
            extra, seed = scenario(scene)
            for side in (["before", "after"] if i % 2 else ["after", "before"]):
                log = folder / f"pair_{scene}_{i}_{side}.log"
                # Isolate the count change on top of normal combat and undo in the two new fixtures.
                if scene in ("crusader", "heart"):
                    flags = ["-Dchimera.lazyCounts=" + str(side == "after" and "lazyCounts" in args.enable).lower(),
                             "-Dchimera.groupLifeUndo=false"]
                else:
                    flags = ["-Dchimera." + key + "=" + str(side == "after" and key in args.enable).lower()
                             for key in FLAGS]
                print(log.name, flush=True)
                cmd = vm + extra + flags + ["-cp", args.classpath, PACKAGE + "StormProbe", str(gui) + "/"] + seed
                with log.open("x") as out:
                    subprocess.run(cmd, cwd=gui, stdout=out, stderr=subprocess.STDOUT, timeout=360, check=True)
                read_run(log.read_text(), scene)
    compare(folder)


if __name__ == "__main__":
    main()
