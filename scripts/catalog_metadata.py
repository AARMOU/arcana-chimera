#!/usr/bin/env python3
"""Enrich the full Forge export without changing its membership or gameplay scripts."""
import json
import sys
from pathlib import Path


def read_rows(path):
    with path.open(encoding="utf-8") as fh:
        for line in fh:
            if line.strip():
                yield json.loads(line)


def enrich(rows, oracle, legacy):
    # Exact names win. Unambiguous front-face aliases cover Forge split/DFC names.
    aliases = {}
    for card in oracle.values():
        front = card["name"].split(" // ", 1)[0].lower()
        aliases.setdefault(front, []).append(card)
    for row in rows:
        key = row["name"].lower()
        previous = legacy.get(key, {})
        # Preserve useful old display metadata only, never its legality or membership.
        img = previous.get("metadata", {}).get("imageUri")
        if img and not row.setdefault("metadata", {}).get("imageUri"):
            row["metadata"]["imageUri"] = img
        if previous.get("keywords") and not row.get("keywords"):
            row["keywords"] = previous["keywords"]
        card = oracle.get(key)
        if card is None and len(aliases.get(key, [])) == 1:
            card = aliases[key][0]
        if card is not None:
            status = card.get("legalities", {}).get("commander")
            if status in ("legal", "banned", "not_legal", "restricted"):
                row["commanderStatus"] = status
                row["legalFormats"] = ["COMMANDER"] if status == "legal" else []
            if isinstance(card.get("oracle_text"), str):
                row["oracleText"] = card["oracle_text"]
            elif card.get("card_faces"):
                texts = [f["oracle_text"] for f in card["card_faces"] if isinstance(f.get("oracle_text"), str)]
                if texts:
                    row["oracleText"] = "\n//\n".join(texts)
            if isinstance(card.get("keywords"), list):
                row["keywords"] = card["keywords"]
        yield row


def update(base, snapshot):
    path = base / "forge-cards.jsonl"
    index = base / "forge-cards.index.tsv"
    rows = list(read_rows(path))
    names = [r["name"] for r in rows]
    index_names = [l.split("\t", 1)[0] for l in index.read_text(encoding="utf-8").splitlines() if l.strip()]
    if not rows or names != index_names or len({n.lower() for n in names}) != len(names):
        raise ValueError("Forge catalog/index mismatch or duplicate names")
    oracle = {r["name"].lower(): r for r in read_rows(snapshot)} if snapshot.exists() else {}
    legacy = {r["name"].lower(): r for r in read_rows(base / "all-cards.jsonl")} if (base / "all-cards.jsonl").exists() else {}
    if not oracle:
        print("WARNING: Scryfall snapshot unavailable; retaining pinned Forge legality, not legacy Argentum legality", file=sys.stderr)
    before = {r["name"]: "COMMANDER" in r.get("legalFormats", []) for r in rows}
    enriched = list(enrich(rows, oracle, legacy))
    changed = [r["name"] + (": now legal" if not before[r["name"]] else ": now " + r["commanderStatus"])
               for r in enriched if ("COMMANDER" in r.get("legalFormats", [])) != before[r["name"]]]
    print(f"Commander legality, Scryfall against the pinned Forge: {len(changed)} differ. " + "; ".join(changed[:60]))
    tmp = path.with_suffix(".tmp")
    with tmp.open("w", encoding="utf-8") as fh:
        for row in enriched:
            fh.write(json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n")
    tmp.replace(path)
    print(f"Forge catalog: {len(enriched)} cards; {sum('commanderStatus' in r for r in enriched)} with Scryfall Commander status")


if __name__ == "__main__":
    update(Path(sys.argv[1]), Path(sys.argv[2]))
