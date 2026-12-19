param(
    [switch]$Test,
    [switch]$Harness,
    [switch]$Prepare,
    [string]$Instance = 'D:\app\pcl2\.minecraft\versions\26.3-Fabric_0.20.1',
    [string]$Jdk = 'C:\Program Files\Java\jdk-25.0.5.0.2'
)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$utf = [System.Text.UTF8Encoding]::new($false)
if (!(Test-Path -LiteralPath "$Jdk\bin\javac.exe")) { $Jdk = $env:JAVA_HOME }
$root = Split-Path -Parent (Split-Path -Parent $Instance)
$ver = Split-Path -Leaf $Instance
$json = Get-Content -LiteralPath "$Instance\$ver.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$deps = @("$Instance\$ver.jar")
foreach($lib in $json.libraries) {
    $p = $lib.name.Split(':')
    if ($p[0] -eq 'ca.weblite' -or ($p.Length -gt 3 -and $p[3] -ne 'natives-windows')) { continue }
    $path = $p[0].Replace('.','/')+'/'+$p[1]+'/'+$p[2]+'/'+($p[1..($p.Length-1)] -join '-')+'.jar'
    if (!(Test-Path -LiteralPath "$root\libraries\$path")) { throw "Missing $path" }
    $deps += "$root\libraries\$path"
}
$dir = Join-Path $PSScriptRoot 'build'
foreach($dest in @('api','libs','args','isolated\mods')) {
    New-Item -ItemType Directory -Force -Path "$dir\$dest" | Out-Null
}
$mods = Get-ChildItem -LiteralPath "$Instance\mods" -File -Filter '*.jar'
$compile = @()
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach($pattern in @('fabric-api-*+26.3.jar','*litematica-fabric-26.3-*.jar','*malilib-fabric-26.3-*.jar','*baritone*fabric*1.20.0*.jar','*modmenu-21*.jar')) {
    $m = @($mods | Where-Object {$_.Name -like $pattern})
    if($m.Count -ne 1) {throw "Expected one $pattern in mods, found $($m.Count)"}
    $mod = $m[0]
    if($pattern -like 'fabric-api-*') {
        $z = [System.IO.Compression.ZipFile]::OpenRead($mod.FullName)
        try {
            foreach ($e in $z.Entries) { if ($e.FullName -like 'META-INF/jars/*.jar') {
                $dest = "$dir\api\$($e.Name)"
                if (!(Test-Path -LiteralPath $dest)) { [System.IO.Compression.ZipFileExtensions]::ExtractToFile($e,$dest) }
                $compile += $dest
            }}
        } finally {$z.Dispose()}
    } else {$compile += $mod.FullName}
    if($Harness -or $Prepare) {
        $dest = "$dir\isolated\mods\$($mod.Name)"
        if (!(Test-Path -LiteralPath $dest)) {Copy-Item -LiteralPath $mod.FullName -Destination $dest}
    }
}
function Write-JavaArgs([string]$FileName, [string[]]$Values) {
    [IO.File]::WriteAllLines("$dir\args\$FileName", [string[]]@($Values | ForEach-Object {'"'+$_.Replace('\','/')+'"'}),$utf)
}
Write-JavaArgs 'client' @('-cp',($deps -join ';'))
Write-JavaArgs 'compile' @('-cp',(($deps+$compile) -join ';'))
if ($Prepare) {Write-Host "Prepared libraries and argument files."; exit 0}
$version = (Get-Content -LiteralPath 'src\main\resources\fabric.mod.json' -Raw -Encoding UTF8 | ConvertFrom-Json).version
$output = "$dir\classes\"+[Guid]::NewGuid().ToString('N')
function Build-JavaSource([string]$Set, [string]$ToJar) {
    $outDir = "$output\$Set"
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null
    $sources = Get-ChildItem -LiteralPath "src\$Set\java" -Recurse -Filter '*.java' -File
    $argsList = @('-encoding','UTF-8','-proc:none','--release','25','-d',$outDir,'-classpath',((@("$output\main")+ $deps + $compile) -join ';')) + $sources.FullName
    Write-JavaArgs $Set $argsList
    & "$Jdk\bin\javac.exe" '-J-Duser.language=en' '-J-Dstderr.encoding=UTF-8' "@$dir\args\$Set"
    if ($LASTEXITCODE) { throw "$Set compilation failed" }
    if($ToJar) {
        if ($Set -eq 'main') {
            $nested = "$outDir\META-INF\jars"
            New-Item -ItemType Directory -Force -Path $nested | Out-Null
            foreach ($component in @('fabric-api-base','fabric-lifecycle-events-v1','fabric-screen-api-v1','fabric-key-mapping-api-v1')) {
                $jar = @($compile | Where-Object { [IO.Path]::GetFileName($_) -like "$component-*.jar" })
                if ($jar.Count -ne 1) {throw "Missing Fabric module: $component"}
                Copy-Item -LiteralPath $jar[0] -Destination "$nested\$component.jar"
            }
        }
        & "$Jdk\bin\jar.exe" --create --file $ToJar -C $outDir . -C "src\$Set\resources" .
        if ($LASTEXITCODE) { throw "$Set packaging failed" }
        Write-Host "Created $ToJar"
    }
}
$artifact = "$dir\libs\autostock-$version-mc26.3.jar"
Build-JavaSource 'main' $artifact
if ($Test) {
    Build-JavaSource 'test' ''
    Write-JavaArgs 'tests' @('-ea','-cp',((@("$output\test","$output\main","$PSScriptRoot\src\main\resources") + $deps + $compile) -join ';'),'com.yg.autostock.Check')
    Push-Location -LiteralPath $dir
    try {
        $testPath = (@("$output\test","$output\main","$PSScriptRoot\src\main\resources") + $deps + $compile) -join ';'
        & "$Jdk\bin\java.exe" '-Duser.language=en' '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -ea -cp $testPath com.yg.autostock.Check
        if($LASTEXITCODE) {throw "Tests failed"}
    } finally {Pop-Location}
}
if($Harness) {
    & "$Jdk\bin\javac.exe" -encoding UTF-8 --release 25 -d "$dir\runner" src\runner\IsolatedClient.java
    if($LASTEXITCODE) {throw "Runner compilation failed"}
    Build-JavaSource 'harness' "$dir\isolated\mods\autostock-check.jar"
    Copy-Item -LiteralPath $artifact -Destination "$dir\isolated\mods\autostock.jar" -Force
}
