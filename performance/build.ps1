param([ValidateSet("android-arm","android-arm64","android-x64")][string]$Target="android-arm64")
$ErrorActionPreference="Stop"
function Assert-BuildStep {
    if ($LASTEXITCODE -ne 0) { throw "Build step failed ($LASTEXITCODE)" }
}
Push-Location "$PSScriptRoot/.."
try {
    python performance/fixtures.py
    Assert-BuildStep
    foreach ($engine in "native","compose") {
        .\gradlew.bat -p "performance/$engine" assembleRelease --max-workers=3
        Assert-BuildStep
    }
    Set-Location performance_flutter
    flutter --no-version-check pub get
    Assert-BuildStep
    flutter --no-version-check test --no-pub
    Assert-BuildStep
    flutter --no-version-check build apk --release --no-pub --target-platform $Target
    Assert-BuildStep
} finally {
    Pop-Location
}
