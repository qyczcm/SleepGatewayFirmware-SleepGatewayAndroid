# 眠桥 | ESP32-C5 睡眠网关 1.1.3

**医院模式请先阅读 [1.1.3 联调指南](HOSPITAL.md)。以下试用流程面向开发 JSON 模式。**

独立 ESP-IDF 工程。开发板负责 Wi-Fi、BLE Central 和 MQTT。采集时直连最多三张搭载 CH592F 的 WM1_ 睡眠垫，无需操作 Mesh 配网。配网与采集分两次启动。无需修改 STM32 或 CH592F 工程。

## 首次试用

1. 准备专用 ESP32-C5 开发板、可由板和手机访问的 MQTT Broker、安卓端「眠桥」。本工程不含 Broker。每块网关分配唯一编号，例如 gw01。
2. 仅对空白或可覆盖的 C5，在 release 目录用 ESP-IDF 终端执行下方命令安装旧版 1.1.0，再按相同分区布局升级应用。COM7 换成实际串口。合并镜像从 0x0 写入，覆盖原固件、分区表和本工程 NVS 区域，旧设备先备份。不要用 ST-LINK 烧这个文件。
3. 开机搜索 Sleep-xxxxxx。手机设置页填 Broker 和网关编号，选「保存并为网关配网」，选择蓝牙设备，发送 Wi-Fi。约 180 秒配网超时。已配置板在正常运行时按住 BOOT（假定 GPIO28）5 秒再松开重新配网。Wi-Fi 配置失败会尝试恢复旧网络，Broker 连通性不属于配网成功条件。
4. 等网关重启并在线，断开原手机对睡眠垫的直连。逐张上电，在设备页扫描 15 秒并按地址绑定。勿按同名或强度猜测床位。先核对一张的实时读数和序号，再加第二、第三张。绑定保存在 NVS，若地址轮换需重新绑定。
5. 在 MQTTX 订阅 /wm/sxu/200/wifi/pub。单垫断电后检查其他床位不断流，恢复后核对床位，再测断网和整机重启。网关离线期间不补传数据。

~~~powershell
python -m esptool --chip esp32c5 -p COM7 write-flash 0x0 SleepGateway-C5-1.1.0-factory.bin
~~~

分件地址为 bootloader.bin 0x2000、partition-table.bin 0x8000、SleepGateway-C5-1.1.3-app.bin 0x10000。仅更新同分区布局的本工程时，可单写 0x10000 的应用保留配置。DIO、80 MHz、按 4 MB 布局构建，串口日志 115200。

## 工程和验证

使用 ESP-IDF 6.1.1。Windows 下建议把本目录复制到纯英文无空格路径（本次在临时英文目录编译）。在已激活 IDF 的终端执行 idf.py set-target esp32c5 和 idf.py build。依赖版本见 dependencies.lock。main/main.c 管配网、NVS 和 MQTT，central.c 管扫描、重连、命令与收帧，base.c 管协议解析。wifi_rollback 来自本地充电器参考工程。

在有 C 编译器的 Linux/macOS 主机可执行下列测试。Windows 本次用 NDK Clang 编译同一份 base.c 为 x64 DLL 后通过 Python ctypes 调用。样本为构造帧，并非实际抓包。

~~~sh
cc -shared -fPIC main/base.c -o base.so
python3 tests/test_base.py ./base.so
~~~

## JSON 模式数据契约

1.1.3 搭配 Android 1.1.2（JSON 模式）。所有上行消息发到 /wm/sxu/200/wifi/pub，均为非保留 JSON。按 gateway_id 过滤网关，event 见下表。下行仍为 sleep/v1/<网关编号>/cmd。共享上行订阅者可看到所有网关信息，请限制 Broker 权限。

|event 或下行命令|方向与格式|
|---|---|
|status|state 为 online，心跳约 10 秒，遗嘱 state 为 offline|
|bed01/status 至 bed03/status|key、state、crc_bad。状态 unbound、connecting、disconnected、stale、streaming|
|bed01/data 至 bed03/data|非保留 QoS 0 JSON，见下例。ts_ms 为网关接收时间，未校时为 null|
|cmd|手机发布非保留文本。scan 扫描，list 刷新，1 0:AABBCCDDEEFF 绑定床位 1，1 - 解绑。首位地址类型 0 或 1，后跟冒号和 12 位大写十六进制|
|found、error|扫描结果 JSON 含 key/name/rssi，错误字段 error 为 duplicate、occupied 或 storage|

~~~json
{"gateway_id":"gw01","event":"bed01/data","bed":"bed01","key":"0:AABBCCDDEEFF","ts_ms":null,"seq":73,"stm":"3.2.18","occupied":true,"motion":true,"posture_code":4,"pressure":12,"hr_bpm":81.0,"rr_rpm":12,"supply_mv_raw":0,"battery_pct_raw":0,"rssi":-38}
~~~

FFE0 服务，FFE4 订阅，FFE3 写入二进制 D5 5D 后跟 ASCII GETSTMPROTO，识别旧模式或 WAVE 后发送 STMPROTO=2。仅解码 C5 5C 14 开头的 25 字节 BASE，proto=1，Modbus CRC16 小端。支持通知分片和粘包，不假定存在独立 31 字节格式。两帧合格才进入 streaming，超过 5 秒无帧为 stale。心率、呼吸为零时传 null。电量相关字段只保留原始值。

配网端点 sleep-config 按 UTF-8 发送四行，依次为 URI、用户名、密码、网关编号，无尾换行。Wi-Fi 通过 Espressif Security 1 传输，未配置独立 PoP。仅在可信现场配网。演示版 NVS 未加密，使用专用测试账号和主题 ACL，勿开放匿名控制。推荐 mqtts:// 和公开受信证书，需能校时。明文 mqtt:// 仅供隔离测试网。未实测实板配网、三路并发、真实 Broker 和长时间重连。
本机可执行 .\build-local.ps1，每次复制源文件到新的临时目录编译，输出路径见终端。脚本不烧录、不替换 release 文件，也不会自动删除临时目录。
1.1.3 只写 release/SleepGateway-C5-1.1.3-app.bin 到 0x10000 可保留 1.0 的配网。开机前 12 秒串口诊断扫描，主动扫描匹配 WM1_（忽略大小写）或 FFE0 + D7 07，后者显示 WM1_???? 待确认，按地址区分。原 1.0 合并包未包含本更新。

