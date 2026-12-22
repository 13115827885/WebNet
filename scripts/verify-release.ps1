param(
    [string]$PreviousVersion,
    [switch]$Official,
    [string]$BuildTools="$env:ANDROID_HOME\build-tools\36.0.0",
    [string]$Jdk=$env:JAVA_HOME
)
# Read package metadata, never install either package or touch a user's network state.
$ErrorActionPreference='Stop'
function Read-WebNetMsiTable($Database,[string]$Table) {
    $view=$Database.OpenView("SELECT * FROM $Table")
    try {
        [void]$view.Execute()
        while($record=$view.Fetch()){
            $count=$record.GetType().InvokeMember('FieldCount','GetProperty',$null,$record,$null)
            $fields=for($i=1;$i -le $count;$i++){ $record.StringData($i) }
            Write-Output -NoEnumerate $fields
        }
    } finally {[void]$view.Close()}
}
function Test-WebNetRelease([string]$Version) {
    $msi=(Resolve-Path -LiteralPath "dist\WebNet-$Version-windows-x64.msi").Path
    $apk=(Resolve-Path -LiteralPath "dist\WebNet-$Version-android.apk").Path
    $database=$installer.OpenDatabase($msi,0)
    $props=@{}
    foreach($r in Read-WebNetMsiTable $database 'Property'){$props[$r[0]]=$r[1]}
    if($props.ProductVersion -ne $Version -or $props.ProductName -ne 'WebNet' -or $props.ALLUSERS -or
       $props.UpgradeCode -ne '{669131FC-20FD-42F5-A42C-408815C5E98E}'){throw 'Windows package identity changed'}
    $upgrade=Read-WebNetMsiTable $database 'Upgrade' | Where-Object {$_[6] -eq 'WIX_UPGRADE_DETECTED'}
    if($upgrade[0] -ne $props.UpgradeCode -or $upgrade[1] -or $upgrade[2] -ne $Version -or ([int]$upgrade[4] -band 2)){
        throw 'Windows must replace earlier versions'
    }
    $destination=Read-WebNetMsiTable $database 'Directory' | Where-Object {$_[0] -eq 'INSTALLDIR'}
    $client=Read-WebNetMsiTable $database 'File' | Where-Object {$_[0] -eq 'Client'}
    if($destination[1] -ne 'LocalAppDataFolder' -or $destination[2] -ne 'WebNet' -or
       $client[2] -ne 'WebNet.exe' -or $client[4] -ne "$Version.0"){throw 'Windows install path or binary version mismatch'}
    $shortcuts=@(Read-WebNetMsiTable $database 'Shortcut')
    if($shortcuts.Count -ne 2 -or ($shortcuts | Where-Object {$_[1] -notin 'DesktopFolder','ProgramMenuFolder'})){
        throw 'Unexpected shortcuts. Startup must be opt-in.'
    }
    if([version]$Version -ge [version]'2.1.0'){
        $sequence=@{}
        foreach($r in Read-WebNetMsiTable $database 'InstallExecuteSequence'){$sequence[$r[0]]=$r}
        $cleanup=$sequence['SetWebNetStartupCleanup']
        $link=Read-WebNetMsiTable $database 'RemoveFile' | Where-Object {$_[0] -eq 'RemoveStartupLink'}
        if($cleanup[1] -ne 'REMOVE~="ALL" AND NOT UPGRADINGPRODUCTCODE' -or
           [int]$cleanup[2] -ge [int]$sequence['RemoveFiles'][2] -or $link[3] -ne 'WebNetStartupCleanup' -or $link[4] -ne '2'){
            throw 'Windows startup preference would not survive upgrade'
        }
    }
    $badging=& "$BuildTools\aapt2.exe" dump badging $apk
    if($LASTEXITCODE -or $badging[0] -notmatch "^package: name='io[.]github[.]webnetapp' versionCode='(\d+)' versionName='([^']+)'"){
        throw 'Android package ID changed'
    }
    $code=[int]$Matches[1]
    if($Matches[2] -ne $Version){throw 'Android version mismatch'}
    $abi=$badging | Where-Object {$_ -like 'native-code:*'}
    foreach($arch in 'arm64-v8a','armeabi-v7a','x86_64'){if($abi -notlike "*'$arch'*"){throw "Missing Android ABI $arch"}}
    if([version]$Version -ge [version]'2.2.0'){
        $manifestText=(& "$BuildTools\aapt2.exe" dump xmltree --file AndroidManifest.xml $apk) -join [Environment]::NewLine
        if($LASTEXITCODE -or $manifestText -match 'webnetapp[.](lab|preview)'){throw 'Unexpected Android manifest'}
        $services=$manifestText -split 'E: service ' | ForEach-Object {($_ -split '\r?\n\s+E: ')[0]}
        foreach($service in 'AccessService','ShareService','ScreenService'){
            $block=@($services | Where-Object {$_.Contains('.'+$service+'"')})
            $type=if($service -eq 'ScreenService'){'20'}else{'10'}
            if($block.Length -ne 1 -or $block[0] -notmatch 'stopWithTask\([^)]+\)=false' -or
               $block[0] -notmatch 'exported\([^)]+\)=false' -or
               $block[0] -notmatch "foregroundServiceType\([^)]+\)=0x0*$type\b"){
                throw "Incorrect Android service type, visibility or lifetime for $service"
            }
        }
        Write-Output "PASS  $Version private access, sharing and screen foreground services" | Out-Host
    }
    $signature=& "$Jdk\bin\java.exe" --enable-native-access=ALL-UNNAMED -jar "$BuildTools\lib\apksigner.jar" verify --verbose --print-certs $apk
    if($LASTEXITCODE -or !($signature -match 'Verified using v2 scheme .*true') -or !($signature -match 'Verified using v3 scheme .*true')){
        throw 'Release APK signature verification failed'
    }
    $cert=@($signature | Where-Object {$_ -like 'Signer * certificate SHA-256 digest: *'})
    if($cert.Count -ne 1){throw 'Expected one APK signing certificate'}
    $digest=($cert[0] -split ': ')[-1]
    if($Official -and $digest -ne '7598ce0d6166bd3640f66f80106b96baeb0fde590b9a38ff3b9e19fa718fe837'){
        throw 'Not signed by the WebNet release certificate'
    }
    [pscustomobject]@{Product=$props.ProductCode;Code=$code;Certificate=$digest}
}
Push-Location "$PSScriptRoot\.."
try {
    $installer=New-Object -ComObject WindowsInstaller.Installer
    $manifest=[xml](Get-Content -Raw android\AndroidManifest.xml)
    $version=$manifest.manifest.versionName
    if($version -notmatch '^\d+[.]\d+[.]\d+$'){throw 'Invalid release version'}
    $now=Test-WebNetRelease $version
    if($now.Code -ne [int]$manifest.manifest.versionCode){throw 'Android version code mismatch'}
    if($PreviousVersion) {
        if($PreviousVersion -notmatch '^\d+[.]\d+[.]\d+$' -or [version]$PreviousVersion -ge [version]$version){throw 'Invalid previous release'}
        $old=Test-WebNetRelease $PreviousVersion
        if($now.Product -eq $old.Product -or $now.Code -le $old.Code -or $now.Certificate -ne $old.Certificate){
            throw 'Cannot install as an in-place update'
        }
        Write-Output "PASS  $PreviousVersion -> $version retains the Windows upgrade family and Android signing certificate"
    }
    Write-Output "PASS  WebNet $version MSI and signed Android APK metadata"
} finally {Pop-Location}
