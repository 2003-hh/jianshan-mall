$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
if (!(Test-Path .env)) {
    @('PERF_DB_PASSWORD','PERF_REDIS_PASSWORD','PERF_MQ_PASSWORD','PERF_INTERNAL_TOKEN') | ForEach-Object {
        "$_=$([guid]::NewGuid().ToString('N'))"
    } | Set-Content .env -Encoding ascii
}
$schema = Get-Content ../businessBackend/database/schema.sql -Raw -Encoding UTF8
# MySQL CREATE TABLE uses bare column definitions, unlike ALTER TABLE ADD COLUMN.
$schema = $schema -replace '(?m)^ COLUMN (?=release_reason |release_due_at |cooldown_until |retry_at |active_slot )',' '
$schema = $schema.Replace('`Ecommerce`','`Ecommerce_Perf`')
if (!$schema.Contains('USE `Ecommerce_Perf`;')) { throw 'Unexpected schema' }
[IO.File]::WriteAllText((Join-Path $PWD 'data/schema.local.sql'),$schema)
$values = Get-Content .env -Raw | ConvertFrom-StringData
foreach ($name in 'gateway','product','seckill') {
    $cfg = Get-Content "config/$name.yml.template" -Raw -Encoding UTF8
    foreach ($key in $values.Keys) { $cfg = $cfg.Replace("@$key@", $values[$key]) }
    if ($cfg.Contains('@PERF_')) { throw 'Incomplete credentials' }
    [IO.File]::WriteAllText((Join-Path $PWD "config/$name.local.yml"),$cfg)
}
