#!/bin/bash
# Side-by-side token stacks check (owner, Dec 13: "How stable are the stacks?"). Plays each seeded game twice on the
# token-stacks build, with stacks off and on, every seat Forge's AI, without the AI's clock limit or simulated rollouts
# (so a game repeats exactly), and compares the board at every step (scripts/stack_step_compare.py).
# SEAT0=bot (default ai): the soak bot plays seat 0 through the same messages and questions as the phone (choosing a token
# to sacrifice, target or copy, as you would), the AI the rest.
# Usage: stack_side_by_side.sh HOST_CLASSES FORGE_CLASSES "deck.txt,deck.txt,..." "seed seed ..." [turns] [boost T:N]
set -u
HOST=$1; FORGECLS=$2; DECKS=$3; SEEDS=$4; TURNS=${5:-25}; BOOST=${6:-5:6}
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/third_party/forge/forge-gui"
FAT=$(readlink -f ../forge-gui-desktop/target/*jar-with-dependencies.jar)
CP="$HOST:$FORGECLS:$FAT:$ROOT/forge-host/target/json-20240303.jar"
OUT=${OUT:-/tmp/stack-side-by-side}; mkdir -p "$OUT"
fails=0
SEAT0=${SEAT0:-ai}
if [ "$SEAT0" = ai ]; then SEATARG="seat0=ai"; else SEATARG="humans=1"; fi
for seed in $SEEDS; do
  for mode in ${MODES:-false true}; do
    timeout 3000 java -Xmx1g -Djava.awt.headless=true -Dchimera.stacks=$mode $JOPTS -Dchimera.aiTimeout=100000 -Dchimera.noMonteCarlo=true \
      -Dsoak.stepLimit=900 -Dsoak.gameMinutes=60 -Dsoak.maxMoves=${MAXMOVES:-100} -Dsoak.fp="$OUT/fp_${seed}_$mode.txt" -cp "$CP" org.arcanachimera.forgehost.SoakTest "$PWD/" "$PWD" \
      games=1 seed=$seed turns=$TURNS boost=$BOOST $SEATARG ai=OFF decks="$DECKS" > "$OUT/log_${seed}_$mode.txt" 2>&1 &
  done
  wait
  echo "== seed $seed: $(grep -o '\-> [^(]*' "$OUT/log_${seed}_true.txt" | head -1); $(grep -o 'SOAK STACKS.*' "$OUT/log_${seed}_true.txt")"
  [ "${MODES:-false true}" = "false true" ] && python3 "$ROOT/scripts/stack_step_compare.py" "$OUT/fp_${seed}_false.txt" "$OUT/fp_${seed}_true.txt" || fails=$((fails+1))
done
echo "SIDE BY SIDE: $fails seed(s) differ"
exit $((fails > 0))
