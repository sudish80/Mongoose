# Smoke test for the Ollama Mobile API server (Windows PowerShell).
#
# Usage:
#   1. Install the app on the phone and start the API server from the app UI.
#   2. Forward the port:  adb forward tcp:11434 tcp:11434
#   3. Run:                powershell -ExecutionPolicy Bypass -File scripts/smoke_test.ps1
#
# Exercises /api/version, /api/tags, /api/generate (stream + non-stream),
# and /v1/chat/completions (SSE).

$ErrorActionPreference = "Stop"
$Base = if ($env:BASE) { $env:BASE } else { "http://localhost:11434" }
$Model = if ($env:MODEL) { $env:MODEL } else { "qwen2.5:0.5b-q4-k-m" }

function Invoke-Json($Method, $Path, $Body) {
    $params = @{ Method = $Method; Uri = "$Base$Path"; UseBasicParsing = $true }
    if ($Body) {
        $params.Headers = @{ "Content-Type" = "application/json" }
        $params.Body = ($Body | ConvertTo-Json -Depth 8)
    }
    return (Invoke-WebRequest @params).Content
}

Write-Host "== GET /api/version"
Invoke-Json "GET" "/api/version" $null
Write-Host ""

Write-Host "== GET /api/tags"
(Invoke-Json "GET" "/api/tags" $null).Substring(0, [Math]::Min(800, (Invoke-Json "GET" "/api/tags" $null).Length))
Write-Host ""

Write-Host "== POST /api/generate (non-stream)"
Invoke-Json "POST" "/api/generate" @{ model = $Model; prompt = "Say hello in one word."; stream = $false }
Write-Host ""

Write-Host "== POST /api/generate (stream, NDJSON - first lines)"
Invoke-WebRequest -Method "POST" -Uri "$Base/api/generate" -Headers @{ "Content-Type" = "application/json" } -Body (@{ model = $Model; prompt = "Count from one to three."; stream = $true; options = @{ num_predict = 32 } } | ConvertTo-Json -Depth 8) -UseBasicParsing | Select-Object -ExpandProperty Content | Select-Object -First 6
Write-Host ""

Write-Host "== POST /v1/chat/completions (SSE - first lines)"
Invoke-WebRequest -Method "POST" -Uri "$Base/v1/chat/completions" -Headers @{ "Content-Type" = "application/json" } -Body (@{ model = $Model; messages = @(@{ role = "user"; content = "Say hi in one word." }); stream = $true; max_tokens = 32 } | ConvertTo-Json -Depth 8) -UseBasicParsing | Select-Object -ExpandProperty Content | Select-Object -First 8

Write-Host ""
Write-Host "== ALL OK"
