# 第三方项目与设计参考

WebNet 自有代码使用 [MIT 许可证](../LICENSE)。第三方依赖遵循各自的许可条款。

| 项目 | 用途 |
| --- | --- |
| [Tailscale Go 模块](https://github.com/tailscale/tailscale) | 使用 [tsnet](https://pkg.go.dev/tailscale.com/tsnet) 创建应用内网络节点，版本固定在 [go.mod](../network/go.mod)。模块主体采用 [BSD 三条款](https://github.com/tailscale/tailscale/blob/main/LICENSE)。官方协调服务仍由 Tailscale 提供。 |
| [Go](https://go.dev/LICENSE) 及运行依赖 | 由 Go 编译器构建 Windows DLL 与 Android 共享库。构建脚本按实际平台收集所链接模块的许可证和声明，安装包中附带 THIRD_PARTY.txt。 |
| [Twig](https://github.com/dev2ex/twig) | 使用标准 WebDAV 兼容现有共享，提供端口和账号预设。无需下载 Twig 即可使用 WebNet 自身的文件服务。 |
| [RustDesk](https://github.com/rustdesk/rustdesk) | 远程桌面功能参考。2.x 自行实现画面传输、请求授权、指针和手势交互，不含 RustDesk 代码、图标或安装程序，不支持其 ID 或线路协议。 |

网络节点运行于用户空间，第三方客户端与 WebNet 是独立产品。详见 [Tailscale 的开源说明](https://tailscale.com/opensource)。Android 录屏使用系统 [MediaProjection](https://developer.android.com/media/grow/media-projection)，手势使用 [AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)。手机端无读取窗口内容的授权。

界面参考 [Tailscale Windows 设备列表和详情页](https://tailscale.com/blog/windows-gui-features-1106)、[Tailscale Android 设计](https://tailscale.com/blog/android) 和 [Windows 11 控件几何规范](https://learn.microsoft.com/en-us/windows/apps/design/signature-experiences/geometry)。WebNet 自行绘制应用标识，并实现指针预测逻辑。
