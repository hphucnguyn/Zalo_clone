param(
    [string]$ServerHost,
    [ValidateRange(1, 65535)][int]$ServerPort,
    [string]$TlsExpectedHost,
    [switch]$NoBuild
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$overrides = @{}
if ($ServerHost) {
    $overrides['ZALO_CLIENT_SERVER_HOST'] = $ServerHost
    $overrides['ZALO_CLIENT_TLS_EXPECTED_HOST'] = $ServerHost
}
if ($PSBoundParameters.ContainsKey('ServerPort')) {
    $overrides['ZALO_CLIENT_SERVER_PORT'] = [string]$ServerPort
}
if ($TlsExpectedHost) {
    $overrides['ZALO_CLIENT_TLS_EXPECTED_HOST'] = $TlsExpectedHost
}

$saved = @{}
Push-Location -LiteralPath $projectRoot
try {
    foreach ($key in $overrides.Keys) {
        $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, $overrides[$key], 'Process')
    }

    if (-not $NoBuild) {
        mvn -B -pl zalo-client -am '-DskipTests' clean install
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    }

    mvn -pl zalo-client javafx:run
    exit $LASTEXITCODE
} finally {
    foreach ($key in $saved.Keys) {
        [Environment]::SetEnvironmentVariable($key, $saved[$key], 'Process')
    }
    Pop-Location
}
