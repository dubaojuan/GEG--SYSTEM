@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo ============================================
echo  安装真实模型所需的 Python 依赖
echo  使用已验证的 Conda 环境 tianma (Python3.10 + torch2.5+cu121)
echo ============================================
echo.

set "PY=E:\Anaconda3\envs\tianma\python.exe"
if not exist "%PY%" (
    echo [错误] 未找到 Conda 环境: %PY%
    echo 请先创建: conda create -n tianma python=3.10
    pause
    exit /b 1
)

echo [1/3] 升级 pip（阿里云镜像）...
"%PY%" -m pip install --upgrade pip -i https://mirrors.aliyun.com/pypi/simple/

echo [2/3] 安装 Web / 视觉依赖（阿里云镜像）...
"%PY%" -m pip install fastapi uvicorn opencv-python numpy pillow -i https://mirrors.aliyun.com/pypi/simple/

echo [3/3] 安装 transformers 及开放词汇检测/分割依赖...
"%PY%" -m pip install "transformers>=4.49,<5" accelerate sentencepiece timm -i https://mirrors.aliyun.com/pypi/simple/

echo.
echo ============================================
echo  依赖安装完成！
echo  接下来:
echo   1) 运行 download_open_models.py 下载模型（若未下载）
echo   2) 运行 start-python-service.bat 启动推理服务
echo ============================================
pause
