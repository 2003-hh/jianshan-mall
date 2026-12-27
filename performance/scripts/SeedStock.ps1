$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '..')
$values = Get-Content .env -Raw | ConvertFrom-StringData
$env:REDISCLI_AUTH = $values.PERF_REDIS_PASSWORD
try {
    $commands = foreach ($i in 1..20) {
        $key = "jianshan:seckill:v1:stock:900001:$(900000+$i)"
        "HSET $key left 100 quota 100 start 1735689600000 end 2051222400000 pair $key open 1"
    }
    $commands | docker compose exec -T -e REDISCLI_AUTH redis redis-cli --raw
    if ($LASTEXITCODE) {throw 'Redis setup failed'}
} finally {Remove-Item Env:REDISCLI_AUTH -ErrorAction SilentlyContinue}
