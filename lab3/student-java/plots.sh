#!/usr/bin/env bash
# Rebuild every plot for both stages in one go.
#
#   ./plots.sh                build + run stage1 and stage2 plots (needs a working JVM, python3, matplotlib)
#   SKIP_BUILD=1 ./plots.sh   skip the ./build.sh step (read the existing out/ classes)
#
# Stage 1 plots only need the schedule/queries data. Stage 2 plots also need the airline mock
# (127.0.0.1:7700), so this script starts one for the duration of plot_stage2.py and stops it afterwards.
set -euo pipefail
cd "$(dirname "$0")"

# Optionally allow overriding individual arguments (e.g. RATES, THREADS) without editing this file.
SCHEDULE="${SCHEDULE:-../data/schedule.bin}"
QUERIES="${QUERIES:-../data/queries.txt}"
DATA="${DATA:-../data}"
CLASSPATH="${CLASSPATH:-out}"
MOCK_LOG="${MOCK_LOG:-/tmp/lab3-mock.log}"

if [ "${SKIP_BUILD:-0}" != "1" ]; then
    echo "== building =="
    ./build.sh
fi

echo "== stage 1 plots =="
python3 tools/plot_stage1.py \
    --schedule "$SCHEDULE" \
    --queries "$QUERIES" \
    --classpath "$CLASSPATH"

# Stage 2 needs the airline mock listening on 127.0.0.1:7700. Build it if stale, start one in the background,
# and always stop it.
MOCK_SRC="$(find mock/src -name '*.java') src/lab3/Pricing.java src/lab3/Schedule.java src/lab3/Flight.java src/lab3/PriceKey.java"
if [ ! -d mock/out ] || [ -n "$(find $MOCK_SRC -newer mock/out 2>/dev/null)" ]; then
    echo "== building mock =="
    rm -rf mock/out && mkdir -p mock/out
    javac --release 21 -d mock/out $MOCK_SRC
fi
echo "== starting mock (log: $MOCK_LOG) =="
java -Xmx3g -cp mock/out lab3mock.Mock --schedule ../data/schedule.bin --airlines ../data/airlines.conf \
    >"$MOCK_LOG" 2>&1 &
MOCK_PID=$!
trap 'kill "$MOCK_PID" 2>/dev/null || true' EXIT

# Wait until the mock accepts connections (bounded, so a bind failure surfaces quickly).
for _ in $(seq 1 30); do
    if (exec 3<>/dev/tcp/127.0.0.1/7700) 2>/dev/null; then
        exec 3>&-
        break
    fi
    sleep 1
done

echo "== stage 2 plots =="
python3 tools/plot_stage2.py \
    --data "$DATA" \
    --classpath "$CLASSPATH"

kill "$MOCK_PID" 2>/dev/null || true
trap - EXIT
echo "== all plots rebuilt =="