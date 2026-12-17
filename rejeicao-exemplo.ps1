# rejeicao-exemplo.ps1 - mostra uma rejeicao real: envia para map.tempo-real uma mensagem sem feed (falta o base64),
# o Validar (rota tempo-real-validar) rejeita-a e a mensagem de erro aparece em map.rejeitados.
# Uso (na pasta geotransit, com o Kafka e a ingestao a correr):  .\rejeicao-exemplo.ps1
# Guarda tambem a rejeicao em exemplos\map.rejeitados.json.
$kafkaDir = if ($env:KAFKA_HOME) { $env:KAFKA_HOME } else { "C:\kafka" }
$docker = $false
try { if (docker ps --filter name=geotransit-kafka --format "{{.Names}}" 2>$null) { $docker = $true } } catch { }
if (-not $docker -and -not (Test-Path "$kafkaDir\bin\windows\kafka-console-producer.bat")) {
  Write-Host "Nao encontrei o Kafka (nem no Docker nem em $kafkaDir)." -ForegroundColor Red; exit 1
}
$srv = @("--bootstrap-server","localhost:9092")

# 1. Mensagem invalida: parece um feed de tempo real, mas nao traz o ficheiro (base64)
$agora = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
$msg = '{"fonte":"externa","autoridade":"teste","tipo":"veiculos","recurso":"teste de rejeicao","recebidoEm":"' + $agora + '"}'
Write-Host "1. Enviada para map.tempo-real:" -ForegroundColor Cyan
Write-Host "   $msg"
if ($docker) { $msg | docker exec -i geotransit-kafka /opt/kafka/bin/kafka-console-producer.sh @srv --topic map.tempo-real 2>$null }
else { $msg | & "$kafkaDir\bin\windows\kafka-console-producer.bat" @srv --topic map.tempo-real 2>$null }

# 2. Espera que o Validar a leia e a rejeite
Write-Host "2. A esperar pela rejeicao..." -ForegroundColor Cyan
Start-Sleep -Seconds 8

# 3. Le a ultima mensagem de map.rejeitados
function Kafka($ferramenta, [string[]]$a) {
  if ($docker) { docker exec geotransit-kafka /opt/kafka/bin/$ferramenta.sh @a 2>$null }
  else { & "$kafkaDir\bin\windows\$ferramenta.bat" @a 2>$null }
}
$fim = (Kafka "kafka-get-offsets" ($srv + @("--topic","map.rejeitados","--time","-1"))) -join " "
$n = 0; if ($fim -match ":(\d+):(\d+)") { $n = [long]$Matches[2] }
if ($n -eq 0) { Write-Host "map.rejeitados esta vazio: a ingestao esta a correr?" -ForegroundColor Red; exit 1 }
$m = (Kafka "kafka-console-consumer" ($srv + @("--topic","map.rejeitados","--partition","0","--offset",[string]($n - 1),"--max-messages","1","--timeout-ms","20000"))) -join ""
if (-not $m.Contains('"teste de rejeicao"') -and -not $m.Contains('mensagem sem feed')) {
  Write-Host "A ultima mensagem de map.rejeitados nao e a do teste (a ingestao esta a correr?). Ultima:" -ForegroundColor Yellow
}
$txt = $m | ConvertFrom-Json | ConvertTo-Json -Depth 10
Write-Host "3. Rejeicao em map.rejeitados:" -ForegroundColor Green
Write-Host $txt
New-Item -ItemType Directory -Force exemplos | Out-Null
Set-Content -Encoding utf8 "exemplos\map.rejeitados.json" $txt
