#!/usr/bin/env bash
# Runs the Android connection code (on a desktop JVM) against the real Windows server code.
# Needs: .NET 10 SDK, JDK 17+. Works on Linux, macOS or Windows (Git Bash).
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
port="${PORT:-47999}"
mkfifo "$work/control"
dotnet run --project "$here/../windows/DeskDeck.TestHost" -- "$port" "$work/code.txt" "$work/data" < "$work/control" > "$work/host.log" 2>&1 &
host_pid=$!
exec 3>"$work/control"
trap 'echo quit >&3 || true; kill $host_pid 2>/dev/null || true; echo "host log: $work/host.log"' EXIT
for _ in $(seq 1 60); do grep -q READY "$work/host.log" 2>/dev/null && break; sleep 1; done
cd "$here"
./gradlew :protocol-tests:test --rerun-tasks --console=plain \
  -Pdeskdeck.host.port="$port" -Pdeskdeck.host.codefile="$work/code.txt" -Pdeskdeck.host.control="$work/control"
