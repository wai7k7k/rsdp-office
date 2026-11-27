@echo off
chcp 65001 >nul
cd /d "%~dp0\frontend"
echo ==========================================
echo  主分支 - 前端服务
echo  端口: 3001
echo  分支: main
echo ==========================================
echo.
set PORT=3001
set NITRO_PORT=3001
pnpm dev