# 机械革命 旷世G16 — 风扇控制原理与自研工具

> 基于旷世 G16 真机实测数据。不是通用推测。

---

## 一、风扇是怎么被控制的

```
控制台UI ──MQTT:13688──▶ GCUBridge ──▶ GCUService ──IOCTL──▶ UWACPIDriver.sys
                                                                    │ ACPI ECRR/ECRW
本工具 ────────────────── EC 直写 ──────────────────────────────────┤
                                                                    ▼
                                                        EC 芯片（16点温度→占空比曲线表）
                                                                    │ PWM
                                                                    ▼
                                                             CPU / GPU 风扇
```

**三层理解：**

**① EC 固件（真正管风扇的东西）**
EC 是主板上独立的单片机，笔记本关机它也带电。它内部存着一张 **16 点曲线表**：

| 温度点 | T0 | T1 | T2 | … | T15 |
|---|---|---|---|---|---|
| 温度 | 46℃ | 48℃ | 52℃ | … | 80℃ |
| 占空比 | 0% | 38% | 38% | … | 100% |

EC 自己读温度 → 查表 → 输出 PWM。**不依赖操作系统**，软件全关、甚至进 BIOS，风扇照样按曲线转。

关键：**温度点是固件写死的，占空比可改。** 我们只改占空比那一列。

**② 官方控制台**
只做三件事：MQTT 告诉 GCUService 用哪个模式 → GCUService 把曲线写进 EC → EC 按新曲线跑。

**"强冷"按钮的本质 = 把 CPU/GPU 曲线全写成 100%**。没什么魔法。

**③ 本工具**
绕过 GCUBridge/GCUService，直接经驱动读写 EC。

---

## 二、实测数据（旷世 G16）

### 控制寄存器

| 地址 | 实测值 | 含义 |
|---|---|---|
| `0x751` | `0x40` | 风扇模式 = FanBoost（强冷） |
| `0x726` | `0x80` | bit7 自定义曲线模式 已开 |
| `0x7C5` | `0x88` | bit7 CPU/GPU 独立输出 已开 |
| `0x7C6` | `0x04` | bit2 表驱动总门 已开 |
| `0x741` | `0x03` | bit0 控制中心在线标志 |
| `0x727` | `0x00` | bit6 **隐藏解锁位，默认关闭** ⭐ |
| `0x768` | `0x04` | Boost 触发已置位 |

### 遥测

> 以下为单次采样值，不同工况差异较大，仅用于验证寄存器读取是否正确。

| 项目 | 地址 | 实测 |
|---|---|---|
| CPU 转速 | `0x464`/`0x465`（大端） | 约 5000+ RPM |
| GPU 转速 | `0x46C`/`0x46D`（大端） | 约 5000+ RPM |
| CPU / GPU 占空比 | `0x75B` / `0x75C` | 100%（raw 200） |
| CPU / GPU 温度 | `0x44C` / `0x44F` | 约 70℃ / 30℃ |
| PL1 / PL2 / PL4 | `0x783`/`0x784`/`0x785` | 75 / 75 / 160 W |

### 曲线表（强冷状态下）

```
CPU 0xF20 : [0, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200]
GPU 0xF50 : [0, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 200]
                ↑ 首点必须 0，其余 200 = 100%（编码：占空比 × 2）
```

**结论：这套寄存器映射逆向自蛟龙 16 Pro 2025，在旷世 G16（2023 年 Intel 平台）上完全一致。**

---

## 三、两个关键坑

### 坑 1：`0x727 bit6` 隐藏解锁位

实测该位为 `0x00`，但曲线照样生效——因为**官方 GCUService 走 MQTT，固件信任它**。

而**我们的直写属于外部调用，固件不信任**，必须先切到 `0x751=0x80` 自定义模式，再置位 `0x727 bit6`，写入的曲线才生效。

网上另一个逆向项目（jialong-control-protocol）就是卡在这里，试了 24 种 IOCTL 组合全失败，最后得出"固件禁止直写"的错误结论。本工具已填上这个坑。

注意：以前的版本只开门控但没有先切 `0x751=0x80`，所以点击"应用转速"会出现**GPU 变 0、CPU 不变**。这是本次修复的根因。

### 坑 2：曲线首点必须为 0

固件把最低温度点的占空比当"自定义表已生效"的标志位。**首点非 0 → 整张表被拒**，风扇回退固件内置曲线，表现为"改了没反应"。

参考实现里 `constant_curve()`（Python）与 `constantCurve()`（Java）都会自动把首点归零。

---

## 四、图形界面（推荐）

`java/` 目录下是一个 **纯 Java 桌面程序**，零第三方依赖。

**技术选型说明：** 用 JDK 25 自带的 **FFM API**（`java.lang.foreign`）直接调 Win32 `CreateFileW` / `DeviceIoControl`，不需要 JNI、不需要 JNA。整个程序只依赖 JDK 标准库。

### 启动

**双击 EXE（推荐）：**

```
java\dist\MechrevoFanControl\MechrevoFanControl.exe
```

用 JDK `jpackage` 打出来的 Windows GUI 应用，**没有黑色命令行窗口，也不要求单独安装 Java**。

### 功能（v1.5.0）

- **一个圆形按钮 = 强冷开关**：点一下开（两风扇 100%），再点一下关，关闭时自动恢复开之前的 EC 模式。
- 实时监控：转速比（最大字号）/ 转速 RPM / 温度，另有当前 EC 模式（1.5 秒刷新）
- **自动温控（可选）**：勾选后按 CPU/GPU 较高温度自动开关强冷，例如 ≥75℃ 开、≤60℃ 关，防抖。
- **强冷保持（默认开）**：官方 GCUService 约每 60 分钟会把 `0x751` 重写回它自己的模式（实测约每 60 分钟一次）。勾选"强冷被官方改回时自动重开"后，程序会在 1.5 秒内检测到并补回，日志记为 `[自动]`。
- **关闭窗口 = 退到托盘**，风扇状态不受影响；左键托盘图标打开主窗口，右键弹菜单（打开 / 一键开关强冷 / 退出）。退出前若强冷开着会自动恢复原模式。
- 运行日志面板 + 同时写入 `%LOCALAPPDATA%\MechrevoFanControl\logs\` 按日期的日志文件

> 已移除"自定义转速"功能：EC 直写曲线会和官方 GCUService 互相抢控制权（实测抢不过，转速会被改回去），强冷开关走的是官方同一条门控位，冲突面小得多。

### 关于显示缩放

打包时已通过 manifest 声明 `PerMonitorV2`，高 DPI 屏幕（125%/150%/200% 缩放）下不会发虚。源码方式启动默认不带该声明。

### 用 IDEA 开发（源码）

仓库已内置 IDEA 项目配置（`.idea/misc.xml` + `mechrevo-fan-ctrl.iml`），克隆下来直接 **Open 仓库根目录** 即可，源码根已指向 `java/src`，无需再手动 Mark as Sources Root。

打开后确认三处：

| 项 | 值 |
|---|---|
| Project SDK | JDK 25 或更高（已在 JDK 25 与 27 下实测编译通过） |
| Main class | `FanControl` |
| VM options | `--enable-native-access=ALL-UNNAMED` |

最后一项不能省：JDK 24+ 对 FFM 本地调用默认受限，缺了它启动时会打印受限方法警告。

### 手动运行 / 重新打包

```bash
cd java
javac -encoding UTF-8 -d out src/Ec.java src/FanControl.java
java --enable-native-access=ALL-UNNAMED -cp out FanControl

# 重新打包（注意 --resource-dir 提供 DPI manifest，不能省）
mkdir -p stage/resource
jar cfe stage/fanctl.jar FanControl -C out .
cp packaging/MechrevoFanControl.manifest stage/resource/
jpackage --type app-image --name MechrevoFanControl --app-version 1.5.0 \
  --input stage --main-jar fanctl.jar --resource-dir stage/resource \
  --java-options "--enable-native-access=ALL-UNNAMED" \
  --java-options "-Dsun.java2d.dpiaware=true" --dest dist
```

> `--enable-native-access=ALL-UNNAMED` 是 Java 24+ 对本地调用的要求，不加会有警告。

---

## 五、命令行工具（Python，协议参考实现）

Python 版更短、更易读，适合**理解协议本身**。

| 文件 | 作用 |
|---|---|
| `ec.py` | EC 读写底层（ctypes） |
| `fanprotocol.py` | 寄存器地址表 |
| `probe.py` | 只读侦察（零风险） |
| `exp_custom.py` | 实验：官方自定义模式下直写曲线表 |

```bash
python probe.py --scan-duty     # 只读侦察，先跑这个
```

> 没有 Python 时：安装 Python 3 并勾选 *Add Python to PATH*，或在本目录放一个 `python-path.txt` 写上 `python.exe` 的完整路径，然后双击 `运行实验.bat`（脚本会自动挑选可用的解释器）。

---

## 六、安全须知

⚠️ **本工具直接写 EC 寄存器，属于非官方操作。**

1. **EC 读写在本机实测不需要管理员权限**（官方驱动已对用户开放 `\\.\ACPIDriver`）。若提示打不开设备，再考虑以管理员身份运行。
2. **不要改 IOCTL 缓冲区格式。** 逆向社区有血泪教训：把 40 字节 ACPI `"AeiC"` 结构直接当 IOCTL 输入 → 驱动把前 4 字节当 EC 地址 → 读到非法高地址 → **蓝屏 `0xA5`**。本工具只传 4 字节（读）/ 8 字节（写）。
3. **不要扫描未知地址**，只写文档列出的已知地址。
4. **重启后 EC RAM 清空**，需要重新接管。
5. **别和官方控制台同时改曲线**，会互相抢控制权。
6. **温度点（`0xF00`/`0xF10`/`0xF30`/`0xF40`）不要动**，那是固件标定的。
7. 出现异常：**长按电源键强制关机**，重启后 EC 自动复位，硬件无永久损伤。

---

## 七、局限

- 温度点不可自定义。EC 固件写死了温度点，只能改对应温度下的转速。
- **自定义转速功能已移除**：GCUService 持续监控，EC 直写曲线会被改回官方值（实测抢不过）。
- 强冷开关理论上仍可能被 GCUService 覆盖，程序检测到状态被外部改变时会在日志记「警告」。若频繁出现，需考虑停掉 GCUService（会影响键盘背光等官方功能）。
- 旷世 G16 是 2023 年 Intel 机型，本次实测地址表适用；换机或刷 BIOS 后请重跑 `probe.py` 验证。

---

## 参考

- [Open-Mechrevo-FanSlider](https://github.com/nemoiwkryang/Open-Mechrevo-FanSlider) — EC 直写方案，`0x727` 解锁位发现者
- [jialong-control-protocol](https://github.com/roxyyn0304/jialong-control-protocol) — 官方 MQTT 通道逆向，IOCTL 格式文档
- [L-Mechrevo](https://l-mechrevo.cn/) — 现成的开源替代控制中心（GPL-3.0）
