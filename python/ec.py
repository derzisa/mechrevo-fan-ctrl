# -*- coding: utf-8 -*-
"""
ec.py — 机械革命 / Uniwill 平台 EC（嵌入式控制器）访问层

底层链路：
    本程序 → DeviceIoControl → UWACPIDriver.sys → ACPI EVAL(ECRR/ECRW) → EC RAM

协议依据（对官方 GCUService 的独立逆向，两个项目交叉验证）：
    · Open-Mechrevo-FanSlider   (github.com/nemoiwkryang/Open-Mechrevo-FanSlider)
    · jialong-control-protocol  (github.com/roxyyn0304/jialong-control-protocol)

IOCTL 定义：
    读 EC: 0x9C40A488   输入 = 4 字节小端地址            输出 = 4 字节, 有效值取 [0]
    写 EC: 0x9C40A48C   输入 = 8 字节 [addr:4][value:4]

⚠️ 安全红线（逆向者的血泪教训）：
    1. 多数机型需要管理员权限才能打开设备（部分机型已对普通用户开放）。
    2. 严禁把 40 字节 ACPI "AeiC"/"ECRR" 结构直接当 IOCTL 输入发出去 ——
       驱动会把输入前 4 字节当成 EC 地址，读到非法高地址 → BSOD 0xA5
       (ACPI_BIOS_ERROR)。本模块只传 4 字节 / 8 字节，不做任何其它格式。
    3. 写入前先读回原值做备份（快照地址表见 java/src/Ec.java 的 SNAPSHOT_ADDRS）。
"""

import ctypes
import sys
from ctypes import wintypes

# --------------------------------------------------------------------------
# Win32 API 绑定
# --------------------------------------------------------------------------
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

GENERIC_READ = 0x80000000
GENERIC_WRITE = 0x40000000
FILE_SHARE_READ = 0x00000001
FILE_SHARE_WRITE = 0x00000002
OPEN_EXISTING = 3
INVALID_HANDLE_VALUE = ctypes.c_void_p(-1).value

IOCTL_EC_READ = 0x9C40A488
IOCTL_EC_WRITE = 0x9C40A48C

kernel32.CreateFileW.restype = wintypes.HANDLE
kernel32.CreateFileW.argtypes = [
    wintypes.LPCWSTR, wintypes.DWORD, wintypes.DWORD, ctypes.c_void_p,
    wintypes.DWORD, wintypes.DWORD, wintypes.HANDLE,
]

kernel32.DeviceIoControl.restype = wintypes.BOOL
kernel32.DeviceIoControl.argtypes = [
    wintypes.HANDLE, wintypes.DWORD,
    ctypes.c_void_p, wintypes.DWORD,
    ctypes.c_void_p, wintypes.DWORD,
    ctypes.POINTER(wintypes.DWORD), ctypes.c_void_p,
]

kernel32.CloseHandle.restype = wintypes.BOOL
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]

# 驱动设备名。官方 UWACPIDriver.sys 绑定 ACPI\INOU0000，对外暴露这个符号链接。
# 部分机型/驱动版本可能注册为 \\.\UWACPIDriver，按顺序探测。
DEVICE_CANDIDATES = (r"\\.\ACPIDriver", r"\\.\UWACPIDriver")


class EcError(RuntimeError):
    """EC 访问失败。"""


def is_admin():
    """当前进程是否具备管理员权限。"""
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


class EcAccess:
    """EC RAM 读写句柄。用法：

        with EcAccess() as ec:
            print(ec.read(0x751))
    """

    def __init__(self, device=None):
        self.device = None
        self._handle = None
        self.last_error = None
        self._open(device)

    # -- 生命周期 ---------------------------------------------------------
    def _open(self, device=None):
        candidates = (device,) if device else DEVICE_CANDIDATES
        errors = []
        for path in candidates:
            h = kernel32.CreateFileW(
                path,
                GENERIC_READ | GENERIC_WRITE,
                FILE_SHARE_READ | FILE_SHARE_WRITE,
                None,
                OPEN_EXISTING,
                0,
                None,
            )
            if h not in (None, INVALID_HANDLE_VALUE) and h != INVALID_HANDLE_VALUE:
                self._handle = h
                self.device = path
                self.last_error = None
                return
            errors.append(f"{path} -> WinError {ctypes.get_last_error()}")
        self.last_error = "; ".join(errors)
        hint = ""
        if not is_admin():
            # 实测多数机型不需要管理员权限即可读写 EC，官方驱动已对用户开放设备；
            # 只有个别机器需要提权，这里只做提示，不当成必然原因。
            hint = "（当前不是管理员权限；部分机型需要提权才能打开设备）"
        raise EcError(
            "无法打开 EC 驱动设备" + hint + "\n  " + self.last_error
        )

    def close(self):
        if self._handle:
            kernel32.CloseHandle(self._handle)
            self._handle = None

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()
        return False

    @property
    def ready(self):
        return bool(self._handle)

    # -- 读写 -------------------------------------------------------------
    def read(self, addr):
        """读 1 字节 EC RAM。失败返回 None。"""
        if not self._handle:
            return None
        inbuf = (ctypes.c_ubyte * 4)(
            addr & 0xFF, (addr >> 8) & 0xFF, 0, 0
        )  # uint32 小端地址
        outbuf = (ctypes.c_ubyte * 4)()
        returned = wintypes.DWORD(0)
        ok = kernel32.DeviceIoControl(
            self._handle, IOCTL_EC_READ,
            ctypes.byref(inbuf), 4,
            ctypes.byref(outbuf), 4,
            ctypes.byref(returned), None,
        )
        if not ok:
            self.last_error = f"ECREAD 0x{addr:03X} 失败: WinError {ctypes.get_last_error()}"
            return None
        return outbuf[0]

    def write(self, addr, value):
        """写 1 字节 EC RAM。成功返回 True。

        ⚠️ 只在已知安全地址上调用。写后请自行回读校验。
        """
        if not self._handle:
            return False
        inbuf = (ctypes.c_ubyte * 8)(
            addr & 0xFF, (addr >> 8) & 0xFF, 0, 0,
            value & 0xFF, 0, 0, 0,
        )
        outbuf = (ctypes.c_ubyte * 4)()
        returned = wintypes.DWORD(0)
        ok = kernel32.DeviceIoControl(
            self._handle, IOCTL_EC_WRITE,
            ctypes.byref(inbuf), 8,
            ctypes.byref(outbuf), 4,
            ctypes.byref(returned), None,
        )
        if not ok:
            self.last_error = f"ECWRITE 0x{addr:03X} 失败: WinError {ctypes.get_last_error()}"
            return False
        return True

    def read_word_be(self, addr_hi, addr_lo):
        """大端 16 位读：值 = (hi << 8) | lo。用于风扇 RPM。"""
        hi = self.read(addr_hi)
        lo = self.read(addr_lo)
        if hi is None or lo is None:
            return None
        return (hi << 8) | lo

    def read_or(self, addr, mask):
        """读-改-写：置位 mask。返回 (原值, 新值)，任一失败则返回 (原值, None)。"""
        cur = self.read(addr)
        if cur is None:
            return (None, None)
        new = cur | mask
        if new == cur:
            return (cur, cur)
        ok = self.write(addr, new)
        return (cur, new if ok else None)

    def clear_bit(self, addr, mask):
        """读-改-写：清位 mask。"""
        cur = self.read(addr)
        if cur is None:
            return (None, None)
        new = cur & (~mask & 0xFF)
        if new == cur:
            return (cur, cur)
        ok = self.write(addr, new)
        return (cur, new if ok else None)


if __name__ == "__main__":
    # 自检：打印权限与驱动可用性
    print("管理员权限:", "是" if is_admin() else "否")
    try:
        with EcAccess() as ec:
            print("驱动设备:", ec.device)
            v = ec.read(0x751)
            print("0x751 (风扇模式字节) =", f"0x{v:02X}" if v is not None else "读取失败")
    except EcError as e:
        print("[失败]", e)
        sys.exit(1)
