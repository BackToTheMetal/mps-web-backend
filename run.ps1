param([string[]]$ServerArguments = @())

$ErrorActionPreference = 'Stop'
$sdk = $env:MPS_HOME
if (-not $sdk) { $sdk = Join-Path $env:ProgramFiles 'JetBrains/MPS 2026.1.2' }
$sdk = (Resolve-Path -LiteralPath $sdk).Path
$product = Get-Content -Raw -LiteralPath (Join-Path $sdk 'product-info.json') | ConvertFrom-Json
if ($product.version -ne '2026.1.2' -or $product.buildNumber -ne '261.27258.1085') {
    throw 'Set MPS_HOME to JetBrains MPS 2026.1.2, build 261.27258.1085.'
}
$target = Join-Path $PSScriptRoot 'target'
$jar = Join-Path $target 'mps-web-backend-1.0.0-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Run mvn package from the project root first.' }
$run = Join-Path $target ('runtime/' + [guid]::NewGuid().ToString())
$log = Join-Path $run 'log'
New-Item -ItemType Directory -Force $log | Out-Null
$classpath = @($jar, (Join-Path $target 'lib/*'), (Join-Path $sdk 'lib/*'), (Join-Path $sdk 'lib/mpsant/*')) -join [IO.Path]::PathSeparator
& (Join-Path $sdk 'jbr/bin/java.exe') '--enable-native-access=ALL-UNNAMED' '-ea' '-Djava.awt.headless=true' `
    "-Didea.home.path=$sdk" "-Didea.system.path=$run/system" "-Didea.config.path=$run/config" `
    "-Didea.plugins.path=$run/plugins" "-Didea.log.path=$log" "-Djava.io.tmpdir=$run" `
    -cp $classpath org.mps.server.MpsServerApplication @ServerArguments
exit $LASTEXITCODE
