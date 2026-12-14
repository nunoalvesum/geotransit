@echo off
title GeoTransit - servidor
rem Arranca o servidor do GeoTransit (interface + consulta + gestao + suporte) em http://localhost:8080
rem Precisa do MySQL ligado, com a base que a ingestao preenche (pasta backend).
rem O servidor esta dividido em varios ficheiros (um por pacote do M2): compila primeiro, para uma pasta temporaria, e arranca depois.
cd /d "%~dp0..\.."
rem No PC, o tempo real chega pela ingestao (Camel): o servidor nao o recebe tambem, senao pedia os mesmos feeds duas vezes (e o gateway responde HTTP 429).
rem Para o servidor o receber tambem, defina TEMPO_REAL=sim antes de arrancar. No servidor online (Render) este ficheiro nao e usado.
if not defined TEMPO_REAL set "TEMPO_REAL=nao"
set "OUT=%TEMP%\geotransit-servidor"
if not exist "%OUT%" mkdir "%OUT%"
javac --release 17 -encoding UTF-8 -nowarn -cp "backend\ingestao\*" -d "%OUT%" backend\servidor\*.java
if errorlevel 1 ( echo A compilacao falhou - ver acima. & pause & exit /b 1 )
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "%OUT%;backend\ingestao\*" ServidorGeoTransit %*
pause
