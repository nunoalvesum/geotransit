# correr.ps1 - ingestao automatica:  MAP -> Kafka -> validar -> base de dados, repetida de 6 em 6 horas.
# As rotas sao do Apache Camel (Ingestao.java); o Kafka e usado pelo componente camel-kafka (bibliotecas em lib\).
# Uso (PowerShell, na pasta ingestao):   .\correr.ps1        (deixar a janela aberta; Ctrl+C para parar)
# Uma so vez, sem repetir:                .\correr.ps1 uma-vez
# Sem voltar a importar agora (demonstracao): .\correr.ps1 tempo-real
param([string]$modo = "")
Set-Location $PSScriptRoot
if (-not $env:DB_USER) { $env:DB_USER = "root" }
if (-not $env:DB_PASS) { $env:DB_PASS = "geotransit" }
$cp = "classes;lib\*;mysql-connector-j-26.10.0.jar"

# Retencao dos canais do Kafka (so muda a configuracao, nao apaga nada agora; se falhar, segue):
#  - dados que a BD pode precisar de reler para se reparar (horarios, temas, regioes): ficam para sempre
#  - tempo real e estado: so 1 dia (sao leituras que se repetem)
# Nao se usa compactacao: a chave das mensagens e a autoridade (ou autoridade|tema), por isso so ficaria a ultima e perdiam-se ficheiros.
# O Kafka pode estar no Docker (geotransit-kafka, docker-compose.yml) ou instalado em C:\kafka (ou em $env:KAFKA_HOME), como em ler-exemplos.ps1.
$kafkaDir = if ($env:KAFKA_HOME) { $env:KAFKA_HOME } else { "C:\kafka" }
$docker = $false
try { if (docker ps --filter name=geotransit-kafka --format "{{.Names}}" 2>$null) { $docker = $true } } catch { }
$falhas = @()
function Retencao($topico, $ms) {
    # pelo script do proprio Kafka (kafka-configs): a classe ConfigCommand mudou de pacote nas versoes recentes
    $a = "--bootstrap-server", "localhost:9092", "--alter", "--entity-type", "topics", "--entity-name", $topico, "--add-config", "retention.ms=$ms"
    try {
        if ($docker) { $saida = docker exec geotransit-kafka /opt/kafka/bin/kafka-configs.sh @a 2>&1 }
        else { $saida = & "$kafkaDir\bin\windows\kafka-configs.bat" @a 2>&1 }
        if ($LASTEXITCODE -ne 0) { $script:falhas += "$topico : $(($saida | Where-Object { $_ -notmatch 'log4j' } | Select-Object -Last 1))" }
    } catch { $script:falhas += "$topico : $($_.Exception.Message)" }
}
if (-not $docker -and -not (Test-Path "$kafkaDir\bin\windows\kafka-configs.bat")) {
    Write-Host "Kafka: retencao NAO aplicada (nao encontrei o Kafka nem no Docker nem em $kafkaDir; segue sem mudar a retencao)."
} else {
    foreach ($t in "map.gtfs","map.temas","map.regioes","map.gtfs.validado","map.temas.validado","map.regioes.validado","map.ciclo") { Retencao $t -1 }
    foreach ($t in "map.tempo-real","map.tempo-real.validado","map.estado") { Retencao $t 86400000 }
    if ($falhas.Count -eq 0) { Write-Host "Kafka: retencao aplicada (dados ficam para sempre; tempo real e estado 1 dia)." }
    else { Write-Host "Kafka: retencao FALHOU em:"; $falhas | ForEach-Object { Write-Host "  $_" } }
}

# Compilar (so demora uns segundos; java 17 ou mais recente)
# As replicas do TM5 (validar-gtfs, republicar-gtfs) partilham a pasta classes: nao se apaga enquanto outra replica corre,
# por isso nesses modos so se compila se algum .java for mais recente do que as classes.
$replica = $modo -in "validar-gtfs", "republicar-gtfs", "injetar-invalido"
$compilado = Test-Path classes\Ingestao.class
$novo = $compilado -and (Get-ChildItem *.java | Where-Object { $_.LastWriteTime -gt (Get-Item classes\Ingestao.class).LastWriteTime })
if (-not $replica -or -not $compilado -or $novo) {
    if (Test-Path classes) { Remove-Item classes -Recurse -Force }
    New-Item -ItemType Directory classes | Out-Null
    javac --release 17 -encoding UTF-8 -cp "lib\*;mysql-connector-j-26.10.0.jar" -d classes (Get-ChildItem *.java | ForEach-Object Name)
    if ($LASTEXITCODE -ne 0) { Write-Host "A compilacao falhou (ver acima)."; exit 1 }
}

# Camel Main: a rota "ingestao" corre importar -> validar -> gravar. "uma-vez" = uma passagem e termina; sem argumento repete de 6 em 6 horas.
$log = "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn"
if ($modo -eq "uma-vez") { java $log -cp $cp Ingestao uma-vez }
elseif ($modo -eq "validar-gtfs") { java $log -cp $cp Ingestao validar-gtfs }        # TM5: uma replica de gtfs-validar (grupo geotransit-validar-gtfs); abrir outra janela para a 2a
elseif ($modo -eq "republicar-gtfs") { java $log -cp $cp Ingestao republicar-gtfs }  # TM5: volta a por os horarios em map.gtfs (le o canal, nao vai ao MAP)
elseif ($modo -eq "injetar-invalido") { java $log -cp $cp Ingestao injetar-invalido }  # TM8: um veiculo com latitude 999 para map.tempo-real (com a ingestao a correr noutra janela)
elseif ($modo -eq "tempo-real") { java $log -cp $cp Ingestao tempo-real }   # so o tempo real agora; a importacao do MAP so daqui a 6 h
else { java $log -cp $cp Ingestao }
