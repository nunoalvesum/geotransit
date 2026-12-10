# instalar.ps1 - segue o GeoTransit_Guia_instalacao.pdf, passo a passo, num PC Windows.
# Faz sozinho o que o guia manda escrever no PowerShell. Pede ajuda so no MySQL (instalador e password do root).
# Uso: duplo clique em instalar.bat (ou: powershell -ExecutionPolicy Bypass -File .\instalar.ps1)
$ErrorActionPreference = "Continue"
trap { Write-Host "`nERRO: $_" -ForegroundColor Red; Write-Host "A instalacao parou aqui. Manda print desta janela."; break }   # os .bat do Kafka e o java escrevem avisos no stderr; os erros a serio sao verificados a mao
$raiz = $PSScriptRoot
$ingestao = Join-Path $raiz "ingestao"
$db = Join-Path $raiz "db"

function Titulo($t) { Write-Host "`n==================== $t ====================" -ForegroundColor Cyan }
function Ok($t) { Write-Host "  OK  $t" -ForegroundColor Green }
function Aviso($t) { Write-Host "  !!  $t" -ForegroundColor Yellow }
function Recarregar-Path { $env:Path = [Environment]::GetEnvironmentVariable("Path", "Machine") + ";" + [Environment]::GetEnvironmentVariable("Path", "User") }
function Porta-Aberta($p) { try { $c = New-Object Net.Sockets.TcpClient; $c.Connect("127.0.0.1", $p); $c.Close(); return $true } catch { return $false } }

# ---------------------------------------------------------------- Passo 1: Java 17 (JDK)
Titulo "Passo 1: Java 17 (JDK)"
Recarregar-Path
$temJdk = $false
try { $v = (& javac -version 2>&1) -join " "; if ($v -match "javac (\d+)") { $temJdk = [int]$Matches[1] -ge 17 } } catch {}
if ($temJdk) { Ok "JDK encontrado: $v" }
else {
    Write-Host "  A instalar o Eclipse Temurin 17 (JDK) com o winget. Aceita o pedido de permissao do Windows se aparecer."
    winget install --id EclipseAdoptium.Temurin.17.JDK -e --accept-package-agreements --accept-source-agreements
    Recarregar-Path
    $v = (& java -version 2>&1) -join " "
    if ($v -notmatch '"17') { Aviso "Confirma no fim com 'java -version' numa janela nova. Saida: $v" } else { Ok "Java instalado: $v" }
}

# ---------------------------------------------------------------- Passo 2: Kafka em C:\kafka
Titulo "Passo 2: Kafka em C:\kafka"
if (-not (Test-Path "C:\kafka\libs")) {
    # pasta temporaria (a pasta Downloads pode nao estar em $HOME, como neste PC)
    $tmp = Join-Path $env:TEMP "geotransit-kafka"
    New-Item -ItemType Directory -Force $tmp | Out-Null
    $tgz = Join-Path $tmp "kafka_2.13-3.9.1.tgz"
    if (-not (Test-Path $tgz) -or (Get-Item $tgz).Length -lt 100MB) {
        Write-Host "  A descarregar kafka_2.13-3.9.1.tgz (cerca de 120 MB) do arquivo da Apache..."
        $ProgressPreference = "SilentlyContinue"
        Invoke-WebRequest "https://archive.apache.org/dist/kafka/3.9.1/kafka_2.13-3.9.1.tgz" -OutFile $tgz -ErrorAction Stop
    }
    Push-Location $tmp
    tar -xzf kafka_2.13-3.9.1.tgz
    if ($LASTEXITCODE -ne 0) { Pop-Location; throw "Nao foi possivel extrair o Kafka." }
    Move-Item kafka_2.13-3.9.1 C:\kafka -ErrorAction Stop
    Pop-Location
    Ok "Kafka extraido para C:\kafka"
} else { Ok "C:\kafka ja existe" }

$props = "C:\kafka\config\kraft\server.properties"
$txt = Get-Content $props
if (-not ($txt -match '^log\.dirs=C:/kafka-dados$')) {
    ($txt -replace '^log\.dirs=.*$', 'log.dirs=C:/kafka-dados') | Set-Content $props -Encoding ascii
    Ok "log.dirs=C:/kafka-dados"
} else { Ok "log.dirs ja aponta para C:/kafka-dados" }

# Mensagens grandes: os GTFS validados (ex.: CIM Ave) passam 1 MB, o limite por defeito do Kafka.
# Os programas ja enviam e leem ate 32 MB; o servidor tambem tem de aceitar (senao: RecordTooLargeException).
$txt = Get-Content $props
$mudouLimite = $false
foreach ($par in @("message.max.bytes=33554432", "replica.fetch.max.bytes=33554432")) {
    $chave = $par.Split("=")[0]
    if ($txt -notcontains $par) {
        $txt = @($txt | Where-Object { $_ -notmatch "^$([regex]::Escape($chave))=" }) + $par
        $mudouLimite = $true
    }
}
if ($mudouLimite) { $txt | Set-Content $props -Encoding ascii; Ok "limite de mensagens do Kafka: 32 MB" } else { Ok "limite de mensagens do Kafka ja e 32 MB" }
if ($mudouLimite -and (Porta-Aberta 9092)) {
    Write-Host "  A reiniciar o Kafka para aplicar o novo limite..."
    Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -match "kafka\.Kafka" } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
    for ($i = 0; $i -lt 30 -and (Porta-Aberta 9092); $i++) { Start-Sleep 1 }
    Start-Sleep 3
}

if (-not (Test-Path "C:\kafka-dados\meta.properties")) {
    Push-Location C:\kafka
    $id = (& .\bin\windows\kafka-storage.bat random-uuid | Select-Object -Last 1).Trim()
    & .\bin\windows\kafka-storage.bat format -t $id -c .\config\kraft\server.properties
    Pop-Location
    Ok "armazenamento formatado (so desta vez)"
} else { Ok "armazenamento ja formatado" }

if (-not (Porta-Aberta 9092)) {
    Write-Host "  A arrancar o Kafka numa janela so para ele (deixa-a aberta)..."
    Start-Process powershell -ArgumentList '-NoExit', '-ExecutionPolicy', 'Bypass', '-File', "`"$raiz\arrancar-kafka.ps1`""
    for ($i = 0; $i -lt 60 -and -not (Porta-Aberta 9092); $i++) { Start-Sleep 2 }
}
if (Porta-Aberta 9092) { Ok "Kafka a correr em localhost:9092" } else { throw "O Kafka nao arrancou em localhost:9092. Ve a janela do Kafka." }

# ---------------------------------------------------------------- Passo 3: MySQL 8.0 e ligador JDBC
Titulo "Passo 3: MySQL 8.0 e ligador JDBC"
$mysql = Get-ChildItem "C:\Program Files\MySQL\MySQL Server 8.*\bin\mysql.exe" -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
while (-not $mysql -or -not (Porta-Aberta 3306)) {
    Aviso "O MySQL 8.0 ainda nao esta instalado ou nao esta ligado. Esta parte e contigo (guia, passo 3):"
    Write-Host "     1. Na pagina que vai abrir, descarrega mysql-installer-community-8.0.46.0.msi (o grande, ~566 MB)."
    Write-Host "     2. Escolhe Custom e junta MySQL Server 8.0 e MySQL Workbench."
    Write-Host "     3. Deixa a porta 3306 e poe a password do root como: geotransit"
    Start-Process "https://dev.mysql.com/downloads/installer/"
    Read-Host "  Quando o MySQL estiver instalado e ligado, carrega Enter"
    $mysql = Get-ChildItem "C:\Program Files\MySQL\MySQL Server 8.*\bin\mysql.exe" -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
}
Ok "MySQL em localhost:3306 ($mysql)"
if (-not $env:DB_USER) { $env:DB_USER = "root" }
if (-not $env:DB_PASS) { $env:DB_PASS = "geotransit" }
$jar = Get-ChildItem (Join-Path $ingestao "mysql-connector-j-*.jar") | Select-Object -First 1
if ($jar) { Ok "ligador JDBC: $($jar.Name)" } else { throw "Falta o mysql-connector-j-*.jar na pasta ingestao." }
if ($jar.Name -ne "mysql-connector-j-26.10.0.jar") { Aviso "O correr.ps1 espera mysql-connector-j-26.10.0.jar. Muda a linha `$cp do correr.ps1." }

# ---------------------------------------------------------------- Passo 4: Criar a base de dados (so 01 e 02)
Titulo "Passo 4: Criar a base de dados"
$env:MYSQL_PWD = $env:DB_PASS
$jaExiste = & $mysql --user=$env:DB_USER -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='geotransit' AND table_name='conjunto_versao'"
foreach ($f in "01_esquema.sql", "02_servico_excecao.sql", "04_tracados.sql") {
    if ($f -eq "01_esquema.sql" -and "$jaExiste".Trim() -eq "1") { Ok "db\$f ja tinha sido executado (a base ja tem as tabelas)"; continue }
    $caminho = (Join-Path $db $f) -replace "\\", "/"
    & $mysql --user=$env:DB_USER --default-character-set=utf8mb4 -e "source $caminho"
    if ($LASTEXITCODE -ne 0) { throw "Erro ao executar db\$f (se for 'Access denied', a password do root nao e geotransit: define `$env:DB_PASS e corre outra vez)." }
    Ok "db\$f executado"
}
$schemas = & $mysql --user=$env:DB_USER -N -e "SHOW DATABASES LIKE 'geotransit'"
if ($schemas -match "geotransit") { Ok "base geotransit existe" } else { throw "A base geotransit nao aparece." }

# ---------------------------------------------------------------- Passo 5: A pasta ingestao
Titulo "Passo 5: A pasta ingestao"
foreach ($f in "MapImportar.java", "MapValidar.java", "MapGravar.java", "MapTempoReal.java", "correr.ps1") {
    if (Test-Path (Join-Path $ingestao $f)) { Ok $f } else { throw "Falta $f na pasta ingestao." }
}
if (Test-Path (Join-Path $ingestao "caop_cavado_ave.geojson")) { Ok "caop_cavado_ave.geojson" } else { Aviso "sem caop_cavado_ave.geojson: o MapImportar descarrega os limites (~36 MB)" }

# ---------------------------------------------------------------- Passo 6: Correr uma vez e verificar
Titulo "Passo 6: Correr uma vez (teste)"
Push-Location $ingestao
& powershell -ExecutionPolicy Bypass -File .\correr.ps1 uma-vez
Pop-Location

Titulo "Ver se os dados entraram"
& $mysql --user=$env:DB_USER -t geotransit -e "SELECT a.codigo, v.tipo, v.ativa FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id WHERE v.ativa = 1 ORDER BY a.codigo, v.tipo;"
Remove-Item Env:MYSQL_PWD

Write-Host "`nSe apareceu BD CERTA. e Tudo feito., a instalacao esta pronta."
Write-Host "Para deixar a correr de 6 em 6 horas: abre o PowerShell na pasta ingestao e corre  .\correr.ps1   (Ctrl+C para parar)."
$r = Read-Host "Queres deixa-lo ja a correr de 6 em 6 horas nesta janela? (s/n)"
if ($r -eq "s") { Set-Location $ingestao; & powershell -ExecutionPolicy Bypass -File .\correr.ps1 }
