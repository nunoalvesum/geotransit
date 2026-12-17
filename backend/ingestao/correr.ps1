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
$falhas = @()
function Retencao($topico, $ms) {
    $saida = java -cp "C:\kafka\libs\*" kafka.admin.ConfigCommand --bootstrap-server localhost:9092 --alter --entity-type topics --entity-name $topico --add-config "retention.ms=$ms" 2>&1
    if ($LASTEXITCODE -ne 0) { $script:falhas += "$topico : $(($saida | Where-Object { $_ -notmatch 'log4j' } | Select-Object -Last 1))" }
}
foreach ($t in "map.gtfs","map.temas","map.regioes","map.gtfs.validado","map.temas.validado","map.regioes.validado","map.ciclo") { Retencao $t -1 }
foreach ($t in "map.tempo-real","map.tempo-real.validado","map.estado") { Retencao $t 86400000 }
if ($falhas.Count -eq 0) { Write-Host "Kafka: retencao aplicada (dados ficam para sempre; tempo real e estado 1 dia)." }
else { Write-Host "Kafka: retencao FALHOU em:"; $falhas | ForEach-Object { Write-Host "  $_" } }

# Compilar (so demora uns segundos; java 17 ou mais recente)
if (Test-Path classes) { Remove-Item classes -Recurse -Force }
New-Item -ItemType Directory classes | Out-Null
javac --release 17 -encoding UTF-8 -cp "lib\*;mysql-connector-j-26.10.0.jar" -d classes (Get-ChildItem *.java | ForEach-Object Name)
if ($LASTEXITCODE -ne 0) { Write-Host "A compilacao falhou (ver acima)."; exit 1 }

# Camel Main: a rota "ingestao" corre importar -> validar -> gravar. "uma-vez" = uma passagem e termina; sem argumento repete de 6 em 6 horas.
$log = "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn"
if ($modo -eq "uma-vez") { java $log -cp $cp Ingestao uma-vez }
elseif ($modo -eq "tempo-real") { java $log -cp $cp Ingestao tempo-real }   # so o tempo real agora; a importacao do MAP so daqui a 6 h
else { java $log -cp $cp Ingestao }
