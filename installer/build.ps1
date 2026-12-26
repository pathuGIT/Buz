# Builds dist\Buz-Setup.exe. Needs a JDK (25 or newer) and Inno Setup.
#   powershell -ExecutionPolicy Bypass -File installer\build.ps1 -Jdk "C:\path\to\jdk-25"
param(
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Version
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$build = Join-Path $root 'build'
$app = Join-Path $build 'app'

# Version and GitHub repository: the installed Buz needs both to look for updates.
$release = Get-Content "$root\release.properties" -Raw
if (-not $Version) { $Version = [regex]::Match($release, '(?m)^version=(\S+)').Groups[1].Value }
$repo = [regex]::Match($release, '(?m)^repo=(\S+)').Groups[1].Value
if (-not $repo) { $repo = $env:GITHUB_REPOSITORY }
if (-not $repo -and (Test-Path "$root\.git") -and (Get-Command git -ErrorAction SilentlyContinue)) {
    $origin = git -C $root config --get remote.origin.url
    $repo = [regex]::Match("$origin", 'github\.com[:/]([\w.-]+/[\w.-]+?)(\.git)?$').Groups[1].Value
}
if (-not $repo) { Write-Warning 'No GitHub repository known: this build will not look for updates.' }

if (-not $Jdk -or -not (Test-Path "$Jdk\bin\jlink.exe")) { throw 'Pass -Jdk with the folder of a JDK 25.' }
$iscc = @(
    "$env:LOCALAPPDATA\Programs\Inno Setup 7\ISCC.exe",
    "$env:ProgramFiles\Inno Setup 7\ISCC.exe",
    "${env:ProgramFiles(x86)}\Inno Setup 7\ISCC.exe",
    "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe"
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) { throw 'Inno Setup was not found.' }

function Confirm-Step { if ($LASTEXITCODE -ne 0) { throw "A build step failed (exit code $LASTEXITCODE)." } }

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory "$build\classes", $app | Out-Null

# Make the icons from icon.png and icon-b.png, before web\ is copied.
Push-Location $root
& "$Jdk\bin\java.exe" "$PSScriptRoot\MakeIcon.java" "$app\buz.ico"; Confirm-Step
Pop-Location

& "$Jdk\bin\javac.exe" -encoding utf8 -d "$build\classes" "$root\Server.java"; Confirm-Step
& "$Jdk\bin\jar.exe" --create --file "$app\Buz.jar" --main-class Server -C "$build\classes" .; Confirm-Step
Copy-Item "$root\web" "$app\web" -Recurse
Copy-Item "$root\LICENSE" $app
Set-Content "$app\release.properties" "version=$Version`nrepo=$repo" -Encoding ascii

# A Java of its own, with only the parts Buz and ordinary programs need.
& "$Jdk\bin\jlink.exe" --add-modules java.se,jdk.compiler,jdk.httpserver,jdk.zipfs,jdk.charsets,jdk.unsupported `
    --strip-debug --no-header-files --no-man-pages --compress zip-6 --output "$app\runtime"; Confirm-Step

& $iscc "/DAppVersion=$Version" "$PSScriptRoot\Buz.iss"; Confirm-Step
Get-Item "$root\dist\Buz-Setup.exe" | ForEach-Object { '{0}  {1:N0} MB' -f $_.FullName, ($_.Length / 1MB) }
