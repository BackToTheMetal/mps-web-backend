[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('dolt', 'server', 'test', 'help')]
    [string] $Command = 'help',

    [Parameter(Position = 1)]
    [string] $Feature
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$PSNativeCommandUseErrorActionPreference = $false

function Get-DevPort($Name, $Default) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ([string]::IsNullOrWhiteSpace($value)) { return $Default }
    $port = 0
    if ($value -notmatch '^[0-9]{1,5}$' -or -not [int]::TryParse($value, [ref] $port) -or $port -lt 1 -or $port -gt 65535) {
        throw "$Name must be a port number between 1 and 65535."
    }
    return $port
}

function Get-DevTool($Name) {
    $tool = Get-Command -Name $Name -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $tool) { throw "Install $Name and add it to PATH." }
    return $tool.Source
}

function Use-MpsRuntime {
    $sdk = $env:MPS_HOME
    if ([string]::IsNullOrWhiteSpace($sdk)) {
        $sdk = Join-Path $env:ProgramFiles 'JetBrains/MPS 2026.1.2'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $sdk 'product-info.json') -PathType Leaf)) {
        throw 'Set MPS_HOME to the JetBrains MPS 2026.1.2 installation.'
    }
    $sdk = (Resolve-Path -LiteralPath $sdk).Path
    $product = Get-Content -Raw -LiteralPath (Join-Path $sdk 'product-info.json') | ConvertFrom-Json
    if ($product.version -ne '2026.1.2' -or $product.buildNumber -ne '261.27258.1085') {
        throw 'Set MPS_HOME to JetBrains MPS 2026.1.2, build 261.27258.1085.'
    }
    $javaHome = Join-Path $sdk 'jbr'
    $java = Join-Path $javaHome 'bin/java.exe'
    if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
        throw "The bundled JetBrains Runtime could not be found at $javaHome."
    }
    $env:MPS_HOME = $sdk
    $env:JAVA_HOME = $javaHome
    $env:PATH = (Join-Path $javaHome 'bin') + [IO.Path]::PathSeparator + $env:PATH
    return $java
}

function Invoke-DevTool($Executable, [string[]] $ToolArguments) {
    & $Executable @ToolArguments
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

function Build-MindMapFixtures($Maven, $Java) {
    $antClasspath = @('lib/ant/lib/*', 'lib/*', 'lib/mpsant/*' | ForEach-Object { Join-Path $env:MPS_HOME $_ }) -join [IO.Path]::PathSeparator
    foreach ($release in 'v1', 'v2') {
        $fixture = Join-Path $PSScriptRoot "src/test/resources/plugin/mindmap/$release"
        $project = Join-Path $fixture 'target/mps'
        $log = Join-Path $fixture 'target/make-log'
        New-Item -ItemType Directory -Force -Path $project, $log | Out-Null
        Get-ChildItem -LiteralPath (Join-Path $fixture 'mps') -Force | Copy-Item -Destination $project -Recurse -Force
        Invoke-DevTool $Java @(
            '-cp', $antClasspath, 'org.apache.tools.ant.Main',
            '-f', (Join-Path $fixture 'scripts/mindmap.xml'),
            "-Dmps.home=$env:MPS_HOME", "-Dmindmap.project=$project", "-Dmake.log=$log"
        )
        Invoke-DevTool $Maven @('-f', (Join-Path $fixture 'pom.xml'), 'package', '-DskipTests')
    }
}

if ($Command -eq 'help') {
    @'
Usage
  .\dev.ps1 dolt                     Start the local Dolt SQL server in the foreground
  .\dev.ps1 server                   Build, migrate, provision Demo, and start the backend
  .\dev.ps1 test [feature-substring] Run all checks or selected Cucumber features
  .\dev.ps1 help                     Show this help

MPS_HOME points to JetBrains MPS 2026.1.2, build 261.27258.1085.
It defaults to JetBrains/MPS 2026.1.2 under Program Files on Windows.
MPS_DEV_DOLT_PORT (3307), MPS_DEV_HTTP_PORT (8080), and MPS_DEV_DOLT_DATA_DIR
override the local ports and Dolt data directory.
'@
    exit 0
}

if ($Command -ne 'test' -and $PSBoundParameters.ContainsKey('Feature')) {
    throw 'Only the test command accepts a feature filter.'
}

$originalEnvironment = @{}
foreach ($name in @(
    'MPS_HOME', 'JAVA_HOME', 'PATH',
    'MPS_DATABASE_URL', 'MPS_DATABASE_USER', 'MPS_DATABASE_PASSWORD',
    'MPS_SERVER_DATABASE_URL', 'MPS_SERVER_DATABASE_USER', 'MPS_SERVER_DATABASE_PASSWORD', 'MPS_SERVER_DOLT_DATABASE',
    'MPS_TEST_DOLT_URL'
)) {
    $originalEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

Push-Location -LiteralPath $PSScriptRoot
try {
    switch ($Command) {
        'dolt' {
            $dolt = Get-DevTool 'dolt'
            $port = Get-DevPort 'MPS_DEV_DOLT_PORT' 3307
            $data = $env:MPS_DEV_DOLT_DATA_DIR
            if ([string]::IsNullOrWhiteSpace($data)) {
                $data = Join-Path $env:LOCALAPPDATA 'mps-web-backend/dolt'
            }
            New-Item -ItemType Directory -Force -Path $data | Out-Null
            $data = (Resolve-Path -LiteralPath $data).Path
            Invoke-DevTool $dolt @('--data-dir', $data, 'sql-server', '--host', '127.0.0.1', '--port', "$port")
        }
        'server' {
            $maven = Get-DevTool 'mvn'
            $dolt = Get-DevTool 'dolt'
            $doltPort = Get-DevPort 'MPS_DEV_DOLT_PORT' 3307
            $httpPort = Get-DevPort 'MPS_DEV_HTTP_PORT' 8080
            Use-MpsRuntime | Out-Null

            & $dolt --host 127.0.0.1 --port $doltPort --no-tls sql -q 'CREATE DATABASE IF NOT EXISTS mps_web_backend;'
            if ($LASTEXITCODE -ne 0) {
                [Console]::Error.WriteLine("Could not initialize the local database on port $doltPort. Check that .\dev.ps1 dolt is running.")
                exit $LASTEXITCODE
            }
            Invoke-DevTool $maven @('package', '-DskipTests')

            $databaseUrl = "jdbc:mysql://127.0.0.1:$doltPort/mps_web_backend?sessionVariables=dolt_transaction_commit=0"
            $env:MPS_DATABASE_URL = $databaseUrl
            $env:MPS_DATABASE_USER = 'root'
            $env:MPS_DATABASE_PASSWORD = $null
            Invoke-DevTool $maven @('-f', 'database/pom.xml', 'liquibase:update')

            $env:MPS_SERVER_DATABASE_URL = $databaseUrl
            $env:MPS_SERVER_DATABASE_USER = 'root'
            $env:MPS_SERVER_DATABASE_PASSWORD = $null
            $env:MPS_SERVER_DOLT_DATABASE = 'mps_web_backend'
            $runner = Join-Path $PSScriptRoot 'run.ps1'
            & $runner -ServerArguments @('--provision', '--repository=Demo', '--model=example.main')
            if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
            & $runner -ServerArguments @('--server.address=127.0.0.1', "--server.port=$httpPort")
            if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        }
        'test' {
            $maven = Get-DevTool 'mvn'
            $java = Use-MpsRuntime
            if ([string]::IsNullOrWhiteSpace($env:MPS_TEST_DOLT_URL)) {
                $doltPort = Get-DevPort 'MPS_DEV_DOLT_PORT' 3307
                $env:MPS_TEST_DOLT_URL = "jdbc:mysql://127.0.0.1:$doltPort/"
            }
            Invoke-DevTool $maven @('install', '-DskipTests')
            Build-MindMapFixtures $maven $java

            if ([string]::IsNullOrWhiteSpace($Feature)) {
                Invoke-DevTool $maven @('verify')
            } else {
                $pluginDirectory = $env:MPS_TEST_PLUGIN_DIRECTORY
                if ([string]::IsNullOrWhiteSpace($pluginDirectory)) { $pluginDirectory = 'src/test/resources/plugin/mindmap' }
                $featuresDirectory = $env:MPS_TEST_FEATURES_DIRECTORY
                if ([string]::IsNullOrWhiteSpace($featuresDirectory)) { $featuresDirectory = 'src/test/resources/features' }
                $classpath = @('target/test-classes', 'target/mps-web-backend-1.0.0-SNAPSHOT.jar', 'target/test-lib/*') -join [IO.Path]::PathSeparator
                Invoke-DevTool $java @(
                    '--enable-native-access=ALL-UNNAMED', '-cp', $classpath, 'org.mps.server.cucumber.CucumberCliRunner',
                    '--plugin-dir', $pluginDirectory, '--features-dir', $featuresDirectory,
                    '--feature', $Feature, '--report-dir', 'target/cucumber-filtered'
                )
            }
        }
    }
} finally {
    foreach ($name in $originalEnvironment.Keys) {
        $previous = $originalEnvironment[$name]
        if ($null -eq $previous) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($name, $previous, 'Process')
        }
    }
    Pop-Location
}
