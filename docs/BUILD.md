# 在 Windows 上构建

使用 PowerShell 7，在仓库根目录执行以下命令。源码为 UTF-8。无需把第三方应用放进工作区，测试用例默认只访问本机回环地址。

## Windows x64

需要 Windows 10 或 11、.NET Framework 4.8 和 WiX Toolset 3.14.1。构建使用系统的 64 位 C# 编译器和 WPF。若已有 WiX，将 `WIX_BIN` 指向包含 `candle.exe`、`light.exe` 的目录。也可以在本地解包构建时使用的工具。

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

生成 `build/WebNet.exe`、`dist/WebNet-1.0.0-windows-x64.msi` 和 `build/screen-*.png`。单独编译程序可使用 `-SkipMsi`。渲染测试使用虚构设备数据，不连接用户的 Tailscale 网络。

## Android

使用 JDK 17 或更高版本、Android SDK Platform 36 和 Build Tools 36.0.0。设置 `JAVA_HOME` 与 `ANDROID_HOME`。脚本使用 AAPT2、javac、D8、zipalign 和 apksigner，不需要 Gradle。Android 端没有原生架构依赖。

```powershell
# 仅在创建自己的全新签名身份时运行一次
./scripts/android.ps1 -NewKey
# 后续版本重复使用原签名密钥
./scripts/android.ps1
```

可传入 `-Jdk`、`-Platform`、`-BuildTools`、`-SigningDir` 指定目录。输出为 `dist/WebNet-1.0.0-android.apk`。脚本会校验签名和 APK 对齐。

- 默认签名目录为 `%LOCALAPPDATA%\WebNetSigning`。脚本会创建独立的 PKCS#12 密钥和当前 Windows 用户的 DPAPI 加密密码文件。这些文件不得上传到 Git、Release 或问题报告。
- 保存受保护的离线备份。只有复制 DPAPI 文件到另一台电脑，通常无法恢复密码。更换电脑前需由原 Windows 用户完成安全迁移。若使用已有密钥，请将别名为 `webnet` 的 `webnet-release.p12` 存放于指定目录，并在构建环境中提供 `WEBNET_STOREPASS`。
- 新密钥构建的 APK 不能覆盖安装原发布版本。后续版本要使用同一密钥并递增 Android 版本号，同时更新 Windows MSI 和程序的版本。

## 测试

```powershell
./scripts/test-windows.ps1
./scripts/test-interop.ps1
# 可选，读取本机 Tailscale 的状态，要求已连接
./build/WindowsTests.exe network
```

`test-interop.ps1` 会编译生产代码中的两个 WebDAV 实现，在本机完成 C# 与 Java 的双向测试。如果要测试官方 Twig，请在临时模拟器中创建一次性测试目录，配置只读共享，账号 `webnet`，使用一次性测试密码。不要使用真实的共享密码。目录内容如下。

```text
hello.txt                    (内容 WebNet-test)
文档 + 100%/
    文件 #1.txt              (内容 Twig)
```

```powershell
adb -s <emulator-id> forward tcp:38761 tcp:8080
./scripts/test-interop.ps1 -TwigPort 38761 -TestPassword '<one-time-test-password>'
adb -s <emulator-id> forward --remove tcp:38761
```

测试完毕请在 Twig 中停止共享。构建输出、工具和密钥不会提交到仓库。
