#!/usr/bin/env bash
# Smoke test for the Ollama Mobile API server.
#
# Usage:
#   1. Install the app on the phone and start the API server from the app UI.
#   2. Forward the port:  adb forward tcp:11434 tcp:11434
#   3. Run:                bash scripts/smoke_test.sh
#
# Exercises /api/version, /api/tags, /api/generate (stream + non-stream),
# and /v1/chat/completions (SSE).
set -euo pipefail

BASE="${BASE:-http://localhost:11434}"
MODEL="${MODEL:-qwen2.5:0.5b-q4-k-m}"   # a model that exists in /api/tags

echo "== GET /api/version"
curl -sS "${BASE}/api/version"
echo

echo "== GET /api/tags"
curl -sS "${BASE}/api/tags" | head -c 800
echo

echo "== POST /api/generate (non-stream)"
curl -sS -X POST "${BASE}/api/generate" \
  -H 'Content-Type: application/json' \
  -d "{\"model\":\"${MODEL}\",\"prompt\":\"Say hello in one word.\",\"stream\":false}" \
  | head -c 1200
echo

echo "== POST /api/generate (stream, NDJSON)"
curl -sS -N -X POST "${BASE}/api/generate" \
  -H 'Content-Type: application/json' \
  -d "{\"model\":\"${MODEL}\",\"prompt\":\"Count from one to three.\",\"stream\":true,\"options\":{\"num_predict\":32}}" \
  | head -n 6
echo

echo "== POST /v1/chat/completions (SSE)"
curl -sS -N -X POST "${BASE}/v1/chat/completions" \
  -H 'Content-Type: application/json' \
  -d "{\"model\":\"${MODEL}\",\"messages\":[{\"role\":\"user\",\"content\":\"Say hi in one word.\"}],\"stream\":true,\"max_tokens\":32}" \
  | head -n 8
echo

echo "== ALL OK"
