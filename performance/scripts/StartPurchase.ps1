param([string[]]$names=@('personal','product','trade','seckill','gateway'))
$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot\.."
$g=(Get-Content config/gateway.local.yml -Raw) -replace '(?s)      - id:.*','      - id: auth
        uri: http://127.0.0.1:19083
        predicates:
          - Path=/api/mall/auth/csrf,/api/mall/auth/login
      - id: buy
        uri: http://127.0.0.1:19086
        predicates:
          - Path=/api/mall/seckill/activities/*/products/*/purchase
seckill.ip-limit: {capacity: 2000, rate: 1000}'
$s=(Get-Content config/seckill.local.yml -Raw).Replace(':1/disabled',':19083/internal/trade/session')
$b=Get-Content config/product.local.yml -Raw
$a=($b -replace '(?s)\nproduct:.*','').Replace('9084','9083').Replace('perf-product','perf-personal')+'
server.servlet.session.cookie: {name: MALL_SESSION, secure: false, path: /, http-only: true}
server.servlet.session.tracking-modes: cookie
mybatis.configuration.map-underscore-to-camel-case: true'
$t=($s -replace '(?s)\nseckill:.*','' -replace 'strategy: .*','strategy: shared').Replace('9086','9085').Replace('perf-seckill','perf-trade').Replace('mapper/*.xml','mapper/*/*.xml')+'
spring.rabbitmq.listener.simple: {acknowledge-mode: manual, prefetch: 4}
trade:
  personal-session-url: http://127.0.0.1:19083/internal/trade/session
  product-facts-url: http://127.0.0.1:19084/internal/trade/products
  order-recovery-delay-ms: 5000
  alipay.enabled: false
  support.allowed-origins: http://127.0.0.1:5174
  refund.enabled: false'
foreach($name in $names){
$cfg=@{personal=$a;product=$b;trade=$t;seckill=$s;gateway=$g}[$name]
if($name -ne 'gateway' -and !$cfg.Contains('13327/Ecommerce_Perf')){throw 'wrong DB'}
$cfg | Set-Content "config/buy-$name.local.yml" -Encoding utf8
$port=@{personal=19083;trade=19085;product=19084;seckill=19086;gateway=19081}[$name]
$old=Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue
if($old){
$p=Get-CimInstance Win32_Process -Filter "ProcessId=$($old.OwningProcess)"
if($port -ne 19086 -or $p.CommandLine -notmatch 'com\.teachdemo\.seckill\.SeckillApplication .*--spring.profiles.active=performance .*config/seckill.local.yml'){throw "occupied $port"}
Stop-Process -Id $p.ProcessId
Start-Sleep 2
}
$module=if($name -eq 'gateway'){'api-gateway'}else{"$name-service"}
$jar=(Get-Item "../businessBackend/$module/target/$module-1.0.0-SNAPSHOT.jar").FullName
$proc=Start-Process java -WindowStyle Hidden -PassThru -ArgumentList "-Xmx384m -XX:ActiveProcessorCount=4 -XX:TieredStopAtLevel=1 -jar ""$jar"" --spring.profiles.active=performance --spring.config.location=file:./config/buy-$name.local.yml" -RedirectStandardOutput "results/buy-$name.log" -RedirectStandardError "results/buy-$name.err.log"
"$name $($proc.Id)"
}

