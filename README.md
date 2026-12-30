# 眠桥 · 网关 1.1.3 / Android 1.1.2

**医院模式兼容性提醒**　网关 1.1.3 将呼吸和心率改为小端编码以适配院方服务。Android 1.1.2 仍按大端解析，可继续配网，但不能用它核对这版网关的医院模式心率和呼吸。JSON 模式不受影响。

ESP32-C5 通过 BLE 直连最多三张 WM1_ 睡眠垫，把 BASE 数据通过 Wi-Fi 上报 MQTT。安卓端负责配网、绑定和实时查看。

[换电脑与 Codex 开发交接](CODEX_HANDOFF.md) · [医院联调与协议说明](SleepGatewayFirmware/HOSPITAL.md) · [交付件 SHA-256](SHA256SUMS)

| 工程 | 交付件 |
| --- | --- |
| [网关固件](SleepGatewayFirmware/README.md) | [1.1.3 保留配置升级](SleepGatewayFirmware/release/SleepGateway-C5-1.1.3-app.bin) · [旧版 1.1.0 空白板合并镜像](SleepGatewayFirmware/release/SleepGateway-C5-1.1.0-factory.bin) |
| [Android 客户端](SleepGatewayAndroid/README.md) | [1.1.2 调试签名 APK](SleepGatewayAndroid/release/SleepGateway-1.1.2-debug.apk) |

同分区布局的已配置网关升级使用应用镜像，写入 0x10000。空白板合并镜像从 0x0 写入，会覆盖原配置。升级不会自动进入医院模式。

开发模式保留 JSON。医院模式向同一业务主题 `/wm/sxu/200/wifi/pub` 发布原始 80 字节 C55C 帧，管理主题默认关闭。请将两种模式部署到各自的 MQTT 环境。

网关 1.1.3 已在 ESP32-C5 上烧录并回读校验。应用和网关的协议测试分别使用各自版本的样本。医院服务端接收、入库、实际床位映射及长时间并发仍需现场验证。旧版快照见标签 `json-baseline-1.0.3`。
