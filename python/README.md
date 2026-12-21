# Python 参考实现与实验脚本

协议参考实现，比 Java 版短得多，适合**读懂协议本身**。

| 文件 | 作用 | 是否写 EC |
|---|---|---|
| `ec.py` | EC 读写底层（ctypes 调 Win32） | 取决于调用方 |
| `fanprotocol.py` | 寄存器地址表与风扇协议常量 | 否 |
| `probe.py` | 只读侦察，零风险 | **否** |
| `exp_custom.py` | 实验：自定义模式下直写曲线表 | **是** |

## 环境要求

Python 3（标准库即可，无需 pip 安装任何东西）。

## 用法

```bash
cd python

python probe.py                # 环境检查 + 关键寄存器快照
python probe.py --scan-duty    # 扫描占空比表区（只读）
python probe.py --watch        # 每 2 秒刷新，配合切换性能模式观察
```

`probe.py` **只读不写**，不会改变任何 EC 状态，可以放心跑。

`exp_custom.py` 会写曲线表，**必须先在官方控制台里切到「自定义模式」并保持不动**再运行，
且运行期间不要在官方控制台里改风扇设置。

## 运行实验.bat

双击 `运行实验.bat` 会调用 `exp_custom.py`。脚本按以下顺序自动挑选解释器：

1. 本目录下的 `python-path.txt`（写一行 `python.exe` 的完整路径；该文件已被 .gitignore 排除）
2. PATH 中的 `python`
3. Windows 的 `py -3` 启动器

三者都没有时会提示安装 Python 或创建 `python-path.txt`，不会误调用 Microsoft Store 的占位程序。
