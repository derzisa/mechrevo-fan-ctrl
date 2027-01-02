# 构建与开发（Java 图形程序）

本目录是 MechrevoFanControl 的源码，基于 **JDK 25 的 FFM API**（`java.lang.foreign`）直接调用
Win32 的 `CreateFileW` / `DeviceIoControl`，**不依赖 JNI、不依赖 JNA、没有任何第三方库**。

```
app/
├── src/Ec.java              EC 访问层 + 风扇协议常量（FFM 绑定、IOCTL 读写）
├── src/FanGlyph.java        风扇图形（窗口/托盘/ico 共用一份画法）
├── src/Glass.java           玻璃质感组件库（卡片材质、发光文字、走势曲线）
├── src/Theme.java           配色（不可变对象，显式传给各组件）
├── src/BoostController.java  强冷业务（开关/看门狗补回/自动温控/模式恢复）
├── src/FanMetrics.java      指标模型（采样 + GPU 占用率轮询）
├── src/UiFonts.java         界面字体（设计令牌）
├── src/MetricCard.java      指标卡（面板 + 大数字 + 曲线）
├── src/NumberView.java      大数字视图（渐变实心字 + 缓动）
├── src/RoundToggle.java     强冷开关（圆形按钮 + 呼吸辉光）
├── src/ThemeToggle.java     主题切换按钮
├── src/Check.java           自绘复选框
├── src/NumStepper.java      自绘数值步进器
├── src/LogPane.java         日志面板（显示 + 写文件）
├── src/TrayMenu.java        托盘图标 + 右键菜单
├── src/FanControl.java      界面与全部业务逻辑（强冷开关、看门狗、托盘菜单、主题）
├── packaging/               jpackage 用的 manifest（PerMonitorV2 DPI + UTF-8 代码页）
│                            以及生成的 MechrevoFanControl.ico
├── tools/MakeIcon.java      由 FanGlyph 生成多尺寸 .ico
├── tests/TestSpark.java     走势曲线的像素级回归测试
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
javac -encoding UTF-8 -d out src/*.java
java --enable-native-access=ALL-UNNAMED -cp out FanControl
```

> 源码文件变多后，编译命令一律用 `src/*.java` 通配，不用手写文件列表。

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

2. **图像必须有真正的 alpha 通道**
   用 `new BufferedImage(size, size, TYPE_INT_ARGB)`。
   不要用 `GraphicsConfiguration.createCompatibleImage` —— 它可能返回 TYPE_INT_RGB
   （没有 alpha 通道），图标就会变成一个不透明的黑方块。

托盘图标的像素尺寸按 `getTrayIconSize() × 缩放比` 算（本机 16 × 1.5 = 24），
比系统格子大一点，AWT 缩放时是缩小，边缘才不会有锯齿。
### 关于系统级毛玻璃（Acrylic / Mica）

`Ec` 里已经接好了 Win32 的 `DwmSetWindowAttribute`，理论上可以开启 Windows 11 的系统级 Acrylic / Mica
背景（`enableSystemBackdrop` + `findWindowByTitle`）。

**但默认是关掉的**，原因有两个：

1. 系统级背景是**实时合成**的 —— 窗口后方每帧都在重新模糊，开着会持续吃 CPU；
2. 整窗透明会让背景内容透上来，压不住文字，可读性反而变差。

所以玻璃质感改成**画在卡片自己身上**（半透明渐变 + 顶部高光 + 柔和阴影），
窗口本体保持不透明 —— 观感一样，成本为零。

## 用 jlink 裁一个最小运行时

完整 JDK 打包出来 123 MB，其中 122 MB 是运行时，没人愿意下载。
这个程序只用到 `java.base`（含 FFM）和 `java.desktop`（Swing/AWT），
裁完只剩 48 MB：

```bash
cd app
jlink --add-modules java.base,java.desktop \
      --strip-debug --no-header-files --no-man-pages --compress=2 \
      --output out/rt
```

打包时用 `--runtime-image out/rt` 替换默认运行时即可。
改动运行时模块后一定要**实测启动**（缺模块会直接
`NoClassDefFoundError`），确认窗口能开、EC 能连再发版。

## 提交规范

- **一次提交 = 一个能独立说清楚的功能改动**，配套的文档改动跟着它一起走。
- **纯文档改动不单独提交**：有相关功能改动就并进那次提交；没有就先攒着，
  等攒成一个完整章节 / 一组改动，再合成一次 `docs: …` 提交。
- 不为了「有东西可提交」而提交。
- 提交信息描述「改了什么」，不要写「我踩了什么坑」这类过程记录。

## 截图与发版说明

### 截图不要用 Robot 抓屏

`Robot.createScreenCapture` 拍的是**屏幕**，不是你那个窗口 —— 置顶经常不生效，
就会把盖在上面的别的程序一起拍进去。

正确做法：直接渲染组件树，完全不碰屏幕：

```java
BufferedImage img = new BufferedImage(frame.getWidth(), frame.getHeight(), TYPE_INT_ARGB);
Graphics2D g = img.createGraphics();
frame.printAll(g);      // 画的是组件树，不会拍到别的窗口
g.dispose();
```

另外：**提交前必须逐张肉眼核对**图片内容，别只看文件名。

### 公开仓库一旦误提交，怎么收场

删文件没用（历史里还在）。完整流程：

1. `git filter-branch --index-filter 'git rm --cached --ignore-unmatch <路径>' --prune-empty --tag-name-filter cat -- --all`
   → 删掉 `refs/original/*`、`reflog expire` + `gc --prune=now`，再 `push --force`
2. **注意 filter-branch 是按路径过滤的**：同路径后来的正常文件会被一起删掉，记得补回来
3. **旧 commit SHA 在 GitHub 清理前仍能访问**（提交页、contents API 都还能下到图），
   真正的彻底删除要提 [GitHub Support](https://github.com/contact/support) 让官方跑 GC
4. 急着要立刻封口：先把仓库转 **private**，匿名访问立刻全部 404
   （token 需要 `repo` scope，`PATCH /repos/{owner}/{repo}` 传 `{"private":true}`）

### GitHub API 的几个坑（无 gh CLI 时）

- **创建 release 时若 tag 已存在，别带 `target_commitish`** → GitHub 返回 500 空响应
- **PowerShell 的 `ConvertTo-Json` 会把字符串序列化成 `{"value":…,"Count":1}`** →
  手写 JSON 字符串再 `--data-binary @file`
- **`uploads.github.com` 用 curl 可能连不通**，用 .NET 的
  `Invoke-WebRequest -Method Post -InFile` 更稳

## 重新打包（独立 EXE）

```bash
cd app
mkdir -p stage/resource
jar cfe stage/fanctl.jar FanControl -C out .
cp packaging/MechrevoFanControl.manifest stage/resource/

jpackage --type app-image --name MechrevoFanControl --app-version 1.6.6 \
  --input stage --main-jar fanctl.jar --runtime-image out/rt \
  --resource-dir stage/resource \
  --icon packaging/MechrevoFanControl.ico \
  --java-options "--enable-native-access=ALL-UNNAMED" \
  --java-options "-Dsun.java2d.dpiaware=true" \
  --java-options "-Dsun.java2d.noddraw=true" --dest dist
```

> `--resource-dir stage/resource` 不能省——它提供 DPI manifest，否则高 DPI 屏上界面会发虚。

### 为什么用软件渲染管线（`sun.java2d.noddraw`）

默认 Java2D 会建一个 **D3D 设备**把窗口交给显卡。代价是实打实的：

| | D3D | 软件管线 |
|---|---|---|
| 启动到窗口可见 | 724ms | **566ms** |
| 空闲时进程总 CPU | 3.1% 单核 | **1.7% 单核** |
| 换主题 CPU | 94ms | 141ms |

（各 3 轮中位数。本机 2560×1600 @150% 缩放。）

- **启动省下的 160ms 就是 D3D 设备初始化本身** —— 建设备、建纹理、初始化管线，
  比整个界面搭建还久。
- **空闲时反而更省**：这个程序重绘的都是小区域（呼吸辉光 158×158、大数字 180×52），
  D3D 每次都要上传纹理 + 刷管线，固定开销比画本身还大；软件管线直接 blit 到窗口。
- **换主题会贵一点**：淡入每帧要贴整窗 990×1263 像素，软件管线纯 CPU 贴，
  每帧多花约 2.7ms。但**帧数完全一样**（实测两条管线都是 11 帧），
  过渡的流畅度看不出来，多花的 CPU 摊在一次 320ms 的动效里。

**像素没有差别**：两条管线的形状和文字都由同一个 Marlin 光栅化器出，
最后一步才分道扬镳（GPU 贴图 vs GDI blit）。实测屏上像素最大差 **2/255**。

所以代码里也会设一次（`FanControl.main` 开头），让 `java -cp out FanControl`
和打包版行为一致；用户显式指定过就不动。

产物：`dist/MechrevoFanControl/MechrevoFanControl.exe`，自带运行时，双击即用、无黑窗口。
## 回归测试

走势曲线曾经有个很难查的 bug：环形缓冲里**新槽位的缓动值初值是 0**，
每来一个采样点曲线都会「从最底下往上弹一下」，看起来一弹一弹、还总停在 0。
现在有像素级测试盯着它：

```bash
cd app
javac -encoding UTF-8 -d out src/Theme.java src/Glass.java tests/TestSpark.java
java -Djava.awt.headless=true -cp out TestSpark
```

测试会验证四件事：新采样点直接落在真实高度、新槽位缓动值即真值、
环形覆盖时接缝不归零、曲线按真实时间左移（横坐标误差 ≤ 3px）。

## 浅色主题为什么不能「把深色调亮」

深色主题的卡片是**半透明白玻璃**叠在深底上。浅色主题如果照抄这一套，
白叠在浅底上只会糊成一片灰块 —— 这正是浅色版难看的根因。
所以浅色走另一套材质：**实心白面 + 细灰边 + 左上柔光 + 冷调柔影**，
窗口底色换成冷调灰蓝渐变。`Glass.paintCard()` 内部按主题分叉，
不要试图用一组颜色参数兼顾两边。

同理，复选框、数值步进器、主题按钮都改成自绘 —— 系统原生控件在两套主题下
长相完全一致又都不好看，自绘才能跟着主题走。

## 一个容易漏掉的坑：表面一律用不透明色

半透明的表面是叠在「已经画好的像素」上的，于是：

- 局部重绘时，叠上去的半透明层和底下的旧像素不一致，界面就拼出一块块矩形；
- 换主题后，旧主题的像素会从半透明卡片底下透出来。

所以：卡片、复选框、步进器一律用**实心色 + 细边**，根面板必须
`setOpaque(true)` 且 `setBackground(C_BG)`（让 Swing 先铺一层实底），
换主题后再强制整窗 `paintImmediately` 一次。

要「玻璃感」就靠**底图渐变 + 卡片描边 + 圆角**，不要靠半透明叠层。

## 渲染开销的几个注意点

1. **绘制过程中不要调用任何会触发 `repaint()` 的方法**
   （`setAccent` / `setBounds` / `setText`）。这是之前两次 100%+ CPU 事故的根因，
   一旦在 paint 里改了属性就会立刻引发重绘循环。
2. **卡片底图缓存成位图**。玻璃渐变 + 多层柔影很贵，动画帧只 blit。
   底图要多留一圈边，否则柔影会被裁掉。
3. **背景位图按脏区裁剪贴**。整窗位图逐帧整块贴会白烧 CPU。
4. **面积填充关掉抗锯齿**。曲线填充是一大块，关 AA 能省一半，
   而边缘本来就贴着曲线，看不出差别。
5. **曲线每两帧重绘一次**。它滚动很慢（20fps 下每帧才 0.23px），
   降成 10fps 肉眼无差别。

按上面做完，界面全动画开着时典型占用 1～2% 单核。

## 怎么量这个程序的占用（重要）

**别用耗时，用「每秒发生多少次事」。**

这台机器上同时跑着 IDE、模拟器，进程占用的抖动有 ±0.5 个百分点，
而剩下每一项优化都只有 0.1～0.2 个百分点 —— 用耗时根本分不出来，
量出来的差别全是噪声。

所以改成数事件：

| 计数器 | 位置 |
|---|---|
| `FanControl.tickCount` | 动画调度器醒了几次 |
| `Glass.Sparkline.paintCount` | 曲线真的画了几次 |
| `MetricCard.paintCount` / `RoundToggle.paintCount` | 卡片 / 按钮真的画了几次 |
| `Glass.Sparkline.repaintCount` | 申请了几次重绘 |

**「申请重绘」和「真的画了」是两回事**，能差十倍：
早先一直数的是申请次数（15 秒 160 次），实际只画了 74 次。

数错入口也会翻车：`RepaintManager.paintDirtyRegions()` **不是**每次绘制的入口，
用它数出来的是个假数。另外 **`Robot.createScreenCapture` 抓的是屏幕**，
会拍到盖在窗口上面的别的程序（那次采到的是一块黑区，结论整个作废）——
要对比像素就渲染组件树，别抓屏。

### 一次唤醒要付多少钱

实测每次唤醒约 **0.39ms**（TimerQueue 线程），而且**跟有没有活干无关**：
10fps 空转时 `animTick()` 的纯工作只要 0.0008ms，
可每次唤醒照样 0.938ms —— **99.9% 的帧是空转**。

所以优化动画的第一原则是**少醒**，不是少画：
先让每个组件报出「我下一帧什么时候要」，调度器睡到那一刻再醒，
没人要帧就把定时器停掉；窗口藏进托盘时所有组件都报「不要」。

### 看不见的东西别去取

跟「看不见的东西不申请帧」是同一个道理：

- 窗口藏进托盘时，转速、占空比、占用率**没人显示** —— 就不用去读寄存器
  （实测每次采样 8 次 IOCTL 里能省掉 6 次）
- GPU 占用率的常驻 `nvidia-smi` 也一并停掉：它每秒都在查 GPU，
  还占着一个驱动句柄，藏进托盘时这些都白费

托盘态的进程占用因此从 0.42% 降到 0.08% 单核（EDT + 原生线程直接归零）。

窗口重新显示时补一次完整采样就行。


### 托盘图标的双击不可靠，双击要自己数点击次数

AWT 的 `TrayIcon` 里「双击」对应的是 `ActionEvent`，但它在各平台并不可靠：
有的平台单击就派发，有的干脆不派发。只挂 `addActionListener` 的结果就是
「双击图标没反应」（本机实测）。

托盘图标是窗口藏起来之后**唯一**能把它叫回来的入口，少认一种手势
就等于少一条回来的路。所以两条路都留：

- `ActionListener` 照旧挂上
- 鼠标事件里自己数点击次数（`mouseClicked` + `getClickCount() >= 2`）

顺带两个坑：

- **别只认 `getButton() == BUTTON1`**：有些平台派发出来的点击事件里按钮是
  「未知」(0)，只认 BUTTON1 的话双击照样落空 —— 正是要修的那个毛病
- **窗口叫回来要提到前台**：Windows 不允许后台进程抢焦点，
  光 `toFront()` 的话窗口会被恢复出来但压在别的窗口底下，看上去像「没打开」；
  得 `setAlwaysOnTop(true)` → `toFront()` → `setAlwaysOnTop(false)`

验证方式：探针直接实例化 `FanControl`（绕开单实例锁），反射调 `hideToTray()`
退到托盘，再把托盘图标的监听器拎出来喂事件，断言窗口的 `isVisible()`
从 false 变 true —— 双击、单击、ActionListener 三条路各测一遍，
右键弹菜单也要照样能用。

### 动画的节奏要能对齐

调度器醒的次数取「谁最早要帧」。
曲线要 2 帧/秒、呼吸辉光要 3 帧/秒，两者不对齐 → 每秒醒 6 次。
把曲线的时间窗口从 60 秒拉到 120 秒（滚动速度减半、台阶不变），
它就只要跟着辉光的帧走 → **唤醒 6.1 次/秒 -> 4.5 次/秒**，
实测空闲占用降了 26%。

### 抗锯齿管线会反复重新编译（实测吃掉了 0.9 个百分点）

用 JFR（`jdk.Compilation` / `jdk.Deoptimization`）做系统级采样剖析，发现空闲时
**JIT 编译**比绘制还费：

| 项目 | 每 25 秒 |
|---|---|
| 进程 CPU | 515 ms（2.06% 单核） |
| EDT（画 + 更新原生窗口） | 234 ms |
| **JIT 编译** | **232 ms** |
| GC | 0 次 |

那 232 毫秒几乎全是 `sun.java2d.marlin.*` 和 `sun.java2d.pipe.AAShapePipe`
的 **C2 重新编译**。原因很直白：**抗锯齿的取整跟坐标的小数位有关**，
坐标每帧都带小数 → 抗锯齿管线内部的循环次数忽多忽少 → JIT 被反复去优化再编译。
`jdk.Deoptimization` 事件里的 `reason` 全是
`loop_limit_check` / `profile_predicate` / `bimorphic_or_optimized_type_check`。

定位到是谁干的：**把曲线不画了，稳态期的抗锯齿重编译直接归零** → 是曲线。
曲线每帧要描 16 段 × 2 笔（柔光带 + 主线）= 32 条抗锯齿路径。

**解法：形状只画一次，滚动靠位移拷贝。**

- 曲线渲染成位图缓存，只在有新数据（或缓动）时重建
- 滚动 = 整张位图往左挪（两次采样之间曲线的形状不变，变的只是位置）
- 位图里的横坐标仍按真实时间戳算，窗口还是「最近 120 秒」

于是描边从每秒 3.2 次降到每秒 0.7 次，**单次绘制 0.78ms → 0.05ms（19 倍）**，
像素几乎不变（最大通道差 7/255，0.49% 的像素有差异 —— 只是滚动被取整到整像素）。

配套一条：曲线的小抖动不值得一整段缓动 —— 变化不到 0.5 个百分点
（屏幕上不到 0.22 像素）时直接落到新值。

### 曲线位图的几个注意点

- **点数要固定**：固定点数 = 路径结构固定 = 抗锯齿管线的循环次数固定
- **取样本要取最新的 N 个**：取最老的会悄悄显示一段老历史，画面不会报错，
  只会慢慢变成错的 —— `TestSparkNewest` 盯的就是这个
- **滚动按整像素**：位图整张挪，只能取整到像素，曲线以 1 像素为单位移动
- **位图左侧要留余量**（`IMG_PAD`）：曲线要往左挪，得有地方挪

