# arrancar-kafka.ps1 - arranca o Kafka (guia, passo 2.5). Deixa esta janela aberta enquanto o GeoTransit corre.
$Host.UI.RawUI.WindowTitle = "Kafka (nao fechar)"
Set-Location C:\kafka
$env:KAFKA_HEAP_OPTS = "-Xmx1G -Xms1G"   # no Windows 11 o kafka-server-start.bat falha com 'wmic' sem isto
.\bin\windows\kafka-server-start.bat .\config\kraft\server.properties
