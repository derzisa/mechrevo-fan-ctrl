# -*- coding: utf-8 -*-
"""
probe.py — 只读侦察工具（零风险）

作用：在动手控制风扇之前，先把当前机型的真实情况摸清楚。
      本脚本**只读不写**，不会改变任何 EC 状态。

用法（PowerShell / CMD）：
    python probe.py
    python probe.py --watch          # 每 2 秒刷新一次，配合切换性能模式观察
    python probe.py --scan-duty      # 扫描占空比表区（0xF20 / 0xF50）

跑完请对照官方控制台的显示，确认地址表与当前机型是否匹配。
"""

import argparse
import ctypes
import os
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import fanprotocol as P
from ec import EcAccess, EcError, is_admin


# --------------------------------------------------------------------------
# 环境检查（不碰 EC，纯 Windows 侧）
# --------------------------------------------------------------------------
def check_environment():
    print("=" * 68)
    print(" 环境检查")
    print("=" * 68)

    # 1) 管理员权限
    admin = is_admin()
    print(f" 管理员权限          : {'✓ 是' if admin else '✗ 否（必须用管理员运行！）'}")

    # 2) EC 驱动设备
    try:
        with EcAccess() as ec:
            print(f" EC 驱动设备         : ✓ {ec.device}")
            driver_ok = True
    except EcError as e:
        print(f" EC 驱动设备         : ✗ 打不开")
        print(f"    原因: {e}")
        driver_ok = False

    # 3) 官方控制中心相关进程
    procs = ["GCUService.exe", "GCUBridge.exe", "GamingCenterU.exe",
             "ControlCenter.exe", "AiStoneService.exe", "MechrevoControlCenter.exe"]
    found = []
    try:
        out = subprocess.run(["tasklist", "/FO", "CSV", "/NH"],
                             capture_output=True, text=True, timeout=15).stdout
        for p in procs:
            if p.lower() in out.lower():
                found.append(p)
    except Exception as e:
        print(f" 进程扫描            : 跳过（{e}）")
    print(f" 控制中心进程        : {', '.join(found) if found else '未发现'}")

    # 4) MQTT broker 端口 13688
    try:
        out = subprocess.run(["netstat", "-ano", "-p", "TCP"],
                             capture_output=True, text=True, timeout=15).stdout
        listening = any(":13688" in ln and "LISTENING" in ln.upper() for ln in out.splitlines())
        print(f" MQTT broker :13688  : {'✓ 正在监听（GCU 通道可用）' if listening else '✗ 未监听'}")
    except Exception as e:
        print(f" MQTT 端口检查       : 跳过（{e}）")

    print()
    return driver_ok


# --------------------------------------------------------------------------
# EC 遥测读取
# --------------------------------------------------------------------------
def dump_status(ec):
    print("=" * 68)
    print(" EC 关键寄存器快照")
    print("=" * 68)

    # --- 控制位 ---
    print("\n[控制位]")
    rows = [
        ("0x751 风扇模式", P.ADDR_FAN_MODE, P.describe_mode_byte),
        ("0x726 自定义标志", P.ADDR_CUSTOM_FLAG, lambda v: f"0x{v:02X}  bit7(自定义)={'ON' if v & 0x80 else 'off'}"),
        ("0x7C5 独立门控", P.ADDR_FAN_RESPECTIVE, lambda v: f"0x{v:02X}  bit7(独立)={'ON' if v & 0x80 else 'off'}"),
        ("0x7C6 表驱动总门", P.ADDR_FAN_TRIGGER, lambda v: f"0x{v:02X}  bit2(总门)={'ON' if v & 0x04 else 'off'}"),
        ("0x741 AP 存在位", P.ADDR_AP_EXIST, lambda v: f"0x{v:02X}  bit0={'ON' if v & 0x01 else 'off'}"),
        ("0x727 隐藏解锁位", P.ADDR_CUSTOMER_MODE_LIGHT, lambda v: f"0x{v:02X}  bit6={'ON ⭐' if v & 0x40 else 'off（写入曲线会无效）'}"),
        ("0x768 Boost 触发", P.ADDR_BOOST_TRIGGER, lambda v: f"0x{v:02X}"),
        ("0x787 手动档位", P.ADDR_FAN_USER_SPEED, lambda v: f"0x{v:02X}"),
    ]
    for label, addr, fmt in rows:
        v = ec.read(addr)
        if v is None:
            print(f"  {label:<20}: 读取失败")
        else:
            print(f"  {label:<20}: {fmt(v)}")

    # --- 遥测 ---
    print("\n[遥测]")
    cpu_rpm = ec.read_word_be(P.ADDR_CPU_FAN_RPM_HI, P.ADDR_CPU_FAN_RPM_LO)
    gpu_rpm = ec.read_word_be(P.ADDR_GPU_FAN_RPM_HI, P.ADDR_GPU_FAN_RPM_LO)
    cpu_duty = ec.read(P.ADDR_FAN_L_DUTY)
    gpu_duty = ec.read(P.ADDR_FAN_R_DUTY)
    print(f"  CPU 风扇转速        : {cpu_rpm if cpu_rpm is not None else '失败'} RPM"
          f"   (0x464/0x465)")
    print(f"  GPU 风扇转速        : {gpu_rpm if gpu_rpm is not None else '失败'} RPM"
          f"   (0x46C/0x46D)")
    print(f"  CPU 占空比读数      : {P.raw_to_pct(cpu_duty)}%  (0x75B, raw={cpu_duty})")
    print(f"  GPU 占空比读数      : {P.raw_to_pct(gpu_duty)}%  (0x75C, raw={gpu_duty})")

    print("\n[温度候选]（对照官方控制台显示的 CPU/GPU 温度，判断哪个地址对）")
    for label, addr in P.TEMP_CANDIDATES.items():
        v = ec.read(addr)
        print(f"  {label:<30}: {v if v is not None else '失败'}")

    # --- 功耗墙 ---
    print("\n[功耗墙 / 身份]（只读参考）")
    for label, addr in [("PL1", P.ADDR_PL1), ("PL2", P.ADDR_PL2),
                        ("PL4", P.ADDR_PL4), ("TCC", P.ADDR_TCC),
                        ("ProjectID", P.ADDR_PROJECT_ID),
                        ("SystemID", P.ADDR_SYSTEM_ID),
                        ("ROMID", P.ADDR_ROMID)]:
        v = ec.read(addr)
        print(f"  {label:<20}: {v if v is not None else '失败'}")


def scan_duty_tables(ec):
    """只读扫描占空比表区，观察当前曲线形状。"""
    print("\n" + "=" * 68)
    print(" 占空比表区扫描（只读）")
    print("=" * 68)
    for name, base in [("CPU (0xF20)", P.ADDR_CPU_TBL_DUTY0),
                       ("GPU (0xF50)", P.ADDR_GPU_TBL_DUTY0)]:
        vals = [ec.read(base + i) for i in range(P.TBL_POINTS)]
        pretty = " ".join(f"{v:3d}" if v is not None else " ?? " for v in vals)
        print(f"\n  {name}")
        print(f"    raw : {pretty}")
        pcts = " ".join(f"{P.raw_to_pct(v):5.1f}" if v is not None else "  ?? " for v in vals)
        print(f"    pct : {pcts}")


def verdict(ec):
    """给出地址表是否适用的初步判断。"""
    print("\n" + "=" * 68)
    print(" 诊断结论")
    print("=" * 68)
    mode = ec.read(P.ADDR_FAN_MODE)
    cpu_rpm = ec.read_word_be(P.ADDR_CPU_FAN_RPM_HI, P.ADDR_CPU_FAN_RPM_LO)

    ok = True
    if mode is None:
        print("  ✗ 0x751 读取失败 —— 驱动通道有问题，先解决权限/驱动。")
        ok = False
    elif mode in (0x00, 0x10, 0x40, 0x80, 0xA0, 0xE0) or (mode & 0x80):
        print(f"  ✓ 0x751 = 0x{mode:02X}（{P.describe_mode_byte(mode)}）—— 取值在已知模式集合内，地址很可能正确。")
    else:
        print(f"  ? 0x751 = 0x{mode:02X} —— 不在已知模式集合内，可能是不同固件版本，需人工判断。")

    if cpu_rpm is None:
        print("  ✗ 0x464/0x465 读取失败。")
        ok = False
    elif 0 < cpu_rpm < 20000:
        print(f"  ✓ CPU 转速 = {cpu_rpm} RPM —— 数值合理。请对照官方控制台确认是否一致。")
    else:
        print(f"  ? CPU 转速 = {cpu_rpm} —— 数值异常（0 或过大），地址可能不对。")

    print()
    if ok:
        print("  → 地址表看起来适用。可以继续用 java/ 下的图形工具（先读 README 的安全须知）。")
    else:
        print("  → 地址表存在疑问，先对照官方控制台核对上面的输出。")


# --------------------------------------------------------------------------
def main():
    ap = argparse.ArgumentParser(description="机械革命 EC 只读侦察工具")
    ap.add_argument("--watch", action="store_true", help="循环刷新（每 2 秒）")
    ap.add_argument("--scan-duty", action="store_true", help="扫描占空比表区")
    ap.add_argument("--interval", type=float, default=2.0, help="--watch 刷新间隔（秒）")
    args = ap.parse_args()

    driver_ok = check_environment()
    if not driver_ok:
        print("驱动打不开，后续 EC 读取无法进行。")
        print("排查：① 用管理员权限重开终端 ② 确认已安装官方控制中心（UWACPIDriver.sys）")
        sys.exit(2)

    try:
        ec = EcAccess()
    except EcError as e:
        print(f"[失败] {e}")
        sys.exit(2)

    try:
        if args.watch:
            print("按 Ctrl+C 退出。建议现在去官方控制台切换性能模式 / 点强冷，观察数值变化。\n")
            while True:
                os.system("cls")
                print(f" 刷新时间 {time.strftime('%H:%M:%S')}\n")
                dump_status(ec)
                time.sleep(args.interval)
        else:
            dump_status(ec)
            if args.scan_duty:
                scan_duty_tables(ec)
            verdict(ec)
    except KeyboardInterrupt:
        print("\n已退出。")
    finally:
        ec.close()


if __name__ == "__main__":
    main()
