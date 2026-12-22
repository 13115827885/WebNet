# 从源码构建 WebNet 2.2

在 Windows x64 上使用 PowerShell 7，工作目录为仓库根目录。所有程序源码以 UTF-8 保存。

## 工具

| 目标 | 需要的工具 |
| --- | --- |
| 共用核心 | [Go 1.27.5](https://go.dev/dl/) 和网络依赖下载权限。版本与校验值固定在 `network/go.mod` 和 `network/go.sum`。 |
| Windows | .NET Framework 4.8、[llvm-mingw](https://github.com/mstorsjo/llvm-mingw/releases) 的 UCRT x86_64 工具链、WiX 3.14.1。 |
| Android | JDK 17 或更高版本、Android SDK Platform 36、Build Tools 36.0.0、[NDK r28c](https://developer.android.com/ndk/downloads/older_releases)。 |

将 Go 加入 PATH。设置 `LLVM_MINGW_BIN`、`WIX_BIN` 指向相应的可执行文件目录，设置 `JAVA_HOME`、`ANDROID_HOME` 和 `ANDROID_NDK_HOME` 指向各自安装目录。

```powershell
go version
Push-Location network
go mod download
go mod verify
Pop-Location
```

## Windows x64

可以使用已有 WiX 安装，或把构建工具解压到本地。

```powershell
New-Item -ItemType Directory -Force tools | Out-Null
$url = 'https://api.nuget.org/v3-flatcontainer/wixsharp.wix.bin/3.14.1/wixsharp.wix.bin.3.14.1.nupkg'
Invoke-WebRequest -Uri $url -OutFile tools/wix.zip
$sha = 'E1864FCA96756322EAA1D8AC64BB9EC2CA83ADCD25B2DA08126CAB8AD9C681F2'
if ((Get-FileHash tools/wix.zip).Hash -ne $sha) { throw 'WiX archive mismatch' }
Expand-Archive tools/wix.zip tools/wix -Force
$env:WIX_BIN = (Resolve-Path tools/wix/tools/bin).Path
./scripts/windows.ps1 -Render
```

输出 `dist/WebNet-2.2.0-windows-x64.msi`。使用 `-SkipMsi` 可只构建程序与网络库。调试运行时，`build/WebNet.exe` 和 `build/webnetcore.dll` 需要位于同一目录。必须保留应用程序清单中的 Windows 版本声明。

## 安卓通用 APK

```powershell
# 仅首次创建自己的签名身份时运行
./scripts/android.ps1 -NewKey

# 后续使用同一签名身份
./scripts/android.ps1
```

输出 `dist/WebNet-2.2.0-android.apk`。构建使用 AAPT2、javac、D8、zipalign 和 apksigner。网络库通过 JNI 加载，包含 arm64-v8a、armeabi-v7a、x86_64。每个原生库都按 16 KiB 段对齐。脚本检查签名和 ZIP 对齐。

- 默认签名目录是当前用户的 `%LOCALAPPDATA%\WebNetSigning`。请保管好私钥、DPAPI 加密密码文件以及受保护的离线备份，切勿上传到 Git 或发布页。
- 可以通过 `-SigningDir` 指向现有签名目录。密钥库文件名为 `webnet-release.p12`，别名为 `webnet`。现有密钥可在受保护的构建环境中提供 `WEBNET_STOREPASS`。
- 自行生成的密钥无法直接升级本仓库发布的 APK。更新时要保持原签名并提高 Android 版本号。

两端脚本都会调用 `scripts/network.ps1`，使用 `ts_omit_logtail` 构建内置网络库并收集第三方许可证。只有确认本地原生库与源码一致时才使用 `-ReuseCore`。正式构建请省略该选项。

## 覆盖升级

- Windows 的 MSI 使用固定 `UpgradeCode`，每次发版更新产品版本，保留当前用户安装位置和 `%LOCALAPPDATA%\WebNetData\network`。网络状态和自启动选择都与版本号分开。卸载清理启动快捷方式时跳过由升级触发的卸载。
- 安卓保持包名 `io.github.webnetapp`、签名身份和 `getNoBackupFilesDir()/network` 路径不变，并递增 `versionCode`。开机接收器默认禁用。安卓 11 及以上通过[同步保存组件状态](https://developer.android.com/reference/android/content/pm/PackageManager#SYNCHRONOUS)避免刚切换就重启时恢复旧值，保存任务在后台线程执行。
- `./scripts/verify-release.ps1` 只读检查生成的 MSI 表、版本号、APK 包名、架构和签名，也核验接入、文件和屏幕服务的导出设置、前台服务类型及任务移除行为。`dist` 中有旧版两份文件时加 `-PreviousVersion 2.1.0` 可对比前后版本。官方发行构建加 `-Official` 额外校验证书指纹。自行签名构建请省略 `-Official`。

## 验证

```powershell
./scripts/verify-release.ps1
./scripts/test-interop.ps1
$env:Path = "$env:LLVM_MINGW_BIN;$env:Path"
$env:CC = 'x86_64-w64-mingw32-clang.exe'
$env:CGO_ENABLED = '1'
Push-Location network
go vet -tags ts_omit_logtail ./...
go test -tags ts_omit_logtail -v ./...
go test -race '-gcflags=tailscale.com/ipn/desktop=-d=checkptr=0' -tags ts_omit_logtail ./...
Pop-Location
```

最后一条命令只对 Tailscale 的 Windows 桌面会话回调包关闭运行时指针检查。该包在 Windows 消息回调中把系统传入的整数还原成指针，默认的竞态测试会在此处终止。WebNet 自身的指针检查、竞态检测和正式编译参数不受影响。

Windows 的 `-Render` 测试在临时目录验证自启动快捷方式，检查首次显示为最小化、未抢占焦点、再次设置时不重复创建，同时检查手机连接、离线状态、文件访问提示与 Twig 配置切换，渲染全部五个页面。不会把测试程序添加到系统启动项。

移动端测试覆盖全屏和横竖屏的坐标映射、缩放中心与边界、提前授权的倒计时、取消、并发使用与设备身份变化。文件测试分别验证访问码、仅凭设备连接、目录权限失效和只读限制。网络测试建立三个隔离的 tsnet 节点，验证第三台设备无法使用同一请求头访问指定电脑的共享。

测试节点使用临时目录、本机测试协调服务和临时中继，不会读取真实登录状态。互操作测试使用临时目录与合成画面，不采集实际桌面，也不触发系统鼠标操作。
