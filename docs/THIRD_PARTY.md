# 第三方项目与界面参考

WebNet 独立编写。运行时调用已安装的程序或使用标准 WebDAV 通信。发布包不包含这些项目的源代码、商标图像、私钥、用户配置或安装包。各项目由其各自维护者提供和支持。

| 项目 | 公开代码与许可 | 交互方式 |
| --- | --- | --- |
| [RustDesk](https://github.com/rustdesk/rustdesk) | AGPL-3.0 | Windows 客户端参数 `--connect`，Android 官方包的 `rustdesk://connection/new/` 链接 |
| [Twig](https://github.com/dev2ex/twig) | GPL-3.0 | 打开 Android 文件管理器，兼容其 WiFi 共享的 WebDAV 根目录 |
| [Tailscale 网络核心](https://github.com/tailscale/tailscale) | BSD-3-Clause | Windows 查询命令行状态、请求连接并启动官方界面 |
| [Tailscale Android](https://github.com/tailscale/tailscale-android) | BSD-3-Clause | 官方连接 Intent 和系统提供的 VPN 信息 |

Tailscale 的 Windows 图形客户端和官方协调服务有独立的授权范围。详见 [Tailscale 的开源说明](https://tailscale.com/opensource)。

交互参考 [Tailscale Windows 的设备列表和详情页](https://tailscale.com/blog/windows-gui-features-1106)、[Tailscale Android 设计](https://tailscale.com/blog/android) 以及 [Windows 11 控件几何规范](https://learn.microsoft.com/en-us/windows/apps/design/signature-experiences/geometry)。图标、布局和指针预测逻辑均由 WebNet 实现。
