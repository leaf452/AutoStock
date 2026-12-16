param(
    [string]$Jdk='C:\Program Files\Java\jdk-25.0.5.0.2',
    [string]$Assets='D:\app\pcl2\.minecraft\assets',
    [string]$Suite='basic',
    [ValidateSet('isolated','minimal','compat')]
    [string]$Profile='isolated'
)
$ErrorActionPreference='Stop'
[Console]::OutputEncoding=[Text.UTF8Encoding]::new($false)
Set-Location -LiteralPath "$PSScriptRoot\build\$Profile"
if ($Profile -ne 'isolated') {
    foreach ($file in @('autostock.jar','autostock-check.jar')) {
        Copy-Item -LiteralPath "..\isolated\mods\$file" -Destination "mods\$file" -Force
    }
}
$cp=(Get-Content -LiteralPath '..\args\client' -Encoding UTF8)[1].Trim('"')
$main='IsolatedClient'
$cp="$cp;../runner"
$flags=@('-Xms512m','-Xmx3g','-XX:ActiveProcessorCount=6','-Dfile.encoding=UTF-8','-Dstdout.encoding=UTF-8','-Dstderr.encoding=UTF-8','-Duser.language=en','--enable-native-access=ALL-UNNAMED',"-Dautostock.check=$Suite",'-cp',$cp,$main)
$flags+=@('--username','StockCheck','--version','26.3','--gameDir','.','--assetsDir',$Assets,'--assetIndex','34','--accessToken','0','--uuid','00000000000000000000000000000001','--width','900','--height','600','--disableMultiplayer','--disableChat')
if (Test-Path -LiteralPath 'options.txt') {
    $opt=[IO.Path]::GetFullPath((Join-Path $PWD 'options.txt'))
    $enc=[Text.UTF8Encoding]::new($false)
    $opts=[IO.File]::ReadAllLines($opt,$enc) -replace '^renderDistance:.*','renderDistance:4' -replace '^simulationDistance:.*','simulationDistance:5' -replace '^maxFps:.*','maxFps:45' -replace '^pauseOnLostFocus:.*','pauseOnLostFocus:false' -replace '^onboardAccessibility:.*','onboardAccessibility:false'
    [IO.File]::WriteAllLines($opt,[string[]]$opts,$enc)
}
& "$Jdk\bin\java.exe" @flags
exit $LASTEXITCODE
