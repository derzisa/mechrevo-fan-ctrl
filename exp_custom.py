# -*- coding: utf-8 -*-
"""
exp_custom.py — 验证「官方自定义模式下直写曲线表」是否有效

实验步骤（务必按顺序）：
  1. 打开官方「机械革命控制台」
  2. 性能模式 → 自定义模式（这一步需在官方 UI 中手动完成）
  3. 保持自定义模式选中，不要动风扇曲线
  4. 运行本脚本：python exp_custom.py

脚本只做三件事：
  A. 读取并打印当前控制门（只读）
  B. 仅写入 0xF20 / 0xF50 两张占空比表（不碰任何门控）
  C. 连续 40 秒采样转速，判断是否真的生效

安全：不写模式、不写门控、不写 Boost；随时 Ctrl+C 中断。
"""

import sys
import time

sys.path.insert(0, __file__.rsplit("\\", 1)[0])
sys.path.insert(0, __file__.rsplit("/", 1)[0])

import fanprotocol as P
from ec import EcAccess

TARGET = 45  # 目标百分比，可改


def main():
    ec = EcAccess()

    print("=" * 66)
    print(" 实验：官方自定义模式下直写曲线表")
    print("=" * 66)

    mode = ec.read(P.ADDR_FAN_MODE)
    print(f"\n[步骤 A] 当前控制门（只读）")
    print(f"  0x751 模式        = 0x{mode:02X}  {P.describe_mode_byte(mode)}")
    print(f"  0x726 自定义标志  = 0x{ec.read(P.ADDR_CUSTOM_FLAG):02X}")
    print(f"  0x7C5 独立门控    = 0x{ec.read(P.ADDR_FAN_RESPECTIVE):02X}")
    print(f"  0x7C6 表驱动总门  = 0x{ec.read(P.ADDR_FAN_TRIGGER):02X}")
    print(f"  0x727 隐藏解锁位  = 0x{ec.read(P.ADDR_CUSTOMER_MODE_LIGHT):02X}")

    if mode != 0x80:
        print("\n[!] 0x751 不是 0x80（自定义模式）。")
        print("    请先在官方控制台里选中「自定义模式」，再重新运行本脚本。")
        ec.close()
        return 2

    if not (ec.read(P.ADDR_CUSTOM_FLAG) & P.BIT_CUSTOM_FLAG):
        print("\n[!] 自定义标志位未置位，官方可能尚未完成模式切换，等 2 秒重试...")
        time.sleep(2)
        print(f"    0x726 = 0x{ec.read(P.ADDR_CUSTOM_FLAG):02X}")

    print(f"\n[步骤 B] 写入曲线：CPU {TARGET}% / GPU {TARGET}%")
    print("  （只写 0xF20 / 0xF50，不碰任何门控）")
    for base, name in [(P.ADDR_CPU_TBL_DUTY0, "CPU"), (P.ADDR_GPU_TBL_DUTY0, "GPU")]:
        curve = P.constant_curve(TARGET)
        for i, pct in enumerate(curve):
            ec.write(base + i, P.pct_to_raw(pct))
        back = [ec.read(base + i) for i in range(P.TBL_POINTS)]
        print(f"  {name} 回读: {back}")

    print(f"\n[步骤 C] 连续采样 40 秒（每 4 秒一次）")
    print("  时间    CPU_RPM  GPU_RPM   CPU_duty  GPU_duty")
    start = time.time()
    for n in range(10):
        time.sleep(4 if n else 6)
        c = ec.read_word_be(P.ADDR_CPU_FAN_RPM_HI, P.ADDR_CPU_FAN_RPM_LO)
        g = ec.read_word_be(P.ADDR_GPU_FAN_RPM_HI, P.ADDR_GPU_FAN_RPM_LO)
        cd = ec.read(P.ADDR_FAN_L_DUTY)
        gd = ec.read(P.ADDR_FAN_R_DUTY)
        m = ec.read(P.ADDR_FAN_MODE)
        print(f"  {time.time()-start:5.0f}s   {c:7d}  {g:7d}   "
              f"{P.raw_to_pct(cd):6.1f}%  {P.raw_to_pct(gd):6.1f}%   mode=0x{m:02X}")

    print("\n判断方法：如果 CPU/GPU 占空比回落到 " + str(TARGET) + "% 附近并稳定，"
          "说明自定义模式下直写曲线表有效。")
    print("如果占空比被改写、或模式字节变化，说明官方服务又接管了。")

    ec.close()
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        print("\n已中断。")
        sys.exit(130)
