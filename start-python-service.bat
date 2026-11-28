@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo ============================================
echo  鲜天麻分级系统 - 真实模型推理服务
echo  GroundingDINO + SAM 零训练检测分割
echo  Qwen2.5-VL 解释（无权重时自动模板降级）
echo ============================================
echo.

set "PY=E:\Anaconda3\envs\tianma\python.exe"
if not exist "%PY%" (
    echo [错误] 未找到 Conda 环境: %PY%
    echo 请修改本脚本的 PY 变量指向含 torch2.5+cu121 的 Python。
    pause
    exit /b 1
)

echo [1/2] 检查 Python 依赖...
"%PY%" -c "import torch, fastapi, uvicorn, cv2, transformers" 2>nul
if errorlevel 1 (
    echo [错误] 依赖未齐全，请先执行: install-python-deps.bat
    pause
    exit /b 1
)

if not exist "models\grounding-dino-tiny\config.json" (
    echo [错误] 缺少 GroundingDINO 权重，请先执行: download_open_models.py
    pause
    exit /b 1
)
if not exist "models\sam-vit-base\model.safetensors" (
    echo [错误] 缺少 SAM 权重，请先执行: download_open_models.py
    pause
    exit /b 1
)

echo [2/2] 启动推理服务 (http://127.0.0.1:8000) ...
echo 首次加载模型需要几秒，看到 GroundingDINO + SAM 已加载 后即可。
echo 关闭此窗口即停止服务。
echo.
"%PY%" python_service\server.py --host 127.0.0.1 --port 8000
pause
