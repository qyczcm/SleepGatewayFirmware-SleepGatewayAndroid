# 眠桥 | Android 1.1.2

**医院模式请先阅读 [联调指南](HOSPITAL.md)。本客户端按大端解析医院帧的心率和呼吸，网关 1.1.3 已改为小端，两项读数不可用于现场核对。以下试用流程面向开发 JSON 模式。**

独立 Android 工程，包名 cn.wavemill.sleepgateway。release/SleepGateway-1.1.2-debug.apk 是调试签名安装包，适用于 Android 8.0 及以上。手机只在配网时直连 ESP32-C5，监测和绑定走 MQTT。关闭手机界面不影响网关独立上报。

## 首次使用

1. 首次打开预填充电器项目的 mqtt://wavemill.cn:1883，未内置凭据，已保存的地址不变。打开设置，输入网关编号（默认 gw01，只允许 1～24 位英文字母、数字、下划线和短横线）、地址和可选账号。地址示例 mqtt://192.168.1.10:1883 或 mqtts://broker.example.com:8883。填写手机和网关都能访问的真实主机，勿用 localhost。URI、用户名、密码分别最多 127、63、95 个 UTF-8 字节。
2. 首次配置选「保存并为网关配网」。打开蓝牙，允许附近设备权限，旧版 Android 还需位置权限。选择 Sleep- 开头的网关，扫描或填写 Wi-Fi 并发送。网关会重启。若已配网，只需「保存并连接 MQTT」。修改手机上的设置不会自动改变板端，修改服务器需重新配网。
3. 首页确认 MQTT 已连接且网关在线。断开其他手机对睡眠垫的直连，设备页扫描 WM1_ 设备。建议逐张上电以确认地址，点击对应结果选床位。已有绑定须先解除。绑定归网关保存。
4. 实时页显示心率、呼吸、近 30 秒有效心率均值、压力、信号及 STM 版本。超过 5 秒无新数据隐藏读数，25 秒无心跳但仍有有效上报时提示心跳延迟。均值只使用本次收到的有效样本，断流后重算。显示横线时不要当作读数 0。
5. 排查时用 MQTTX 查看 /wm/sxu/200/wifi/pub。Android 1.1.2 搭配固件 1.1.3（JSON 模式），按 gateway_id 过滤上行，控制指令仍发往 sleep/v1/<网关编号>/cmd。两个网关不可共用编号。若没有发现垫，确认设备正在广播、名称前缀及无其他手机占用。

## 构建和范围

Android Studio 打开本目录，SDK 36、JDK 17+、Gradle Wrapper 9.3.1。Windows 运行 .\gradlew.bat :app:assembleDebug，输出 app/build/outputs/apk/debug/app-debug.apk。中文路径若遇构建工具报错可复制到英文目录。app/src/main/java/cn/wavemill/sleepgateway 下 MainActivity 负责 MQTT 与三页界面，ProvisionActivity 负责配网。内置 provisioning 模块源自充电器参考项目，来源与许可见该模块 UPSTREAM.md 和 UPSTREAM_LICENSE。

本版用于前台实时演示，无数据库、历史图、后台报警或内置 Broker。新保存的 MQTT 密码由 Android Keystore 加密。配网 Security 1 未配置独立 PoP。仅在可信现场操作，使用限定主题权限的测试账号。公网使用受信任证书的 MQTTS，避免真实个人数据进入测试环境。已编译并校验 APK 签名，尚未进行手机和网关实机联调。
本机 Gradle Wrapper 首次联网下载曾超时，推荐在项目根目录执行 .\build-offline.ps1，使用本机已缓存的 Gradle 和依赖。为兼容中文目录，provisioning/src/main/protoJava 已含 protoc 3.21.9 的 lite 输出，修改 proto 后需在英文目录重新生成并同步。


