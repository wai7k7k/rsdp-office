@echo off
chcp 65001 >nul
cd /d "%~dp0\backend"
echo ==========================================
echo  主分支 - 后端服务
echo  端口: 8082
echo  分支: main
echo ==========================================
echo.
mvn spring-boot:run