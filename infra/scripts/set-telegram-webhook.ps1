param(
    [Parameter(Mandatory = $true)]
    [string] $PublicBaseUrl
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($env:TELEGRAM_BOT_TOKEN)) {
    throw 'TELEGRAM_BOT_TOKEN is not set in the current environment.'
}
if ([string]::IsNullOrWhiteSpace($env:TELEGRAM_WEBHOOK_SECRET)) {
    throw 'TELEGRAM_WEBHOOK_SECRET is not set in the current environment.'
}

$base = $PublicBaseUrl.TrimEnd('/')
$webhook = "$base/ai-assistant-service/api/v1/assistant/telegram/webhook"
$response = Invoke-RestMethod -Method Post `
    -Uri "https://api.telegram.org/bot$($env:TELEGRAM_BOT_TOKEN)/setWebhook" `
    -Body @{
        url = $webhook
        secret_token = $env:TELEGRAM_WEBHOOK_SECRET
        max_connections = 10
        allowed_updates = '["message"]'
    }

if (-not $response.ok) {
    throw "Telegram rejected webhook configuration: $($response.description)"
}

Write-Output "Telegram webhook configured: $webhook"
