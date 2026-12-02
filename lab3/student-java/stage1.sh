#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
exec java -Xmx3g -cp out lab3.stage1.Stage1 --data ../data "$@"
