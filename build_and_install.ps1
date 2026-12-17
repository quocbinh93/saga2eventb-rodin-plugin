param(
    [string]$RodinHome = "C:\rodin",
    [switch]$SkipInstall
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$binDir = Join-Path $root "bin"
$distDir = Join-Path $root "dist"
$jarName = "org.saga2eventb.rodin_1.2.0.jar"
$jarPath = Join-Path $distDir $jarName

Write-Host "=== 1. Resolving Eclipse/Rodin Target Platform JARs from $RodinHome\plugins ==="
$pluginsDir = Join-Path $RodinHome "plugins"
if (-not (Test-Path $pluginsDir)) {
    throw "Rodin plugins directory not found at: $pluginsDir"
}

$neededPatterns = @(
    "org.eclipse.osgi_*.jar",
    "org.eclipse.equinox.common_*.jar",
    "org.eclipse.core.runtime_*.jar",
    "org.eclipse.core.resources_*.jar",
    "org.eclipse.core.jobs_*.jar",
    "org.eclipse.core.commands_*.jar",
    "org.eclipse.jface_*.jar",
    "org.eclipse.swt.win32.win32.x86_64_*.jar",
    "org.eclipse.swt_*.jar",
    "org.eclipse.ui_*.jar",
    "org.eclipse.ui.workbench_*.jar",
    "org.rodinp.core_*.jar",
    "org.eventb.core_*.jar"
)

$cpJars = @()
foreach ($pat in $neededPatterns) {
    $found = Get-ChildItem $pluginsDir -Filter $pat | Select-Object -First 1
    if ($null -ne $found) {
        $cpJars += $found.FullName
    }
}
$classpath = $cpJars -join ";"
Write-Host "Resolved $($cpJars.Count) Rodin/Eclipse target JARs."

Write-Host "=== 2. Compiling org.saga2eventb.rodin (Java 17) ==="
if (Test-Path $binDir) { Remove-Item -Recurse -Force $binDir }
New-Item -ItemType Directory -Force -Path $binDir | Out-Null
New-Item -ItemType Directory -Force -Path $distDir | Out-Null

$javaFiles = Get-ChildItem (Join-Path $root "src") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& javac --release 17 -encoding UTF-8 -cp $classpath -d $binDir $javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac compilation failed!" }
Write-Host "Compiled $($javaFiles.Count) Java source files cleanly."

Write-Host "=== 3. Running End-to-End Importer + Native Rodin XML Self-Test ==="
$crawledDir = Join-Path (Split-Path -Parent $root) "tool_saga2eventb\examples\crawled_sources"
& java -cp $binDir org.saga2eventb.rodin.test.PluginCoreSelfTest $crawledDir
if ($LASTEXITCODE -ne 0) { throw "PluginCoreSelfTest failed!" }

Write-Host "=== 4. Packaging OSGi Plugin Bundle: $jarName ==="
Copy-Item (Join-Path $root "plugin.xml") (Join-Path $binDir "plugin.xml") -Force
$manifest = Join-Path $root "META-INF\MANIFEST.MF"
& jar cfm $jarPath $manifest -C $binDir .
if ($LASTEXITCODE -ne 0) { throw "jar packaging failed!" }
Write-Host "Built OSGi plugin bundle: $jarPath"

if (-not $SkipInstall) {
    $dropinsDir = Join-Path $RodinHome "dropins"
    New-Item -ItemType Directory -Force -Path $dropinsDir | Out-Null
    Get-ChildItem $dropinsDir -Filter "org.saga2eventb.rodin_*.jar" | Remove-Item -Force
    $destJar = Join-Path $dropinsDir $jarName
    Copy-Item $jarPath $destJar -Force
    $bInfo = Join-Path $RodinHome "configuration\org.eclipse.equinox.simpleconfigurator\bundles.info"
    if (Test-Path $bInfo) {
        $bLines = Get-Content $bInfo -Encoding UTF8 | Where-Object { $_ -notmatch "^org\.saga2eventb\.rodin," }
        $bLines += "org.saga2eventb.rodin,1.2.0,dropins/$jarName,4,false"
        [System.IO.File]::WriteAllLines($bInfo, $bLines, [System.Text.UTF8Encoding]::new($false))
    }
    Write-Host "=== 5. Installed into Rodin dropins & registered in bundles.info: $destJar ==="
    Write-Host "Launch Rodin once with: $RodinHome\rodin.exe -clean"
}
