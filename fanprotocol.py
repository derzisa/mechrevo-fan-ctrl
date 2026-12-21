# -*- coding: utf-8 -*-
"""
fanprotocol.py — 机械革命 / Uniwill 平台 EC 寄存器映射与风扇协议

⚠️ 重要：下面这张表逆向自「蛟龙 16 Pro 2025」系列（AMD 平台，ITE EC + RamFan 1.5 协议）。
   旷世 G16 是 2023 年 Intel 平台机型，同属 Uniwill 代工，协议族大概率相同，
   但**寄存器地址必须先在真机上用 probe.py 验证**，不要盲信。

   验证方法见 README「五、命令行工具」中 probe.py 的用法。核心判据：
     · 0x751 读出来的值随官方控制台切换性能模式而变 → 地址对
     · 0x464/0x465 算出的 RPM 与官方控制台显示一致 → 地址对
     · 风扇强冷时 0x464/0x465 显著上升 → 确认无疑
"""

# ==========================================================================
# 1. 模式 / 控制位
# ==========================================================================
ADDR_FAN_MODE = 0x751            # 主风扇模式控制字节
ADDR_FAN_USER_SPEED = 0x787      # 手动档位寄存器（0x80=手动接管, 0x81..0x85=档位1..5）
ADDR_CUSTOM_FLAG = 0x726         # bit7 = 自定义曲线模式标志
ADDR_FAN_RESPECTIVE = 0x7C5      # bit7 = CPU/GPU 独立输出门控
ADDR_FAN_TRIGGER = 0x7C6         # bit2 = 表驱动总门（=0 则固件回退内部默认曲线）
ADDR_AP_EXIST = 0x741            # bit0 = "主机控制中心在线"标志
ADDR_CUSTOMER_MODE_LIGHT = 0x727  # bit6 = ⭐隐藏解锁位，不置位则写入的曲线不生效
ADDR_BOOST_TRIGGER = 0x768       # 写 0x04 触发强冷（仅 GCUService 可置位）
ADDR_QKEY_MODE = 0x782           # Q 键/默认模式位域（只快照，不主动改）

MODE_NORMAL = 0x00               # EC 自动
MODE_TURBO = 0x10                # 狂暴
MODE_BOOST = 0x40                # 强冷（FanBoost）
MODE_USER = 0x80                 # 用户接管

BIT_CUSTOM_FLAG = 0x80
BIT_RESPECTIVE = 0x80
BIT_TRIGGER = 0x04
BIT_AP_EXIST = 0x01
BIT_CUSTOMER_LIGHT = 0x40
BIT_BOOST = 0x40
BIT_USER_MODE = 0x80

# ==========================================================================
# 2. 曲线表区（EC RAM，每张表 16 点 × 1 字节）
#    温度点是固件内置的，不要动；我们只改「占空比」区。
# ==========================================================================
ADDR_CPU_TBL_UP0 = 0xF00         # CPU 温度上限 16 点
ADDR_CPU_TBL_DOWN0 = 0xF10       # CPU 温度下限（滞回）
ADDR_CPU_TBL_DUTY0 = 0xF20       # ⭐ CPU 占空比 16 点
ADDR_GPU_TBL_UP0 = 0xF30         # GPU 温度上限 16 点
ADDR_GPU_TBL_DOWN0 = 0xF40       # GPU 温度下限（滞回）
ADDR_GPU_TBL_DUTY0 = 0xF50       # ⭐ GPU 占空比 16 点
ADDR_TBL_STATUS1 = 0xF5D
ADDR_TBL_STATUS2 = 0xF5E
ADDR_TBL_CTRL = 0xF5F

TBL_POINTS = 16

# 占空比编码：EC 字节 = 百分比 × 2，范围 0..200（0xC8 = 200 = 100%）
DUTY_SCALE = 2
DUTY_MAX = 200

# 硬件地板：GPU 风扇低于约 25% 不转（不同机型实测值略有差异）
GPU_DUTY_FLOOR_PCT = 25

# ==========================================================================
# 3. 只读遥测
# ==========================================================================
ADDR_CPU_FAN_RPM_HI = 0x464      # CPU 风扇 RPM 高字节（大端）
ADDR_CPU_FAN_RPM_LO = 0x465
ADDR_GPU_FAN_RPM_HI = 0x46C      # GPU 风扇 RPM 高字节（大端）
ADDR_GPU_FAN_RPM_LO = 0x46D
ADDR_FAN_L_DUTY = 0x75B          # 左/CPU 当前占空比读数（0.5%/unit）
ADDR_FAN_R_DUTY = 0x75C          # 右/GPU 当前占空比读数

# 温度候选（两个逆向源给的不一致，probe 会全部打印，靠对照官方控制台判断）
TEMP_CANDIDATES = {
    "0x44C (jialong 定案 CPU)": 0x44C,
    "0x44F (jialong 定案 GPU)": 0x44F,
    "0x449 (jialong 候选)": 0x449,
    "0x1097 (FanSlider 候选 CPU)": 0x1097,
    "0x1103 (FanSlider 候选 GPU)": 0x1103,
}

# 功耗墙（只读参考）
ADDR_PL1 = 0x783
ADDR_PL2 = 0x784
ADDR_PL4 = 0x785
ADDR_TCC = 0x786

# ==========================================================================
# 4. 身份识别（用于判断机型模板是否匹配）
# ==========================================================================
ADDR_PROJECT_ID = 0x740
ADDR_SYSTEM_ID = 0x456
ADDR_ROMID = 0x771
ADDR_MODULEID = 0x7D3


# ==========================================================================
# 辅助函数
# ==========================================================================
def pct_to_raw(pct):
    """百分比 → EC 字节。"""
    return max(0, min(DUTY_MAX, int(round(pct * DUTY_SCALE))))


def raw_to_pct(raw):
    """EC 字节 → 百分比。"""
    if raw is None:
        return None
    return round(raw / DUTY_SCALE, 1)


def constant_curve(pct, points=TBL_POINTS):
    """生成「定速曲线」：所有点同值，首点强制 0。

    首点必须为 0 —— 固件把它当作「自定义表已生效」的标志位，
    非 0 会导致整张表被拒（回退内部默认曲线，风扇不跟随）。

    实际效果：温度高于 T1 时风扇恒定在 pct，等于定速。
    """
    curve = [int(pct)] * points
    curve[0] = 0
    return curve


def ramp_curve(base_pct, hot_pct, points=TBL_POINTS):
    """生成「基准 + 高温爬升」曲线：前 8 点 base，第 9 点过渡，末点 hot。"""
    curve = [int(base_pct)] * points
    curve[0] = 0
    curve[points - 2] = int(hot_pct)
    curve[points - 1] = 100
    return curve


def describe_mode_byte(v):
    if v is None:
        return "读取失败"
    table = {
        0x00: "Normal（EC 自动）",
        0x10: "Turbo（狂暴）",
        0x40: "FanBoost（强冷）",
        0x80: "用户接管，档位 0",
        0x81: "用户档位 1",
        0x82: "用户档位 2",
        0x83: "用户档位 3",
        0x84: "用户档位 4",
        0x85: "用户档位 5（满速）",
        0xA0: "User HiMode",
        0xE0: "用户接管 + 强冷位",
    }
    return table.get(v, f"0x{v:02X}")
