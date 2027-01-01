$ErrorActionPreference = "Stop"
$proj = "c:\Users\regisba\Documents\antigravity\regiscar-player"
$tools = "C:\Users\regisba\.gemini\antigravity\brain\7968d3ab-789c-4712-ac07-e49b3f6b5760\scratch\android_tools"
$jdk = "$tools\jdk\jdk-17.0.21.1+2"
$sdk = "$tools\sdk"
$bt = "$sdk\build-tools\34.0.0"
$androidJar = "$sdk\platforms\android-29\android.jar"

$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$bt;$env:PATH"

$build = "$proj\build"
if (Test-Path $build) { Remove-Item -Recurse -Force $build }
New-Item -ItemType Directory -Force -Path "$build\res_flat", "$build\gen", "$build\classes", "$build\dex" | Out-Null

Write-Host "=== 1. aapt2 compile ==="
& "$bt\aapt2.exe" compile --dir "$proj\app\src\main\res" -o "$build\res_flat\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "=== 2. aapt2 link ==="
& "$bt\aapt2.exe" link `
    -o "$build\unsigned.apk" `
    -I "$androidJar" `
    --manifest "$proj\app\src\main\AndroidManifest.xml" `
    --java "$build\gen" `
    --min-sdk-version 21 `
    --target-sdk-version 29 `
    "$build\res_flat\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "=== 3. javac ==="
$javaFiles = @(Get-ChildItem "$proj\app\src\main\java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }) +
             @(Get-ChildItem "$build\gen" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
& "$jdk\bin\javac.exe" -encoding UTF-8 -source 1.8 -target 1.8 -classpath "$androidJar" -d "$build\classes" @javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "=== 4. d8 ==="
& "$jdk\bin\jar.exe" cf "$build\classes.jar" -C "$build\classes" .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
& "$bt\d8.bat" --min-api 21 --lib "$androidJar" --output "$build\dex" "$build\classes.jar"
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "=== 5. Pack classes.dex into APK ==="
Start-Sleep -Milliseconds 500
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$build\unsigned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$build\dex\classes.dex", "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

Write-Host "=== 6. zipalign ==="
& "$bt\zipalign.exe" -f -p 4 "$build\unsigned.apk" "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "=== 7. Generate keystore (if needed) & sign APK ==="
$ks = "$proj\regiscar_player.jks"
if (!(Test-Path $ks)) {
    $ErrorActionPreference = "Continue"
    & "$jdk\bin\keytool.exe" -genkeypair -keystore "$ks" -storepass regiscar2026 -keypass regiscar2026 -alias regiscarplayer -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=RegisCar Player, O=RegisCar, C=BR" 2>&1 | Out-Null
    $ErrorActionPreference = "Stop"
}
$outApk = "$proj\RegisCar-Player-v2.3.0.apk"
& "$bt\apksigner.bat" sign --ks "$ks" --ks-pass pass:regiscar2026 --key-pass pass:regiscar2026 --ks-key-alias regiscarplayer --out "$outApk" "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

Write-Host "=== 8. Verify APK ==="
& "$bt\apksigner.bat" verify --verbose "$outApk"
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

Get-Item "$outApk" | Select-Object FullName, @{N='KB';E={[math]::Round($_.Length/1KB,1)}}
