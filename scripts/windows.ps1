param([string]$WixBin=$env:WIX_BIN,[switch]$Render,[switch]$SkipMsi,[switch]$ReuseCore)
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot\.."
try {
    New-Item -Type Directory build,dist -Force | Out-Null
    if(!$ReuseCore){ & .\scripts\network.ps1 windows }
    $root="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319"
    $common=@('/nologo','/codepage:65001','/nowarn:0649','/optimize+','/platform:x64','/win32manifest:windows\WebNet.manifest',
        "/lib:$root\WPF",'/r:PresentationFramework.dll,WindowsBase.dll,PresentationCore.dll,System.Xaml.dll',
        '/r:System.Web.Extensions.dll,System.Windows.Forms.dll,System.Xml.Linq.dll,System.Drawing.dll',
        '/resource:windows\Main.xaml,Main.xaml','/resource:LICENSE,LICENSE.txt')
    if($Render){
        & "$root\csc.exe" @common /utf8output /target:exe /out:build\Render.exe /main:Render tests\Render.cs windows\*.cs
        if($LASTEXITCODE){throw 'UI test build failed'}
        & .\build\Render.exe
        if($LASTEXITCODE){throw 'UI test failed'}
    }
    & .\scripts\icon.ps1
    & "$root\csc.exe" @common /utf8output /target:winexe /win32icon:build\WebNet.ico /out:build\WebNet.exe windows\*.cs
    if($LASTEXITCODE){throw 'Windows build failed'}
    if(!$SkipMsi) {
        if(!$WixBin) {throw 'Set WIX_BIN to the folder containing WiX 3 candle.exe and light.exe.'}
        & "$WixBin\candle.exe" -nologo -arch x64 -out build\WebNet.wixobj windows\Installer.wxs
        if($LASTEXITCODE){throw 'WiX compile failed'}
        & "$WixBin\light.exe" -nologo -sval -out dist\WebNet-2.0.0-windows-x64.msi -spdb build\WebNet.wixobj
        if($LASTEXITCODE){throw 'MSI build failed'}
    }
} finally { Pop-Location }
