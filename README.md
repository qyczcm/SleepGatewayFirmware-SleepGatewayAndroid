# 眠桥 · ESP32-C5 睡眠网关与 Android 客户端

网关通过 BLE 直连最多三张 WM1_ 睡眠垫，从 CH592F 接收 STM32 的 BASE 数据，经 Wi-Fi 上报 MQTT。手机负责首次配网、绑定和实时查看，网关可独立运行。

| 工程 | 版本 | 下载 |
| --- | --- | --- |
| [ESP-IDF 固件](SleepGatewayFirmware/README.md) | 1.0.3 | [首次烧录](SleepGatewayFirmware/release/SleepGateway-C5-1.0.3-factory.bin) · [仅更新应用](SleepGatewayFirmware/release/SleepGateway-C5-1.0.3-app.bin) |
| [Android 客户端](SleepGatewayAndroid/README.md) | 1.0.2 | [调试版 APK](SleepGatewayAndroid/release/SleepGateway-1.0.2-debug.apk) |

## 快速试用

1. 准备 ESP32-C5（4 MB Flash 布局）。新板将合并镜像写入 0x0，**这会覆盖旧程序和配置**。已有同分区网关只需把应用镜像写入 0x10000，保留配网信息。
2. 手机安装 APK，在设置中填入自己的 MQTT 地址、账号及唯一的网关编号。示例服务器未提供公共使用权限。默认 1883 为明文，只适合隔离测试，实际部署请使用受信证书的 MQTTS 和独立主题权限。
3. 选择「保存并为网关配网」，搜索 Sleep- 开头的设备并发送 Wi-Fi 配置。已配网的板子可在运行时长按 BOOT 5 秒再松开。
4. 等网关在线，断开其他手机对睡眠垫的直连，进入设备页扫描。按蓝牙地址逐张绑定，在实时页查看心率、呼吸、体动和压力。默认网关的调试订阅为 /wm/sxu/200/wifi/pub。

## 验证范围

已完成固件和 APK 构建、BASE 解析测试及单板扫描实测。三路长时间并发稳定性仍需验证。两个工程独立构建，仓库不含真实账号、配网数据或设备 Flash 备份。

[下载文件 SHA-256 校验值](SHA256SUMS)

## JSON 基线版本

固件 1.0.3 将所有 JSON 上行统一发布到 `/wm/sxu/200/wifi/pub`。下行仍走 `sleep/v1/<id>/cmd`。可选 [Android 1.0.3 诊断版](SleepGatewayAndroid/release/SleepGateway-1.0.3-diag.apk)，其 MainActivity 源文件保存在同目录，构建时替换主入口并将 versionCode 调为 4。此版本不含医院二进制协议。
