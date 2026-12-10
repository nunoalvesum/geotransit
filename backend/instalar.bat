@echo off
rem Instala e testa o GeoTransit seguindo o GeoTransit_Guia_instalacao.pdf
title GeoTransit - instalacao
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0instalar.ps1"
echo.
pause
