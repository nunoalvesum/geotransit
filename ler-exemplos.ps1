# ler-exemplos.ps1 - le a ULTIMA mensagem de cada canal Kafka e guarda-a em exemplos\<canal>.json, formatada (um campo por linha)
# Uso (na pasta geotransit, com o Kafka a correr):  .\ler-exemplos.ps1
# Funciona com o Kafka do Docker (geotransit-kafka) ou com o Kafka instalado em C:\kafka (arrancar-kafka.ps1).
# Para caber no relatorio: textos longos (base64) ficam com "...", listas/objetos grandes ficam so com os 2 primeiros elementos,
# e cada exemplo tem no maximo $MAX_LINHAS linhas.
$canais = "map.tempo-real","map.tempo-real.validado","map.estado","map.rejeitados",
          "map.gtfs","map.gtfs.validado","map.temas","map.temas.validado",
          "map.regioes","map.regioes.validado","map.ciclo"
$MAX_LINHAS = 30   # limite de linhas de cada exemplo (para caber numa celula da tabela)
$kafkaDir = if ($env:KAFKA_HOME) { $env:KAFKA_HOME } else { "C:\kafka" }
$docker = $false
try { if (docker ps --filter name=geotransit-kafka --format "{{.Names}}" 2>$null) { $docker = $true } } catch { }
if (-not $docker -and -not (Test-Path "$kafkaDir\bin\windows\kafka-console-consumer.bat")) {
  Write-Host "Nao encontrei o Kafka (nem no Docker nem em $kafkaDir)." -ForegroundColor Red; exit 1
}
function Kafka($ferramenta, [string[]]$a) {
  if ($docker) { docker exec geotransit-kafka /opt/kafka/bin/$ferramenta.sh @a 2>$null }
  else { & "$kafkaDir\bin\windows\$ferramenta.bat" @a 2>$null }
}
# Encurta a mensagem: textos com mais de 60 carateres, listas com mais de 2 elementos e objetos internos com mais de 12 campos
function Encurtar($v, $nivel = 0) {
  if ($null -eq $v) { return $null }
  if ($v -is [string]) { if ($v.Length -gt 60) { return $v.Substring(0, 30) + "..." } else { return $v } }
  if ($v -is [System.Collections.IList]) {
    if ($nivel -ge 3) { return "[lista com $($v.Count) elementos]" }   # listas dentro de listas (ex.: coordenadas dos poligonos)
    $r = @(); $i = 0
    foreach ($x in $v) { if ($i -ge 2) { break }; $r += ,(Encurtar $x ($nivel + 1)); $i++ }
    if ($v.Count -gt 2) { $r += "... (mais $($v.Count - 2))" }
    return ,$r
  }
  if ($v -is [System.Management.Automation.PSCustomObject]) {
    $o = [ordered]@{}; $props = @($v.PSObject.Properties); $grande = $nivel -gt 0 -and $props.Count -gt 12; $i = 0
    foreach ($p in $props) {
      if ($grande -and $i -ge 2) { $o["..."] = "mais $($props.Count - 2)"; break }
      $o[$p.Name] = Encurtar $p.Value ($nivel + 1); $i++
    }
    return [pscustomobject]$o
  }
  return $v
}
New-Item -ItemType Directory -Force exemplos | Out-Null
foreach ($c in $canais) {
  $fim = (Kafka "kafka-get-offsets" @("--bootstrap-server","localhost:9092","--topic",$c,"--time","-1")) -join " "
  # o canal pode ter varias particoes (map.gtfs tem 4): le-se a particao com mais mensagens
  $n = 0; $part = 0
  foreach ($l in ($fim -split "\s+")) { if ($l -match ":(\d+):(\d+)$" -and [long]$Matches[2] -gt $n) { $n = [long]$Matches[2]; $part = [int]$Matches[1] } }
  if ($n -eq 0) { Set-Content -Encoding utf8 "exemplos\$c.json" ""; Write-Host "$c : vazio (ainda sem mensagens)" -ForegroundColor Yellow; continue }
  $m = Kafka "kafka-console-consumer" @("--bootstrap-server","localhost:9092","--topic",$c,"--partition",[string]$part,
        "--offset",[string]($n - 1),"--max-messages","1","--timeout-ms","20000")
  $m = ($m -join "")
  if ($m.Length -eq 0) { Write-Host "$c : nao consegui ler" -ForegroundColor Yellow; continue }
  try { $txt = Encurtar ($m | ConvertFrom-Json) | ConvertTo-Json -Depth 30 }
  catch { $txt = if ($m.Length -gt 1500) { $m.Substring(0,1500) + " ...(cortado)" } else { $m } }
  $linhas = @($txt -split "`r?`n")
  # so corta se passar bem do limite (nao corta so o "}" final)
  if ($linhas.Count -gt $MAX_LINHAS + 5) { $txt = ($linhas[0..($MAX_LINHAS - 1)] + "  ... (cortado: mais $($linhas.Count - $MAX_LINHAS) linhas)") -join "`r`n" }
  Set-Content -Encoding utf8 "exemplos\$c.json" $txt
  $v = if ($m.StartsWith('{"versao"') -and $m.Contains('"id_mensagem"')) { "com versao e id_mensagem" } elseif ($m.StartsWith('{"versao"')) { "com versao, SEM id_mensagem (mensagem antiga)" } else { "SEM versao (mensagem antiga)" }
  Write-Host "$c : ok, $v" -ForegroundColor Green
}
Write-Host "Feito. Os exemplos estao na pasta exemplos."
