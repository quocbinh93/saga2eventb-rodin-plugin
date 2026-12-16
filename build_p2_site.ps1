param(
    [string]$RodinHome = "C:\rodin"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$distDir = Join-Path $root "dist"
$stageDir = Join-Path $distDir "p2_stage"
$siteDir = Join-Path $distDir "p2_site"
$pluginJar = Join-Path $distDir "org.saga2eventb.rodin_1.0.0.jar"
$featureJarName = "org.saga2eventb.rodin.feature_1.0.0.jar"
$zipPath = Join-Path $distDir "Saga2EventB-Rodin-UpdateSite-1.0.0.zip"

# 1. Ensure plugin JAR is up-to-date
if (-not (Test-Path $pluginJar)) {
    Write-Host "Plugin JAR not found; running build_and_install.ps1 -SkipInstall first..."
    & powershell -ExecutionPolicy Bypass -File (Join-Path $root "build_and_install.ps1") -RodinHome $RodinHome -SkipInstall
}

# 2. Prepare staging directory (features/ + plugins/)
if (Test-Path $stageDir) { Remove-Item -Recurse -Force $stageDir }
if (Test-Path $siteDir) { Remove-Item -Recurse -Force $siteDir }
New-Item -ItemType Directory -Force -Path (Join-Path $stageDir "plugins") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $stageDir "features") | Out-Null
New-Item -ItemType Directory -Force -Path $siteDir | Out-Null

Copy-Item $pluginJar (Join-Path $stageDir "plugins\org.saga2eventb.rodin_1.0.0.jar") -Force

# Package feature.xml into feature JAR
$featureJar = Join-Path $stageDir "features\$featureJarName"
& jar cf $featureJar -C (Join-Path $root "feature") feature.xml
if ($LASTEXITCODE -ne 0) { throw "Failed to package feature JAR." }

# 3. Invoke Rodin's headless Eclipse p2 FeaturesAndBundlesPublisher
$launcherJar = Get-ChildItem (Join-Path $RodinHome "plugins") -Filter "org.eclipse.equinox.launcher_*.jar" | Select-Object -First 1
if ($null -eq $launcherJar) { throw "Equinox launcher JAR not found in $RodinHome\plugins" }

$siteUri = "file:/" + ($siteDir -replace "\\", "/")
$catUri = "file:/" + ((Join-Path $root "category.xml") -replace "\\", "/")

Write-Host "=== Publishing Eclipse p2 Metadata & Artifacts ==="
& java -jar $launcherJar.FullName `
    -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher `
    -metadataRepository $siteUri `
    -artifactRepository $siteUri `
    -source $stageDir `
    -configs ANY `
    -compress `
    -publishArtifacts
if ($LASTEXITCODE -ne 0) { throw "FeaturesAndBundlesPublisher failed!" }

Write-Host "=== Publishing p2 Category (for Help -> Install New Software grouping) ==="
& java -jar $launcherJar.FullName `
    -application org.eclipse.equinox.p2.publisher.CategoryPublisher `
    -metadataRepository $siteUri `
    -categoryDefinition $catUri `
    -compress
if ($LASTEXITCODE -ne 0) { throw "CategoryPublisher failed!" }

# 4. Create offline installable Update Site ZIP
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
Compress-Archive -Path (Join-Path $siteDir "*") -DestinationPath $zipPath -Force

Write-Host "========================================================================="
Write-Host "p2 Update Site Folder (for GitHub Pages): $siteDir"
Write-Host "Offline Archive ZIP (for other machines): $zipPath"
Get-ChildItem $siteDir | Select-Object Name, Length
