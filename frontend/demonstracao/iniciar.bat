@echo off
cd /d "%~dp0.."
set PY=
where py >nul 2>nul && set PY=py
if "%PY%"=="" (python --version >nul 2>nul && set PY=python)
if "%PY%"=="" (
  echo Python nao encontrado. A aplicacao precisa de um servidor: instale o Python (python.org)
  echo ou use backend\servidor\iniciar-servidor.bat (precisa de Java).
  pause
  exit /b
)
echo GeoTransit em http://localhost:8080  - nao feche esta janela enquanto usa a aplicacao.
start "" cmd /c "timeout /t 2 >nul & start http://localhost:8080"
%PY% -m http.server 8080
pause
