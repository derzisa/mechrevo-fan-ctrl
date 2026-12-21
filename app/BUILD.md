# 构建与开发（Java 图形程序）

本目录是 MechrevoFanControl 的源码，基于 **JDK 25 的 FFM API**（`java.lang.foreign`）直接调用
Win32 的 `CreateFileW` / `DeviceIoControl`，**不依赖 JNI、不依赖 JNA、没有任何第三方库**。

```
app/
├── src/Ec.java              EC 访问层 + 风扇协议常量（FFM 绑定、IOCTL 读写）
├── src/FanGlyph.java        风扇图形（窗口/托盘/ico 共用一份画法）
├── src/FanControl.java      界面与全部业务逻辑（强冷开关、看门狗、托盘菜单、主题）
├── packaging/               jpackage 用的 manifest（PerMonitorV2 DPI + UTF-8 代码页）
│                            以及生成的 MechrevoFanControl.ico
├── tools/MakeIcon.java      由 FanGlyph 生成多尺寸 .ico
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

### 应用图标

窗口图标、托盘图标、任务栏图标（.exe 资源）全部由 `app/src/FanGlyph.java` 画出，
再由 `app/tools/MakeIcon.java` 打包成多尺寸 `.ico`：

```bash
cd app
javac -encoding UTF-8 -d out src/FanGlyph.java tools/MakeIcon.java
java -cp out MakeIcon packaging/MechrevoFanControl.ico
```

> `FanGlyph` 改了就重新生成一次。
> 注意 ICO 是小端结构，`DataOutputStream` 是大端，不能直接拿它写 —— 文件头会被解析成乱码，
> jpackage 的原生 `iconSwap` 会直接报「无法更新图标」。

打包时带上它，任务栏才不会是 Java 默认的咖啡杯：

```bash
jpackage ... --icon packaging/MechrevoFanControl.ico ...
```


### 托盘图标的两个坑（实测踩过）

1. **`setImageAutoSize` 必须保持 true**
   关掉之后 Java 会把位图原样交给系统，系统按 16px 的格子画，
   细圆环会被压断 —— 托盘里看起来就是「缺了一截的弧」。
   开着时 AWT 会用系统实际尺寸做高质量缩放，图形完整。

2. **图像要带显示器的 DPI**
   `new BufferedImage(...)` 的 DPI 是默认的 96，在这台 150%（144 DPI）的屏幕上，
   系统会把 24px 的图当成「96 DPI 小图」再放大，细环同样会糊。
   用 `GraphicsConfiguration.createCompatibleImage` 就能带上真实 DPI。

托盘图标的像素尺寸按 `getTrayIconSize() × 缩放比` 算（本机 16 × 1.5 = 24）。
## 重新打包（独立 EXE）

```bash
cd app
mkdir -p stage/resource
jar cfe stage/fanctl.jar FanControl -C out .
cp packaging/MechrevoFanControl.manifest stage/resource/

jpackage --type app-image --name MechrevoFanControl --app-version 1.5.0 \
  --input stage --main-jar fanctl.jar --resource-dir stage/resource \
  --icon packaging/MechrevoFanControl.ico \
  --java-options "--enable-native-access=ALL-UNNAMED" \
  --java-options "-Dsun.java2d.dpiaware=true" --dest dist
```

> `--resource-dir stage/resource` 不能省——它提供 DPI manifest，否则高 DPI 屏上界面会发虚。

产物：`dist/MechrevoFanControl/MechrevoFanControl.exe`，自带运行时，双击即用、无黑窗口。
