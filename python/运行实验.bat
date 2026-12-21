@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo ============================================================
echo   实验：官方控制台保持「自定义模式」时，直写风扇曲线表
echo ============================================================
echo.
echo [前提] 请先在机械革命控制台里操作：
echo        性能 —> 模式选择：自定义（选中后保持不动）
echo.
rem ---------- 找一个可用的 Python 解释器 ----------
rem 1) 优先读本目录的 python-path.txt（本地文件，不提交到仓库）
rem 2) 再找 PATH 里的 python
rem 3) 再找 Windows 的 py 启动器
set "PYEXE="
set "PYARGS="
if exist "%~dp0python-path.txt" (
    for /f "usebackq delims=" %%i in ("%~dp0python-path.txt") do set "PYEXE=%%i"
)
if not defined PYEXE (
    python --version >nul 2>&1
    if not errorlevel 1 set "PYEXE=python"
)
if not defined PYEXE (
    py -3 --version >nul 2>&1
    if not errorlevel 1 (
        set "PYEXE=py"
        set "PYARGS=-3"
    )
)
if not defined PYEXE (
    echo [错误] 没有找到可用的 Python 解释器。
    echo        解决办法一：安装 Python 3，安装时勾选 Add Python to PATH。
    echo        解决办法二：在本目录新建 python-path.txt，
    echo                    里面写上 python.exe 的完整路径（一行，例如 C:\Python\python.exe）。
    goto :done
)
echo [使用] %PYEXE% %PYARGS%
echo.
"%PYEXE%" %PYARGS% "%~dp0exp_custom.py"

:done
echo.
echo ============================================================
echo   实验结束。请把上面整段输出截图或复制发回来。
echo ============================================================
pause
