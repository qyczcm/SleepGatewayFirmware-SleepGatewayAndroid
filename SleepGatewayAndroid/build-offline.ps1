$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
if (Test-Path 'C:/Program Files/Android/Android Studio1/jbr/bin/java.exe') {
    $env:JAVA_HOME='C:/Program Files/Android/Android Studio1/jbr'
}
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME="$env:LOCALAPPDATA/Android/Sdk" }
$cached=Get-ChildItem "$HOME/.gradle/wrapper/dists/gradle-9.3.1-bin/*/gradle-9.3.1/bin/gradle.bat" | Select-Object -First 1
if (!$cached) { throw "Gradle 9.3.1 not cached. Run gradlew.bat online first." }
& $cached.FullName --offline :app:assembleDebug
exit $LASTEXITCODE
