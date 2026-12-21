param([int]$TwigPort,[string]$TestPassword)
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot\.."
try {
    & .\scripts\test-windows.ps1 -TwigPort $TwigPort -TestPassword $TestPassword
    $src='android\src\io\github\webnetapp'
    $tests='build\java-tests'
    & "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -d $tests "$src\DavClient.java" "$src\DavServer.java" "$src\MenuAim.java" tests\DavTests.java
    if($LASTEXITCODE){throw 'Java compile failed'}
    $options=@((Resolve-Path .\build\WindowsTests.exe).Path)
    if($TwigPort){$options+=@($TwigPort,$TestPassword)}
    & "$env:JAVA_HOME\bin\java.exe" -cp $tests io.github.webnetapp.DavTests @options
    if($LASTEXITCODE){throw 'Interoperability tests failed'}
} finally {Pop-Location}
