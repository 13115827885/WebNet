# WebNet

在 Windows 和 Android 之间连接设备、发起远程桌面、浏览和下载共享文件。界面使用中文，文件服务默认关闭。

[下载 Windows x64 安装包](https://github.com/13115827885/WebNet/releases/download/v1.0.0/WebNet-1.0.0-windows-x64.msi) · [下载 Android 安装包](https://github.com/13115827885/WebNet/releases/download/v1.0.0/WebNet-1.0.0-android.apk) · [校验文件](https://github.com/13115827885/WebNet/releases/download/v1.0.0/SHA256SUMS.txt) · [全部版本](https://github.com/13115827885/WebNet/releases)

![WebNet Windows 设备概览，使用演示设备](docs/images/windows.png)

## 安装

| 组件 | Windows | Android | 用途 |
| --- | --- | --- | --- |
| WebNet | Windows 10 / 11 x64，.NET Framework 4.8 | Android 8.0 及以上 | 统一操作界面，内置双向只读文件共享 |
| Tailscale | [官方客户端](https://tailscale.com/download/windows) | [官方客户端](https://tailscale.com/download/android) | 组网和通过组网地址访问设备 |
| RustDesk | [官方下载](https://github.com/rustdesk/rustdesk/releases/latest) | [官方下载](https://github.com/rustdesk/rustdesk/releases/latest) | 两端需要远程桌面时安装 |
| Twig | 直接用 WebNet 访问 | [官方 APK](https://github.com/dev2ex/twig/releases/latest) | 可选，兼容已有的 WebDAV 共享 |

Windows MSI 为当前用户安装，会创建桌面和开始菜单快捷方式。此版 MSI 未做 Authenticode 签名。Android APK 已使用 WebNet 独立发布密钥签名。请从本仓库下载并核对校验值。WebNet 不捆绑或改签上述第三方应用。

## 第一次使用

1. 两端登录同一个 Tailscale 网络。若设备由管理员管理，请确认两端可按访问策略互通。
2. Windows 在左侧搜索名称或 IP 并选择对方。Android 从 Tailscale 复制对方的 IPv4，粘贴到「目标设备」。最近使用的地址可在「选择设备」中再次选取或清空。
3. 选择下面的操作。文件访问与远程桌面各自需要授权，不共用密码。

### 手机看电脑文件

在电脑 WebNet 选中手机，打开「本机共享」，选择一个普通本地子目录，确认「开启只读共享」。在手机「文件」中填入电脑的 Tailscale IPv4、账号 `webnet`、端口 `8787` 和电脑显示的本次访问码。点文件夹进入，点文件即可预览支持的图片或另存。

### 电脑看手机文件

在手机「共享」填写电脑的 Tailscale IPv4。通过系统选择器选择一个子目录，例如 `DCIM/Camera`，确认「开启只读共享」。在电脑选择这台手机，打开「远程文件」，输入访问码并连接。双击进入目录或预览图片，选中文件后点「保存到电脑」。

**已有 Twig 共享时**，在 Twig 中进入要分享的目录，轻点 WiFi 共享，选择指定目录、只读、账号和独立强密码。在 WebNet 选择「填入 Twig 配置」或「切换 Twig」，按 Twig 的实际设置修改账号和端口。预填的 `photo` 和 `8080` 只是示例。Twig 也可能监听普通局域网，请在可信网络中使用，并在 Twig 内停止共享。

### 远程桌面

- 两端安装官方 RustDesk。Windows 端使用标准安装路径。被控端在 RustDesk 开启「直接 IP 访问」，默认 TCP 端口为 `21118`。Android 被控端还要启动屏幕共享，通过系统授权。需要操作手机时，由机主另行决定是否允许输入控制。
- 在 WebNet 选择设备或填写对方的 Tailscale IPv4，留空 RustDesk ID 然后点「连接桌面」。等对方接受，或在官方客户端完成身份验证。只对自己管理或获准访问的设备操作。
- 也可填入数字 ID。这会使用 RustDesk 自身的连接方式，可能经其协调或中继服务。WebNet 不接收 RustDesk 密码。

## 界面与菜单

桌面使用可搜索的设备列表、状态点和详情页。点击右上角「…」打开更多操作。斜向移动到子菜单时，指针轨迹在三角形内会短暂保留当前组，避免误触相邻项。反向移动、离开三角形或达到 330 毫秒时结束保护。[Windows 级联菜单示例](docs/images/windows-menu.png)。Windows 支持方向键和 Esc。Android 支持触屏点按及鼠标悬停。

<img src="docs/images/android.png" width="30%" alt="安卓设备页"> <img src="docs/images/android-files.png" width="30%" alt="安卓文件页"> <img src="docs/images/android-menu.png" width="30%" alt="安卓级联菜单">

界面截图来自演示设备和隔离的测试网络，地址仅作示例。

## 范围与安全

- WebNet 只提供读取、预览和下载。两个方向都可共享，均需共享方手动开启。没有上传、删除、覆盖、开机自启、无人值守控制或公网端口转发。
- 共享端仅监听本机组网 IPv4 的 TCP `8787`，限制单个对方 IP，并生成 12 位随机访问码。停止时关闭现有连接。不要把访问码发布到聊天群或问题报告。Windows 另核对 Tailscale 返回的节点 ID。Android 依赖系统 VPN 路由、组网特征和填写的对方 IP，请在官方客户端核对身份。
- 文件协议是受限的 HTTP WebDAV 和 Basic 认证。加密依赖 Tailscale 隧道，WebDAV 层没有另行启用 TLS。请勿把端口映射到公网。Windows 防火墙如需放行，请仅允许目标设备访问所需端口。
- WebNet 不保存访问密码。Android 在本机保存最近使用的最多 6 个目标 IP，不需要全盘读写权限。WebNet 停止共享不会停止 Twig、RustDesk 或 Tailscale。
- 仅支持普通 Tailscale IPv4，暂不支持纯 IPv6 或自定义地址段。目录建议少于 10,000 项，XML 上限约 8 MiB，图片预览上限 16 MiB。Windows 会过滤不可用的文件名、隐藏项、系统项和重解析点，Android 共享会跳过以点开头的条目。

## 更多说明

[构建和测试](docs/BUILD.md) · [故障排查和验证范围](docs/TESTING.md) · [第三方项目](docs/THIRD_PARTY.md)

## 许可证

WebNet 的原创代码采用 [MIT 许可证](LICENSE)，版权归 13115827885 所有。使用、修改或分发时请保留版权声明和许可文本。RustDesk、Twig 和 Tailscale 由各自的许可证或服务条款约束。
