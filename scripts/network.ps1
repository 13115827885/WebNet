param(
    [Parameter(Mandatory)][ValidateSet('windows','android')][string]$Platform,
    [string]$LlvmBin=$env:LLVM_MINGW_BIN,
    [string]$Ndk=$env:ANDROID_NDK_HOME,
    [string[]]$Abis=@('arm64-v8a','armeabi-v7a','x86_64')
)
# Windows build host. Go 1.27.5, llvm-mingw (UCRT) and/or Android NDK r28c.
$ErrorActionPreference='Stop'
$before=@{}
foreach($name in 'GOOS','GOARCH','GOARM','CGO_ENABLED','CC','CXX','Path'){ $before[$name]=[Environment]::GetEnvironmentVariable($name) }
Push-Location "$PSScriptRoot\..\network"
try {
    $build=[IO.Path]::GetFullPath((Join-Path $PWD '..\build'))
    New-Item -ItemType Directory -Force $build | Out-Null
    $env:CGO_ENABLED=1
    $env:GOOS=$Platform
    # A shared library built with -buildvcs=false has no main VCS revision.
    # Identify the actual pinned upstream module and the embedding application.
    $tsVersion=& go list -mod=readonly -m -f '{{.Version}}' tailscale.com
    if($LASTEXITCODE -or $tsVersion -notmatch '^v(\d+\.\d+\.\d+)$'){throw 'Unexpected tsnet module version'}
    $stamp=$Matches[1]+'-webnet'
    $ldflags="-s -w -X tailscale.com/version.longStamp=$stamp -X tailscale.com/version.shortStamp=$stamp"
    $modules=@{}
    function Find-Licenses {
        $list=& go list -mod=readonly -tags ts_omit_logtail -deps -f '{{if and .Module (not .Module.Main)}}{{.Module.Path}} {{.Module.Version}}|{{.Module.Dir}}{{end}}' .
        if($LASTEXITCODE){throw 'Could not enumerate network dependencies'}
        foreach($item in $list){
            if($item){$id,$dir=$item.Split('|');$modules[$id]=$dir}
        }
    }
    if($Platform -eq 'windows'){
        if(!$LlvmBin){ throw 'Set LLVM_MINGW_BIN to the llvm-mingw bin directory.' }
        $env:Path="$LlvmBin;"+$env:Path
        $env:GOARCH='amd64'
        $env:CC='x86_64-w64-mingw32-clang.exe'
        $env:CXX='x86_64-w64-mingw32-clang++.exe'
        Find-Licenses
        & go build -mod=readonly -trimpath -buildvcs=false -tags ts_omit_logtail -buildmode=c-shared -ldflags $ldflags -o "$build\webnetcore.dll" .
        if($LASTEXITCODE){throw 'Could not build Windows core'}
    } else {
        if(!$Ndk){ throw 'Set ANDROID_NDK_HOME to Android NDK r28c.' }
        $bin="$Ndk\toolchains\llvm\prebuilt\windows-x86_64\bin"
        $env:Path="$bin;"+$env:Path
        foreach($abi in $Abis){
            switch($abi){
                'arm64-v8a' {$env:GOARCH='arm64';$target='aarch64-linux-android26'}
                'armeabi-v7a' {$env:GOARCH='arm';$env:GOARM='7';$target='armv7a-linux-androideabi26'}
                'x86_64' {$env:GOARCH='amd64';$target='x86_64-linux-android26'}
                default {throw "Unsupported ABI $abi"}
            }
            Write-Host "Building $abi"
            $env:CC="clang.exe --target=$target"
            $env:CXX="clang++.exe --target=$target"
            New-Item -ItemType Directory -Force "$build\lib\$abi" | Out-Null
            Find-Licenses
            & go build -mod=readonly -trimpath -buildvcs=false -tags ts_omit_logtail -buildmode=c-shared -ldflags "$ldflags -extldflags=-Wl,-z,max-page-size=16384" -o "$build\lib\$abi\libwebnet.so" .
            if($LASTEXITCODE){throw "Could not build Android core $abi"}
        }
    }
    $modules['Go runtime and standard library']=(& go env GOROOT)
    $licenses=New-Object Text.StringBuilder
    foreach($id in ($modules.Keys|Sort-Object)){
        $files=Get-ChildItem -LiteralPath $modules[$id] -File | Where-Object Name -Match '^(LICEN[SC]E|COPYING|NOTICE|COPYRIGHT)(\..*|$)'
        if(!$files){throw "Missing license for $id"}
        foreach($f in $files) {
            [void]$licenses.AppendLine("----- $id / $($f.Name) -----")
            [void]$licenses.AppendLine([IO.File]::ReadAllText($f.FullName))
        }
    }
    [IO.File]::WriteAllText("$build\third-party-$Platform.txt",$licenses.ToString())
} finally {
    foreach($x in $before.GetEnumerator()){[Environment]::SetEnvironmentVariable($x.Key,$x.Value)}
    Pop-Location
}
