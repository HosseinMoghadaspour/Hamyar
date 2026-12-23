# Manual APK builder for Hamyar (no Gradle/AGP needed).
# Uses only: JDK 17+, Android SDK platform android.jar, and build-tools (aapt2, d8, zipalign, apksigner).
# The Gradle project in this repo builds the exact same sources in Android Studio.
param(
    [string]$JdkHome = "",
    [string]$SdkDir = "",
    [switch]$Release
)
# Native tools (javac, d8, apksigner) write progress/warnings to stderr; don't let Windows
# PowerShell treat those as terminating errors. Failures are detected via $LASTEXITCODE/throw.
$ErrorActionPreference = 'Continue'
$project = Split-Path -Parent $PSScriptRoot
Set-Location $project

function Find-Jdk {
    param([string]$Preferred)
    $candidates = @()
    if ($Preferred) { $candidates += $Preferred }
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    $candidates += 'C:\Users\as\Android\tools\jdk17'
    $candidates += 'C:\Program Files\Android\Android Studio\jbr'
    $candidates += 'C:\Program Files\Java\jdk-17'
    foreach ($c in $candidates) {
        if (-not $c) { continue }
        $direct = Join-Path $c 'bin\javac.exe'
        if (Test-Path $direct) { return (Resolve-Path $c).Path }
        if (Test-Path $c) {
            $hit = Get-ChildItem $c -Directory -ErrorAction SilentlyContinue | ForEach-Object {
                $j = Join-Path $_.FullName 'bin\javac.exe'
                if (Test-Path $j) { $_.FullName }
            } | Select-Object -First 1
            if ($hit) { return $hit }
        }
    }
    throw 'JDK 17+ not found. Pass -JdkHome <path-to-jdk>.'
}

function Find-Sdk {
    param([string]$Preferred)
    $candidates = @()
    if ($Preferred) { $candidates += $Preferred }
    if ($env:ANDROID_HOME) { $candidates += $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $candidates += $env:ANDROID_SDK_ROOT }
    $localProps = Join-Path $project 'local.properties'
    if (Test-Path $localProps) {
        $line = Get-Content $localProps | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($line) { $candidates += ($line -replace '^sdk\.dir=', '' -replace '\\:', ':' -replace '\\\\', '\') }
    }
    $candidates += 'C:\Users\as\Android\Sdk'
    $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
    foreach ($c in $candidates) {
        if ($c -and (Test-Path (Join-Path $c 'platforms'))) { return (Resolve-Path $c).Path }
    }
    throw 'Android SDK not found. Pass -SdkDir <path-to-sdk>.'
}

$jdk = Find-Jdk -Preferred $JdkHome
$sdk = Find-Sdk -Preferred $SdkDir
$env:JAVA_HOME = $jdk
$env:PATH = (Join-Path $jdk 'bin') + ';' + $env:PATH
Write-Host "JDK: $jdk"
Write-Host "SDK: $sdk"

$res = Join-Path $project 'app\src\main\res'
$assets = Join-Path $project 'app\src\main\assets'
$srcJava = Join-Path $project 'app\src\main\java'
$manifestSrc = Join-Path $project 'app\src\main\AndroidManifest.xml'

$jarCandidates = @()
foreach ($api in 34, 35, 36, 33) {
    $jarCandidates += (Join-Path $sdk "platforms\android-$api\android.jar")
}
$androidJar = $jarCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $androidJar) { throw 'android.jar not found in SDK platforms (android-34+ recommended).' }

$btRoot = Join-Path $sdk 'build-tools'
$btCandidates = @()
if (Test-Path $btRoot) {
    $btCandidates = Get-ChildItem $btRoot -Directory | Sort-Object Name -Descending | ForEach-Object { $_.FullName }
}
$bt = $null
foreach ($c in $btCandidates) {
    if ((Test-Path (Join-Path $c 'aapt2.exe')) -and (Test-Path (Join-Path $c 'd8.bat'))) { $bt = $c; break }
}
if (-not $bt) { throw 'Android build-tools (with aapt2, d8, zipalign, apksigner) not found.' }
Write-Host "Build tools: $bt"

$aapt2 = Join-Path $bt 'aapt2.exe'
$aapt = Join-Path $bt 'aapt.exe'
$d8 = Join-Path $bt 'd8.bat'
$zipalign = Join-Path $bt 'zipalign.exe'
$apksigner = Join-Path $bt 'apksigner.bat'

$build = Join-Path $project 'build\manual'
$gen = Join-Path $build 'gen'
$classes = Join-Path $build 'classes'
$dexDir = Join-Path $build 'dex'
$dist = Join-Path $project 'dist'

# Keep the manual APK builder in sync with the Android Gradle version metadata.
$gradleFile = Join-Path $project 'app\build.gradle'
$gradleText = Get-Content $gradleFile -Raw -Encoding UTF8
$versionCodeMatch = [regex]::Match($gradleText, '(?m)^\s*versionCode\s+(\d+)\s*
New-Item -ItemType Directory -Force -Path $gen, $classes, $dexDir, $dist | Out-Null

# 1) Manifest copy with package attribute (aapt2 needs it; AGP 8 forbids it in source).
$manifest = Join-Path $build 'AndroidManifest.xml'
$manifestText = Get-Content $manifestSrc -Raw -Encoding UTF8
if ($manifestText -notmatch 'package\s*=') {
    $manifestText = $manifestText -replace '<manifest\s', '<manifest package="ir.hamyar.assistant" '
}
[IO.File]::WriteAllText($manifest, $manifestText, (New-Object System.Text.UTF8Encoding($false)))

# 2) Compile resources.
$resZip = Join-Path $build 'resources.zip'
Write-Host 'Compiling resources (aapt2 compile)...'
& $aapt2 compile --dir $res -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# 3) Link resources + assets -> base APK + R.java.
$baseApk = Join-Path $build 'base.apk'
Write-Host 'Linking resources (aapt2 link)...'
& $aapt2 link -o $baseApk -I $androidJar --manifest $manifest -A $assets --java $gen `
    --min-sdk-version 23 --target-sdk-version 28 --version-code $versionCode --version-name $versionName `
    --auto-add-overlay $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 4) Compile Java sources.
$sourceList = Join-Path $build 'sources.txt'
$sources = @()
$sources += Get-ChildItem $srcJava -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
$sources += Get-ChildItem $gen -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
[IO.File]::WriteAllLines($sourceList, $sources, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Compiling $($sources.Count) Java files (javac)..."
& (Join-Path $jdk 'bin\javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:none `
    -bootclasspath $androidJar -d $classes "@$sourceList" 2>&1 | ForEach-Object {
        $line = "$_"
        if ($line -notmatch 'source value 8 is obsolete|target value 8 is obsolete|To suppress warnings about obsolete options') { Write-Host $line }
    }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 5) Dex with d8 (package classes into a jar first; d8 handles jars reliably).
$classesJar = Join-Path $build 'classes.jar'
& (Join-Path $jdk 'bin\jar.exe') cf $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar packaging failed' }
Write-Host 'Dexing (d8)...'
& $d8 --release --min-api 23 --lib $androidJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 6) Add classes.dex to APK using aapt (legacy) add.
$withDex = Join-Path $build 'withdex.apk'
Copy-Item $baseApk $withDex -Force
Push-Location $dexDir
try {
    Get-ChildItem -Filter '*.dex' | ForEach-Object {
        & $aapt add $withDex $_.Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt add failed for $($_.Name)" }
    }
} finally { Pop-Location }

# 7) Align + sign (debug key, or release key if provided via keystore.properties).
$aligned = Join-Path $build 'aligned.apk'
Write-Host 'Aligning (zipalign)...'
& $zipalign -f -p 4 $withDex $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$ks = Join-Path $project 'debug.keystore'
$ksPass = 'android'
$keyAlias = 'androiddebugkey'
$outName = "Hamyar-$versionName.apk"
if ($Release) {
    $props = Join-Path $project 'keystore.properties'
    if (-not (Test-Path $props)) {
        throw 'Release signing requires keystore.properties. Refusing to sign a release APK with the debug key.'
    }
    $map = @{}
    Get-Content $props | ForEach-Object { if ($_ -match '^([^=]+)=(.*)
if (-not (Test-Path $ks)) {
    Write-Host 'Generating debug keystore...'
    & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -keystore $ks -storepass $ksPass -alias $keyAlias `
        -keypass $ksPass -dname 'CN=Hamyar Debug,O=Hamyar,C=IR' -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$final = Join-Path $dist $outName
Write-Host 'Signing (apksigner)...'
& $apksigner sign --v4-signing-enabled false --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$keyPass" --ks-key-alias $keyAlias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

& $apksigner verify --verbose $final | Select-Object -First 6
$size = [Math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host "APK ready: $final ($size KB)"
)
$versionNameMatch = [regex]::Match($gradleText, '(?m)^\s*versionName\s+"([^"]+)"\s*
New-Item -ItemType Directory -Force -Path $gen, $classes, $dexDir, $dist | Out-Null

# 1) Manifest copy with package attribute (aapt2 needs it; AGP 8 forbids it in source).
$manifest = Join-Path $build 'AndroidManifest.xml'
$manifestText = Get-Content $manifestSrc -Raw -Encoding UTF8
if ($manifestText -notmatch 'package\s*=') {
    $manifestText = $manifestText -replace '<manifest\s', '<manifest package="ir.hamyar.assistant" '
}
[IO.File]::WriteAllText($manifest, $manifestText, (New-Object System.Text.UTF8Encoding($false)))

# 2) Compile resources.
$resZip = Join-Path $build 'resources.zip'
Write-Host 'Compiling resources (aapt2 compile)...'
& $aapt2 compile --dir $res -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# 3) Link resources + assets -> base APK + R.java.
$baseApk = Join-Path $build 'base.apk'
Write-Host 'Linking resources (aapt2 link)...'
& $aapt2 link -o $baseApk -I $androidJar --manifest $manifest -A $assets --java $gen `
    --min-sdk-version 23 --target-sdk-version 28 --version-code 18 --version-name 2.2.1 `
    --auto-add-overlay $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 4) Compile Java sources.
$sourceList = Join-Path $build 'sources.txt'
$sources = @()
$sources += Get-ChildItem $srcJava -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
$sources += Get-ChildItem $gen -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
[IO.File]::WriteAllLines($sourceList, $sources, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Compiling $($sources.Count) Java files (javac)..."
& (Join-Path $jdk 'bin\javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:none `
    -bootclasspath $androidJar -d $classes "@$sourceList" 2>&1 | ForEach-Object {
        $line = "$_"
        if ($line -notmatch 'source value 8 is obsolete|target value 8 is obsolete|To suppress warnings about obsolete options') { Write-Host $line }
    }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 5) Dex with d8 (package classes into a jar first; d8 handles jars reliably).
$classesJar = Join-Path $build 'classes.jar'
& (Join-Path $jdk 'bin\jar.exe') cf $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar packaging failed' }
Write-Host 'Dexing (d8)...'
& $d8 --release --min-api 23 --lib $androidJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 6) Add classes.dex to APK using aapt (legacy) add.
$withDex = Join-Path $build 'withdex.apk'
Copy-Item $baseApk $withDex -Force
Push-Location $dexDir
try {
    Get-ChildItem -Filter '*.dex' | ForEach-Object {
        & $aapt add $withDex $_.Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt add failed for $($_.Name)" }
    }
} finally { Pop-Location }

# 7) Align + sign (debug key, or release key if provided via keystore.properties).
$aligned = Join-Path $build 'aligned.apk'
Write-Host 'Aligning (zipalign)...'
& $zipalign -f -p 4 $withDex $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$ks = Join-Path $project 'debug.keystore'
$ksPass = 'android'
$keyAlias = 'androiddebugkey'
$outName = 'Hamyar-2.2.1.apk'
if ($Release) {
    $props = Join-Path $project 'keystore.properties'
    if (Test-Path $props) {
        $map = @{}
        Get-Content $props | ForEach-Object { if ($_ -match '^([^=]+)=(.*)$') { $map[$Matches[1].Trim()] = $Matches[2].Trim() } }
        $ks = Join-Path $project $map['storeFile']
        $ksPass = $map['storePassword']
        $keyAlias = $map['keyAlias']
        $outName = 'Hamyar-2.2.1-release.apk'
    } else {
        Write-Host 'keystore.properties not found; signing release build with debug key.'
    }
}
if (-not (Test-Path $ks)) {
    Write-Host 'Generating debug keystore...'
    & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -keystore $ks -storepass $ksPass -alias $keyAlias `
        -keypass $ksPass -dname 'CN=Hamyar Debug,O=Hamyar,C=IR' -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$final = Join-Path $dist $outName
Write-Host 'Signing (apksigner)...'
& $apksigner sign --v4-signing-enabled false --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --ks-key-alias $keyAlias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

& $apksigner verify --verbose $final | Select-Object -First 6
$size = [Math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host "APK ready: $final ($size KB)"
)
if (-not $versionCodeMatch.Success -or -not $versionNameMatch.Success) {
    throw 'Could not read versionCode/versionName from app/build.gradle.'
}
$versionCode = $versionCodeMatch.Groups[1].Value
$versionName = $versionNameMatch.Groups[1].Value

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $gen, $classes, $dexDir, $dist | Out-Null

# 1) Manifest copy with package attribute (aapt2 needs it; AGP 8 forbids it in source).
$manifest = Join-Path $build 'AndroidManifest.xml'
$manifestText = Get-Content $manifestSrc -Raw -Encoding UTF8
if ($manifestText -notmatch 'package\s*=') {
    $manifestText = $manifestText -replace '<manifest\s', '<manifest package="ir.hamyar.assistant" '
}
[IO.File]::WriteAllText($manifest, $manifestText, (New-Object System.Text.UTF8Encoding($false)))

# 2) Compile resources.
$resZip = Join-Path $build 'resources.zip'
Write-Host 'Compiling resources (aapt2 compile)...'
& $aapt2 compile --dir $res -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# 3) Link resources + assets -> base APK + R.java.
$baseApk = Join-Path $build 'base.apk'
Write-Host 'Linking resources (aapt2 link)...'
& $aapt2 link -o $baseApk -I $androidJar --manifest $manifest -A $assets --java $gen `
    --min-sdk-version 23 --target-sdk-version 28 --version-code 18 --version-name 2.2.1 `
    --auto-add-overlay $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 4) Compile Java sources.
$sourceList = Join-Path $build 'sources.txt'
$sources = @()
$sources += Get-ChildItem $srcJava -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
$sources += Get-ChildItem $gen -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
[IO.File]::WriteAllLines($sourceList, $sources, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Compiling $($sources.Count) Java files (javac)..."
& (Join-Path $jdk 'bin\javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:none `
    -bootclasspath $androidJar -d $classes "@$sourceList" 2>&1 | ForEach-Object {
        $line = "$_"
        if ($line -notmatch 'source value 8 is obsolete|target value 8 is obsolete|To suppress warnings about obsolete options') { Write-Host $line }
    }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 5) Dex with d8 (package classes into a jar first; d8 handles jars reliably).
$classesJar = Join-Path $build 'classes.jar'
& (Join-Path $jdk 'bin\jar.exe') cf $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar packaging failed' }
Write-Host 'Dexing (d8)...'
& $d8 --release --min-api 23 --lib $androidJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 6) Add classes.dex to APK using aapt (legacy) add.
$withDex = Join-Path $build 'withdex.apk'
Copy-Item $baseApk $withDex -Force
Push-Location $dexDir
try {
    Get-ChildItem -Filter '*.dex' | ForEach-Object {
        & $aapt add $withDex $_.Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt add failed for $($_.Name)" }
    }
} finally { Pop-Location }

# 7) Align + sign (debug key, or release key if provided via keystore.properties).
$aligned = Join-Path $build 'aligned.apk'
Write-Host 'Aligning (zipalign)...'
& $zipalign -f -p 4 $withDex $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$ks = Join-Path $project 'debug.keystore'
$ksPass = 'android'
$keyAlias = 'androiddebugkey'
$outName = 'Hamyar-2.2.1.apk'
if ($Release) {
    $props = Join-Path $project 'keystore.properties'
    if (Test-Path $props) {
        $map = @{}
        Get-Content $props | ForEach-Object { if ($_ -match '^([^=]+)=(.*)$') { $map[$Matches[1].Trim()] = $Matches[2].Trim() } }
        $ks = Join-Path $project $map['storeFile']
        $ksPass = $map['storePassword']
        $keyAlias = $map['keyAlias']
        $outName = 'Hamyar-2.2.1-release.apk'
    } else {
        Write-Host 'keystore.properties not found; signing release build with debug key.'
    }
}
if (-not (Test-Path $ks)) {
    Write-Host 'Generating debug keystore...'
    & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -keystore $ks -storepass $ksPass -alias $keyAlias `
        -keypass $ksPass -dname 'CN=Hamyar Debug,O=Hamyar,C=IR' -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$final = Join-Path $dist $outName
Write-Host 'Signing (apksigner)...'
& $apksigner sign --v4-signing-enabled false --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --ks-key-alias $keyAlias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

& $apksigner verify --verbose $final | Select-Object -First 6
$size = [Math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host "APK ready: $final ($size KB)"
) { $map[$Matches[1].Trim()] = $Matches[2].Trim() } }
    foreach ($required in @('storeFile', 'storePassword', 'keyAlias')) {
        if (-not $map.ContainsKey($required) -or [string]::IsNullOrWhiteSpace($map[$required])) {
            throw "keystore.properties is missing required value: $required"
        }
    }
    $ks = Join-Path $project $map['storeFile']
    $ksPass = $map['storePassword']
    $keyPass = $map['keyPassword']
    if ([string]::IsNullOrWhiteSpace($keyPass)) { $keyPass = $ksPass }
    $keyAlias = $map['keyAlias']
    $outName = "Hamyar-$versionName-release.apk"
    if (-not (Test-Path $ks)) { throw "Release keystore not found: $ks" }
}
if (-not (Test-Path $ks)) {
    Write-Host 'Generating debug keystore...'
    & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -keystore $ks -storepass $ksPass -alias $keyAlias `
        -keypass $ksPass -dname 'CN=Hamyar Debug,O=Hamyar,C=IR' -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$final = Join-Path $dist $outName
Write-Host 'Signing (apksigner)...'
& $apksigner sign --v4-signing-enabled false --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --ks-key-alias $keyAlias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

& $apksigner verify --verbose $final | Select-Object -First 6
$size = [Math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host "APK ready: $final ($size KB)"
)
$versionNameMatch = [regex]::Match($gradleText, '(?m)^\s*versionName\s+"([^"]+)"\s*
New-Item -ItemType Directory -Force -Path $gen, $classes, $dexDir, $dist | Out-Null

# 1) Manifest copy with package attribute (aapt2 needs it; AGP 8 forbids it in source).
$manifest = Join-Path $build 'AndroidManifest.xml'
$manifestText = Get-Content $manifestSrc -Raw -Encoding UTF8
if ($manifestText -notmatch 'package\s*=') {
    $manifestText = $manifestText -replace '<manifest\s', '<manifest package="ir.hamyar.assistant" '
}
[IO.File]::WriteAllText($manifest, $manifestText, (New-Object System.Text.UTF8Encoding($false)))

# 2) Compile resources.
$resZip = Join-Path $build 'resources.zip'
Write-Host 'Compiling resources (aapt2 compile)...'
& $aapt2 compile --dir $res -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# 3) Link resources + assets -> base APK + R.java.
$baseApk = Join-Path $build 'base.apk'
Write-Host 'Linking resources (aapt2 link)...'
& $aapt2 link -o $baseApk -I $androidJar --manifest $manifest -A $assets --java $gen `
    --min-sdk-version 23 --target-sdk-version 28 --version-code 18 --version-name 2.2.1 `
    --auto-add-overlay $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 4) Compile Java sources.
$sourceList = Join-Path $build 'sources.txt'
$sources = @()
$sources += Get-ChildItem $srcJava -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
$sources += Get-ChildItem $gen -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
[IO.File]::WriteAllLines($sourceList, $sources, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Compiling $($sources.Count) Java files (javac)..."
& (Join-Path $jdk 'bin\javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:none `
    -bootclasspath $androidJar -d $classes "@$sourceList" 2>&1 | ForEach-Object {
        $line = "$_"
        if ($line -notmatch 'source value 8 is obsolete|target value 8 is obsolete|To suppress warnings about obsolete options') { Write-Host $line }
    }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 5) Dex with d8 (package classes into a jar first; d8 handles jars reliably).
$classesJar = Join-Path $build 'classes.jar'
& (Join-Path $jdk 'bin\jar.exe') cf $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar packaging failed' }
Write-Host 'Dexing (d8)...'
& $d8 --release --min-api 23 --lib $androidJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 6) Add classes.dex to APK using aapt (legacy) add.
$withDex = Join-Path $build 'withdex.apk'
Copy-Item $baseApk $withDex -Force
Push-Location $dexDir
try {
    Get-ChildItem -Filter '*.dex' | ForEach-Object {
        & $aapt add $withDex $_.Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt add failed for $($_.Name)" }
    }
} finally { Pop-Location }

# 7) Align + sign (debug key, or release key if provided via keystore.properties).
$aligned = Join-Path $build 'aligned.apk'
Write-Host 'Aligning (zipalign)...'
& $zipalign -f -p 4 $withDex $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$ks = Join-Path $project 'debug.keystore'
$ksPass = 'android'
$keyAlias = 'androiddebugkey'
$outName = 'Hamyar-2.2.1.apk'
if ($Release) {
    $props = Join-Path $project 'keystore.properties'
    if (Test-Path $props) {
        $map = @{}
        Get-Content $props | ForEach-Object { if ($_ -match '^([^=]+)=(.*)$') { $map[$Matches[1].Trim()] = $Matches[2].Trim() } }
        $ks = Join-Path $project $map['storeFile']
        $ksPass = $map['storePassword']
        $keyAlias = $map['keyAlias']
        $outName = 'Hamyar-2.2.1-release.apk'
    } else {
        Write-Host 'keystore.properties not found; signing release build with debug key.'
    }
}
if (-not (Test-Path $ks)) {
    Write-Host 'Generating debug keystore...'
    & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -keystore $ks -storepass $ksPass -alias $keyAlias `
        -keypass $ksPass -dname 'CN=Hamyar Debug,O=Hamyar,C=IR' -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$final = Join-Path $dist $outName
Write-Host 'Signing (apksigner)...'
& $apksigner sign --v4-signing-enabled false --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --ks-key-alias $keyAlias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

& $apksigner verify --verbose $final | Select-Object -First 6
$size = [Math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host "APK ready: $final ($size KB)"
)
if (-not $versionCodeMatch.Success -or -not $versionNameMatch.Success) {
    throw 'Could not read versionCode/versionName from app/build.gradle.'
}
$versionCode = $versionCodeMatch.Groups[1].Value
$versionName = $versionNameMatch.Groups[1].Value

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $gen, $classes, $dexDir, $dist | Out-Null

# 1) Manifest copy with package attribute (aapt2 needs it; AGP 8 forbids it in source).
$manifest = Join-Path $build 'AndroidManifest.xml'
$manifestText = Get-Content $manifestSrc -Raw -Encoding UTF8
if ($manifestText -notmatch 'package\s*=') {
    $manifestText = $manifestText -replace '<manifest\s', '<manifest package="ir.hamyar.assistant" '
}
[IO.File]::WriteAllText($manifest, $manifestText, (New-Object System.Text.UTF8Encoding($false)))

# 2) Compile resources.
$resZip = Join-Path $build 'resources.zip'
Write-Host 'Compiling resources (aapt2 compile)...'
& $aapt2 compile --dir $res -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# 3) Link resources + assets -> base APK + R.java.
$baseApk = Join-Path $build 'base.apk'
Write-Host 'Linking resources (aapt2 link)...'
& $aapt2 link -o $baseApk -I $androidJar --manifest $manifest -A $assets --java $gen `
    --min-sdk-version 23 --target-sdk-version 28 --version-code 18 --version-name 2.2.1 `
    --auto-add-overlay $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 4) Compile Java sources.
$sourceList = Join-Path $build 'sources.txt'
$sources = @()
$sources += Get-ChildItem $srcJava -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
$sources += Get-ChildItem $gen -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
[IO.File]::WriteAllLines($sourceList, $sources, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "Compiling $($sources.Count) Java files (javac)..."
& (Join-Path $jdk 'bin\javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:none `
    -bootclasspath $androidJar -d $classes "@$sourceList" 2>&1 | ForEach-Object {
        $line = "$_"
        if ($line -notmatch 'source value 8 is obsolete|target value 8 is obsolete|To suppress warnings about obsolete options') { Write-Host $line }
    }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 5) Dex with d8 (package classes into a jar first; d8 handles jars reliably).
$classesJar = Join-Path $build 'classes.jar'
& (Join-Path $jdk 'bin\jar.exe') cf $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar packaging failed' }
Write-Host 'Dexing (d8)...'
& $d8 --release --min-api 23 --lib $androidJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 6) Add classes.dex to APK using aapt (legacy) add.
$withDex = Join-Path $build 'withdex.apk'
Copy-Item $baseApk $withDex -Force
Push-Location $dexDir
try {
    Get-ChildItem -Filter '*.dex' | ForEach-Object {
        & $aapt add $withDex $_.Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt add failed for $($_.Name)" }
    }
} finally { Pop-Location }

# 7) Align + sign (debug key, or release key if provided via keystore.properties).
$aligned = Join-Path $build 'aligned.apk'
Write-Host 'Aligning (zipalign)...'
& $zipalign -f -p 4 $withDex $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$ks = Join-Path $project 'debug.keystore'
$ksPass = 'android'
$keyAlias = 'androiddebugkey'
$outName = 'Hamyar-2.2.1.apk'
if ($Release) {
    $props = Join-Path $project 'keystore.properties'
    if (Test-Path $props) {
        $map = @{}
        Get-Content $props | ForEach-Object { if ($_ -match '^([^=]+)=(.*)$') { $map[$Matches[1].Trim()] = $Matches[2].Trim() } }
        $ks = Join-Path $project $map['storeFile']
        $ksPass = $map['storePassword']
        $keyAlias = $map['keyAlias']
        $outName = 'Hamyar-2.2.1-release.apk'
    } else {
        Write-Host 'keystore.properties not found; signing release build with debug key.'
    }
}
if (-not (Test-Path $ks)) {
    Write-Host 'Generating debug keystore...'
    & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -keystore $ks -storepass $ksPass -alias $keyAlias `
        -keypass $ksPass -dname 'CN=Hamyar Debug,O=Hamyar,C=IR' -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$final = Join-Path $dist $outName
Write-Host 'Signing (apksigner)...'
& $apksigner sign --v4-signing-enabled false --ks $ks --ks-pass "pass:$ksPass" --key-pass "pass:$ksPass" --ks-key-alias $keyAlias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

& $apksigner verify --verbose $final | Select-Object -First 6
$size = [Math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host "APK ready: $final ($size KB)"
