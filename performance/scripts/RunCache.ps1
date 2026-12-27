param([int]$Rate=50,[int]$Duration=180,[int]$Rounds=3,[int]$Warm=30)
$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '..')
$root=$PWD.Path
$out=Join-Path $root ('results/cache-'+(Get-Date -Format yyyyMMdd-HHmmss))
New-Item -Type Directory $out | Out-Null
Write-Output $out
function Get-PerfProc {
    $port=Get-NetTCPConnection -LocalPort 19086 -State Listen -ErrorAction SilentlyContinue
    if(!$port){return}
    $proc=Get-CimInstance Win32_Process -Filter "ProcessId=$($port.OwningProcess)"
    if($proc.CommandLine -notmatch 'com\.teachdemo\.seckill\.SeckillApplication .*--spring.profiles.active=performance .*config/seckill.local.yml'){throw 'Unexpected server on 19086'}
    return $proc
}
$original=Get-PerfProc
if(!$original){throw 'Start perf instance first'}
$java=$original.ExecutablePath
$cp=[regex]::Match($original.CommandLine,'-classpath (.+?) com.teachdemo.seckill.SeckillApplication').Groups[1].Value.Trim('"')
if(!$cp.Contains('seckill-service\target\classes')){throw 'Unknown classpath'}
function Switch-PerfMode($mode) {
    $old=Get-PerfProc
    if($old){Stop-Process -Id $old.ProcessId -ErrorAction Stop; Wait-Process -Id $old.ProcessId -Timeout 15 -ErrorAction SilentlyContinue}
    $argsLine='-XX:TieredStopAtLevel=1 -Dfile.encoding=UTF-8 -classpath "'+$cp+'" com.teachdemo.seckill.SeckillApplication --spring.profiles.active=performance --spring.config.location=file:../performance/config/seckill.local.yml --seckill.experiment.cache-mode='+$mode
    $log=Join-Path $out "$mode-$(Get-Date -Format HHmmss)"
    $p=Start-Process -FilePath $java -ArgumentList $argsLine -WorkingDirectory (Resolve-Path ../businessBackend).Path -WindowStyle Hidden -RedirectStandardOutput "$log.log" -RedirectStandardError "$log.err" -PassThru
    foreach($i in 1..50){
        Start-Sleep -Seconds 1
        if($p.HasExited){throw "startup failed $log"}
        try {$m=(Invoke-WebRequest http://127.0.0.1:29086/actuator/prometheus -TimeoutSec 2 -UseBasicParsing).Content} catch {continue}
        if($m.Contains('strategy="'+$mode+'"')){Write-Output "Ready $mode PID $($p.Id)";return}
    }
    throw 'No strategy label'
}
function Save-PerfCounters($file){
    $values="SHOW GLOBAL STATUS WHERE Variable_name IN ('Com_select','Com_insert','Com_update','Com_delete','Com_replace','Com_show_status','Questions','Uptime');" | docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -BN -u mall_perf Ecommerce_Perf'
    if($LASTEXITCODE -or !$values){throw 'DB counters unavailable'}
    $values | Set-Content "$out/$file.sql.tsv" -Encoding ascii
    ((Invoke-WebRequest http://127.0.0.1:29086/actuator/prometheus -UseBasicParsing).Content -split "\n" | Where-Object {$_ -match '^jianshan_seckill_info_events_total.*source="request"'}) | Set-Content "$out/$file.metrics" -Encoding ascii
}
function Invoke-PerfSample($name,$seconds){
    $file=Join-Path $out $name
    & $java -Xms128m -Xmx512m -jar tools/apache-jmeter-5.6.3/bin/ApacheJMeter.jar -n -t jmeter/cache/detail.jmx -l "$file.jtl" -j "$file.log" "-Jrpm=$($Rate*60)" "-Jduration=$seconds" -Jthreads=12 -Jramp=1 | Out-File "$file.console"
    if($LASTEXITCODE -or !(Test-Path "$file.jtl")){throw "JMeter failed $name"}
    $rows=Import-Csv "$file.jtl"
    $bad=@($rows | Where-Object success -ne 'true').Count
    Write-Output "$name requests=$($rows.Count) failed=$bad"
    if($bad -or $rows.Count -lt $Rate*$seconds*0.9){throw "Stop: $name"}
}
foreach($port in 19081,19084){
    $id=(Get-NetTCPConnection -LocalPort $port -State Listen).OwningProcess
    if((Get-CimInstance Win32_Process -Filter "ProcessId=$id").CommandLine -notmatch 'spring.profiles.active=performance'){throw 'Unexpected peer'}
}
$plan='NONE','REDIS_ONLY','MULTI_LEVEL'
try {
    for($r=0;$r -lt $Rounds;$r++){
        foreach($i in 0..2){
            $mode=$plan[($r+$i)%3]
            Switch-PerfMode $mode
            $n="r$($r+1)-$mode"
            $check=Invoke-RestMethod 'http://127.0.0.1:19081/api/mall/seckill/activities/900001'
            if($check.data.name -ne 'CACHE-PERF-ONLY' -or $check.data.items.Count -ne 20){throw 'Bad fixture'}
            if($r -eq 0 -and $i -eq 0){
                Save-PerfCounters 'idle-before'
                Start-Sleep -Seconds 30
                Save-PerfCounters 'idle-after'
            }
            Invoke-PerfSample "$n-warm" $Warm
            Save-PerfCounters "$n-before"
            Invoke-PerfSample $n $Duration
            Save-PerfCounters "$n-after"
        }
    }
} finally {
    $last=Get-PerfProc
    if(!$last -or !$last.CommandLine.Contains('cache-mode=MULTI_LEVEL')){Switch-PerfMode MULTI_LEVEL}
}
