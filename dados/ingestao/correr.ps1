# correr.ps1 - ingestao automatica:  MAP -> Kafka -> validar -> base de dados, repetida de 6 em 6 horas.
# Uso (PowerShell, na pasta ingestao):   .\correr.ps1        (deixar a janela aberta; Ctrl+C para parar)
# Uma so vez, sem repetir:                .\correr.ps1 uma-vez
param([string]$modo = "")
Set-Location $PSScriptRoot
if (-not $env:DB_USER) { $env:DB_USER = "root" }
if (-not $env:DB_PASS) { $env:DB_PASS = "geotransit" }
$cp = "C:\kafka\libs\*;mysql-connector-j-26.10.0.jar"
$horas = 6

# Retencao dos canais do Kafka (so muda a configuracao, nao apaga nada agora; se falhar, segue):
#  - dados que a BD pode precisar de reler para se reparar (horarios, temas, regioes): ficam para sempre
#  - tempo real e estado: so 1 dia (sao leituras que se repetem)
# Nao se usa compactacao: a chave das mensagens e a autoridade (ou autoridade|tema), por isso so ficaria a ultima e perdiam-se ficheiros.
$falhas = @()
function Retencao($topico, $ms) {
    $saida = java -cp "C:\kafka\libs\*" kafka.admin.ConfigCommand --bootstrap-server localhost:9092 --alter --entity-type topics --entity-name $topico --add-config "retention.ms=$ms" 2>&1
    if ($LASTEXITCODE -ne 0) { $script:falhas += "$topico : $(($saida | Where-Object { $_ -notmatch 'log4j' } | Select-Object -Last 1))" }
}
foreach ($t in "map.gtfs","map.temas","map.regioes","map.gtfs.validado","map.temas.validado","map.regioes.validado") { Retencao $t -1 }
foreach ($t in "map.tempo-real","map.estado") { Retencao $t 86400000 }
if ($falhas.Count -eq 0) { Write-Host "Kafka: retencao aplicada (dados ficam para sempre; tempo real e estado 1 dia)." }
else { Write-Host "Kafka: retencao FALHOU em:"; $falhas | ForEach-Object { Write-Host "  $_" } }

while ($true) {
    Write-Host "`n===== $(Get-Date -Format 'dd/MM HH:mm')  1/3  MapImportar (MAP -> Kafka) ====="
    java -cp $cp MapImportar.java uma-vez
    if ($LASTEXITCODE -eq 0) {
        Write-Host "`n===== 2/3  MapValidar (validar e dar regiao) ====="
        java -cp $cp MapValidar.java
    }
    if ($LASTEXITCODE -eq 0) {
        Write-Host "`n===== 3/3  MapGravar (Kafka -> MySQL) ====="
        java -cp $cp MapGravar.java uma-vez do-inicio     # nao duplica: o que ja esta gravado e saltado
    }
    if ($LASTEXITCODE -ne 0) { Write-Host "`nUma etapa falhou (ver acima). Tento outra vez no proximo ciclo." }
    else { Write-Host "`nTudo feito." }
    if ($modo -eq "uma-vez") { break }
    Write-Host "Proxima atualizacao daqui a $horas horas ($((Get-Date).AddHours($horas).ToString('HH:mm'))). Ctrl+C para parar."
    Start-Sleep -Seconds ($horas * 3600)
}
