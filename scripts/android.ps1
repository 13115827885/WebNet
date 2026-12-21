param(
    [string]$Jdk=$env:JAVA_HOME,
    [string]$BuildTools="$env:ANDROID_HOME\build-tools\36.0.0",
    [string]$Platform="$env:ANDROID_HOME\platforms\android-36",
    [string]$SigningDir="$env:LOCALAPPDATA\WebNetSigning",
    [switch]$ReuseCore,
    [switch]$NewKey
)
# PowerShell 7, JDK 17+, Android 36. Private material stays outside the checkout.
$ErrorActionPreference='Stop'
function Confirm-Exit([string]$step){if($LASTEXITCODE){throw "$step failed (exit $LASTEXITCODE)"}}
Push-Location "$PSScriptRoot\.."
try {
    if(!$ReuseCore){ & .\scripts\network.ps1 android }
    $bt=(Resolve-Path -LiteralPath $BuildTools).Path
    $framework=(Resolve-Path -LiteralPath "$Platform\android.jar").Path
    $java="$Jdk\bin\java.exe"
    $output='dist\WebNet-2.1.0-android.apk'
    $store=Join-Path $SigningDir 'webnet-release.p12'
    $vault=Join-Path $SigningDir 'password.dpapi'
    if($NewKey) {
        if((Test-Path $store) -or (Test-Path $vault)){throw 'A key already exists. Omit -NewKey to keep signing updates with it.'}
        New-Item -ItemType Directory -Force -Path $SigningDir | Out-Null
        $password=[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(36))
        ConvertFrom-SecureString (ConvertTo-SecureString $password -AsPlainText -Force) | Set-Content -NoNewline $vault
        $env:WEBNET_STOREPASS=$password
        & "$Jdk\bin\keytool.exe" -genkeypair -alias webnet -storetype PKCS12 -keystore $store -storepass:env WEBNET_STOREPASS -keyalg RSA -keysize 3072 -validity 10950 -dname 'CN=WebNet Android Release'
        Confirm-Exit 'keytool'
    }
    if(!(Test-Path $store)){throw 'Missing release key. Use -NewKey only for your first build.'}
    if(!$env:WEBNET_STOREPASS){
        $secure=ConvertTo-SecureString (Get-Content -Raw $vault)
        $env:WEBNET_STOREPASS=[Net.NetworkCredential]::new('', $secure).Password
    }
    $work=Join-Path 'build' ('apk-'+[Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Force "$work\gen","$work\classes","$work\dex",dist | Out-Null
    New-Item -ItemType Directory -Force "$work\assets" | Out-Null
    Copy-Item 'build\third-party-android.txt' "$work\assets\THIRD_PARTY.txt"
    Copy-Item LICENSE "$work\assets\LICENSE.txt"
    & "$bt\aapt2.exe" compile --dir android\res -o "$work\res.zip"
    Confirm-Exit 'aapt2 compile'
    & "$bt\aapt2.exe" link -I $framework -A "$work\assets" --manifest android\AndroidManifest.xml --java "$work\gen" -o "$work\base.apk" "$work\res.zip"
    Confirm-Exit 'aapt2 link'
    $sources=(Get-ChildItem -Recurse -Path 'android\src',"$work\gen" -Filter '*.java').FullName
    & "$Jdk\bin\javac.exe" '-J-Duser.language=en' -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath "$bt\core-lambda-stubs.jar;$framework" -d "$work\classes" @sources
    Confirm-Exit 'javac'
    $classes="$work\compiled.jar"
    [IO.Compression.ZipFile]::CreateFromDirectory((Resolve-Path "$work\classes").Path,[IO.Path]::GetFullPath((Join-Path $PWD $classes)))
    & $java -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib $framework --output "$work\dex" $classes
    Confirm-Exit 'D8'
    $zip=[IO.Compression.ZipFile]::Open((Resolve-Path "$work\base.apk"),[IO.Compression.ZipArchiveMode]::Update)
    try {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,(Resolve-Path "$work\dex\classes.dex"),'classes.dex') | Out-Null
        foreach($abi in 'arm64-v8a','armeabi-v7a','x86_64'){
            $library=(Resolve-Path "build\lib\$abi\libwebnet.so").Path
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$library,"lib/$abi/libwebnet.so",[IO.Compression.CompressionLevel]::Optimal) | Out-Null
        }
    } finally {$zip.Dispose()}
    & "$bt\zipalign.exe" -f 4 "$work\base.apk" "$work\aligned.apk"
    Confirm-Exit 'zipalign'
    & $java --enable-native-access=ALL-UNNAMED -jar "$bt\lib\apksigner.jar" sign --ks $store --ks-key-alias webnet --ks-pass env:WEBNET_STOREPASS --v4-signing-enabled false --out $output "$work\aligned.apk"
    Confirm-Exit 'sign'
    & $java --enable-native-access=ALL-UNNAMED -jar "$bt\lib\apksigner.jar" verify --verbose --print-certs $output
    Confirm-Exit 'verify'
    & "$bt\zipalign.exe" -c 4 $output
    Confirm-Exit 'zipalign check'
} finally {
    $env:WEBNET_STOREPASS=$null
    Pop-Location
}
