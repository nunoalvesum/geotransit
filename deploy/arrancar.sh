#!/bin/sh
# Arranque no Render: MySQL (só dentro do contentor) e depois o servidor GeoTransit na porta que o Render dá.
set -e
mysqld --user=mysql --datadir=/var/lib/mysql-gt &
until mysqladmin -h127.0.0.1 -uroot -pgeotransit ping --silent 2>/dev/null; do sleep 1; done
echo "MySQL pronto."
export PORTA="${PORT:-8080}"
export GESTAO_ABERTA=sim          # protótipo sem login: a gestão fica aberta a todos
# online não corre a ingestão (nem o Kafka): o servidor faz de gateway simulado, para haver autocarros a mexer com atrasos
export SIMULADOR="${SIMULADOR:-sim}"
export GATEWAY_SIMULADO_EXCETO="${GATEWAY_SIMULADO_EXCETO:-nenhuma}"   # online não há o tempo real de Braga: simulam-se todas
cd /app
exec java -Xmx192m -Xss512k -XX:+UseSerialGC -XX:MaxMetaspaceSize=96m -XX:TieredStopAtLevel=1 \
     -Dfile.encoding=UTF-8 -cp "/app/classes:/app/mysql-connector-j.jar" ServidorGeoTransit
