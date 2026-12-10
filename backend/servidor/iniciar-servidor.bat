@echo off
title GeoTransit - servidor
rem Arranca o servidor do GeoTransit (interface + consulta + gestao + suporte) em http://localhost:8080
rem Precisa do MySQL ligado, com a base que a ingestao preenche (pasta backend).
cd /d "%~dp0..\.."
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "backend\ingestao\*" backend\servidor\ServidorGeoTransit.java %*
pause
