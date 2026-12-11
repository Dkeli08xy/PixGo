@echo off
cd /d %~dp0pixgoFountend
if not exist node_modules call npm install
call npm run dev
