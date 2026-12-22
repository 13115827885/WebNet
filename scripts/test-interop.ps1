param([int]$TwigPort,[string]$TestPassword)
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot\.."
try {
    & .\scripts\test-windows.ps1 -TwigPort $TwigPort -TestPassword $TestPassword
    $src='android\src\io\github\webnetapp'
    $tests='build\java-tests'
    & "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -d $tests "$src\DavClient.java" "$src\DavServer.java" "$src\MenuAim.java" tests\DavTests.java "$src\NoticeUse.java" "$src\AccessWindow.java" "$src\Viewport.java" tests\MobileTests.java "$src\RemoteWire.java" tests\WireTests.java
    if($LASTEXITCODE){throw 'Java compile failed'}
    & "$env:JAVA_HOME\bin\java.exe" -cp $tests io.github.webnetapp.MobileTests
    if($LASTEXITCODE){throw 'Mobile session or viewport tests failed'}
    & "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /utf8output /nowarn:0649 /codepage:65001 /platform:x64 /win32manifest:windows\WebNet.manifest /r:System.Web.Extensions.dll,System.Drawing.dll,System.Windows.Forms.dll /out:build\WireTests.exe windows\Network.cs windows\Mesh.cs windows\DesktopHost.cs windows\RemoteWire.cs tests\WireTests.cs
    if($LASTEXITCODE){throw 'Remote wire test compilation failed'}
    & .\build\WireTests.exe
    if($LASTEXITCODE){throw 'Remote protocol tests failed'}
    $options=@((Resolve-Path .\build\WindowsTests.exe).Path)
    if($TwigPort){$options+=@($TwigPort,$TestPassword)}
    & "$env:JAVA_HOME\bin\java.exe" -cp $tests io.github.webnetapp.DavTests @options
    if($LASTEXITCODE){throw 'Interoperability tests failed'}
} finally {Pop-Location}
