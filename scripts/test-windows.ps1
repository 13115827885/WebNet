param([int]$TwigPort, [string]$TestPassword)
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot\.."
try {
    New-Item -Type Directory build -Force | Out-Null
    $csc="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
    & $csc /nologo /utf8output /codepage:65001 /nowarn:0649 /r:System.Web.Extensions.dll /r:System.Xml.Linq.dll /platform:x64 /win32manifest:windows\WebNet.manifest /out:build\WindowsTests.exe windows\Mesh.cs windows\MenuAim.cs windows\Network.cs windows\Share.cs windows\Dav.cs tests\WindowsTests.cs
    if($LASTEXITCODE){throw 'Compilation failed'}
    if($TwigPort){ & .\build\WindowsTests.exe $TwigPort $TestPassword } else { & .\build\WindowsTests.exe }
    if($LASTEXITCODE){throw 'Windows tests failed'}
} finally { Pop-Location }
