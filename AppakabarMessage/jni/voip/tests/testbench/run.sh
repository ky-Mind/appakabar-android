#!/bin/bash
# The tgcalls broadcast testbench for the app's BroadcastController (BroadcastTestbench.java, on a virtual clock),
# compared with the old engine's recorded baseline:
#   AppakabarMessage/jni/voip/tests/testbench/run.sh [repetitions] [scenario,...]
# Reports go to $TMPDIR/broadcast-testbench/reports. Only what the controller decides is compared (audio start,
# stalls and latency; every tile's and the stream's frames, stalls and latency): there are no speakers, so tones,
# levels and the handoff are left to the device tests and the coordinator's host test.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../../.." && pwd)"
SRC="$ROOT/AppakabarMessage/src/main/java/org/appakabar/messenger/broadcast"
TEST="$ROOT/AppakabarMessage/src/test/java/org/appakabar/messenger/broadcast"
CLI="$ROOT/AppakabarMessage/jni/tgcalls/tools/cli"
OUT="${TMPDIR:-/tmp}/broadcast-testbench"
rm -rf "$OUT"
mkdir -p "$OUT/classes"
javac -d "$OUT/classes" "$SRC/BroadcastController.java" "$SRC/EwmaBandwidthEstimator.java" "$TEST/BroadcastTestbench.java"
java -cp "$OUT/classes" org.appakabar.messenger.broadcast.BroadcastTestbench \
    "$ROOT/AppakabarMessage/jni/tgcalls/tools/go_sfu/testdata/broadcast" "$OUT/reports" "${1:-5}" "${2:-audio,tiles,unified}"
python3 "$CLI/broadcast_report.py" compare "$CLI/broadcast-baseline" "$OUT/reports" \
    --metrics audio.startMs,audio.stallCount,audio.stallMs,audio.latencyMedianMs,video.
