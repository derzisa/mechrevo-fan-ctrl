# 构建与开发（Java 图形程序）

本目录是 MechrevoFanControl 的源码，基于 **JDK 25 的 FFM API**（`java.lang.foreign`）直接调用
Win32 的 `CreateFileW` / `DeviceIoControl`，**不依赖 JNI、不依赖 JNA、没有任何第三方库**。

```
app/
├── src/Ec.java              EC 访问层 + 风扇协议常量（FFM 绑定、IOCTL 读写）
├── src/FanControl.java      界面与全部业务逻辑（强冷开关、看门狗、托盘菜单）
├── packaging/               jpackage 用的 manifest（PerMonitorV2 DPI + UTF-8 代码页）
└── dist/                    打包产物，已在 .gitignore 中排除
```

## 环境要求

- **JDK 25 或更高**（JDK 25 与 27 均已实测编译通过）
- Windows 10 / 11

## 用 IntelliJ IDEA 开发

仓库已内置 IDEA 项目配置（`.idea/misc.xml` + `mechrevo-fan-ctrl.iml`），克隆下来直接
**Open 仓库根目录**即可，源码根已指向 `app/src`，无需手动 Mark as Sources Root。

打开后确认三处：

| 项 | 值 |
|---|---|
| Project SDK | JDK 25 或更高 |
| Main class | `FanControl` |
| VM options | `--enable-native-access=ALL-UNNAMED` |

最后一项不能省：JDK 24+ 对 FFM 本地调用默认受限，缺了它启动时会打印受限方法警告。

## 命令行运行

```bash
cd app
javac -encoding UTF-8 -d out src/Ec.java src/FanControl.java
java --enable-native-access=ALL-UNNAMED -cp out FanControl
```

## 重新打包（独立 EXE）

```bash
cd app
mkdir -p stage/resource
jar cfe stage/fanctl.jar FanControl -C out .
cp packaging/MechrevoFanControl.manifest stage/resource/

jpackage --type app-image --name MechrevoFanControl --app-version 1.5.0 \
  --input stage --main-jar fanctl.jar --resource-dir stage/resource \
  --java-options "--enable-native-access=ALL-UNNAMED" \
  --java-options "-Dsun.java2d.dpiaware=true" --dest dist
```

> `--resource-dir stage/resource` 不能省——它提供 DPI manifest，否则高 DPI 屏上界面会发虚。

产物：`dist/MechrevoFanControl/MechrevoFanControl.exe`，自带运行时，双击即用、无黑窗口。
