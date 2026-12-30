# 眠桥开发交接 · 网关 1.1.3 / Android 1.1.2

在 Codex 中打开同时包含 SleepGatewayFirmware 和 SleepGatewayAndroid 的根目录。两个子目录分别是 ESP32-C5 网关和安卓客户端，可以独立构建。此仓库不含 STM32 采集程序、Bootloader、CH592F 或院方后台。

## 在另一台电脑开始

建议使用短英文路径，例如 C:\dev\SleepGateway。压缩包是代码快照，不含本机的 Git 配置、历史或登录信息。如果准备继续推送，优先在新目录克隆仓库，使用本机自己的 GitHub 登录。获取本次工作分支的命令如下。

~~~powershell
git clone https://github.com/qyczcm/SleepGatewayFirmware-SleepGatewayAndroid.git SleepGateway
cd SleepGateway
git switch work/gateway-v1.1.3
~~~

如果已在解压目录做了修改，再克隆到另一个空目录，将改动的源文件复制到新分支后查看 git diff。JSON 老版可查标签 json-baseline-1.0.3。

## 构建

首次构建要安装工具链，并能访问依赖仓库。旧电脑的缓存、私钥、Wi-Fi 和 MQTT 凭据不随包迁移。

- 固件用 ESP-IDF 6.1.1，目标 esp32c5，4 MB Flash。在激活 ESP-IDF 的终端里执行以下命令。Windows 中文路径遇到问题可使用英文路径。build-local.ps1 的备用 IDF 路径是原电脑的安装位置。
- Android 用 Android Studio、SDK 36、JDK 17 或兼容的 Android Studio JBR。打开 SleepGatewayAndroid 并同步 Gradle。仓库自带 Gradle 9.3.1 Wrapper，build-offline.ps1 只适用于已缓存依赖的环境。

~~~powershell
cd SleepGatewayFirmware
idf.py set-target esp32c5
idf.py build
cd ..\SleepGatewayAndroid
.\gradlew.bat :app:assembleDebug
~~~

构建输出分别在 build/sleep_gateway.bin 和 app/build/outputs/apk/debug/app-debug.apk。release 内是已编译的交付件。1.1.2 APK 与原 1.1.0 调试签名不同，无法直接覆盖安装。卸载会丢失手机本地配置。不要提交签名私钥。

## 代码和验证进度

- main/main.c 负责配网、配置兼容、NVS、MQTT 和主题隔离。main/central.c 负责三个床位的 FFE0 服务、FFE3 写、FFE4 通知与重连。main/base.c 解码 25 字节 BASE，并转换 80 字节 C55C 帧。
- 安卓入口位于 app/src/main/java/cn/wavemill/sleepgateway。MainActivity 负责配置、MQTT 与显示，WardFrame 校验和解析二进制帧，ProvisionActivity 负责 BLE 配网。
- 1.1.1 更新医院 MQTT 地址，1.1.2 增加睡姿，网关 1.1.3 将医院帧偏移 71–74 的两个数值改为小端。已在开发板写入 0x10000 并通过回读校验。Android 仍为 1.1.2，大端解码与新网关不兼容。请按 SleepGatewayFirmware/HOSPITAL.md 分别测试，并在现场核对同一帧、入库结果和床位映射。
- 优先核实首路压力单位和字节序、空通道填零、睡姿和呼吸压力及传感器编号对应关系。25 字节 BASE 的呼吸为整数。院内模式默认不启用管理主题，未收到业务帧不能单独证明网关离线。
- 多垫运行仍需复测。曾观察到个别垫停帧后序号从 0 开始，以及另一张垫重连时序号向前跳。尚未证实是待机、复位或射频问题。排查时同时记录 BLE 断开原因、BASE 序号、MQTT 回执和手机收帧时间，避免把无帧直接判断为网关离线。
- 现有院内连接使用明文 1883。使用经授权的隔离测试环境及受限账号。凭据通过配网输入。不要将真实数据、Flash 备份、密码或密钥加入版本库。
