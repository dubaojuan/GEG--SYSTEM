@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo ============================================
echo  下载 Qwen2.5-VL-3B-Instruct 模型权重
echo  来源：ModelScope（国内可访问）
echo  大小：约 7GB，保存到 models\qwen2.5-vl-3b
echo ============================================
echo.

if not exist ".venv\Scripts\python.exe" (
    echo [错误] 未找到 .venv，请先执行 install-python-deps.bat
    pause
    exit /b 1
)

echo 安装 modelscope SDK...
".venv\Scripts\python.exe" -m pip install modelscope -i https://pypi.org/simple

echo.
echo 开始下载模型（断点续传，中断后重跑本脚本即可继续）...
".venv\Scripts\python.exe" -c "from modelscope import snapshot_download; p=snapshot_download('qwen/Qwen2.5-VL-3B-Instruct', local_dir='models/qwen2.5-vl-3b'); print('下载完成:', p)"

echo.
echo ============================================
echo  完成！可运行 start-python-service.bat
echo ============================================
pause
