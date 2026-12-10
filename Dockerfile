# GeoTransit no Render: um só contentor com o MySQL 8.0 (dados de deploy/geotransit.sql.gz) e o servidor Java.
# Para atualizar os dados online: correr a ingestão no PC, depois deploy/exportar-dados.ps1, commit e push.

# 1) compilar o servidor
FROM eclipse-temurin:17-jdk AS compilar
WORKDIR /src
COPY backend/servidor/ServidorGeoTransit.java .
COPY backend/ingestao/mysql-connector-j-26.10.0.jar mysql-connector-j.jar
RUN javac --release 17 -encoding UTF-8 -nowarn -cp mysql-connector-j.jar -d classes ServidorGeoTransit.java

# 2) MySQL 8.0 com os dados já carregados + Java 17
FROM mysql:8.0
COPY --from=eclipse-temurin:17-jre /opt/java/openjdk /opt/java
ENV JAVA_HOME=/opt/java PATH=/opt/java/bin:$PATH TZ=Europe/Lisbon
COPY deploy/mysql-pouca-memoria.cnf /etc/mysql/conf.d/zz-geotransit.cnf
COPY deploy/geotransit.sql.gz /tmp/geotransit.sql.gz
# A pasta de dados não é /var/lib/mysql porque essa é um VOLUME da imagem e perde o que se grava durante o build.
RUN set -e; mkdir -p /var/lib/mysql-gt; chown mysql:mysql /var/lib/mysql-gt; \
    mysqld --initialize-insecure --user=mysql --datadir=/var/lib/mysql-gt; \
    mysqld --user=mysql --datadir=/var/lib/mysql-gt --skip-networking --socket=/tmp/build.sock & \
    until mysqladmin -S /tmp/build.sock -uroot ping --silent 2>/dev/null; do sleep 1; done; \
    gzip -dc /tmp/geotransit.sql.gz | mysql -S /tmp/build.sock -uroot; \
    mysql -S /tmp/build.sock -uroot -e "ALTER USER 'root'@'localhost' IDENTIFIED BY 'geotransit'; CREATE USER IF NOT EXISTS 'root'@'127.0.0.1' IDENTIFIED BY 'geotransit'; GRANT ALL ON *.* TO 'root'@'127.0.0.1'; FLUSH PRIVILEGES;"; \
    mysqladmin -S /tmp/build.sock -uroot -pgeotransit shutdown; \
    sleep 2; rm /tmp/geotransit.sql.gz

WORKDIR /app
COPY --from=compilar /src/classes classes
COPY --from=compilar /src/mysql-connector-j.jar mysql-connector-j.jar
COPY frontend frontend
RUN mkdir -p backend/servidor
COPY deploy/arrancar.sh /arrancar.sh
RUN chmod +x /arrancar.sh
ENV DB_URL=jdbc:mysql://127.0.0.1:3306/geotransit DB_USER=root DB_PASS=geotransit
EXPOSE 8080
ENTRYPOINT ["/arrancar.sh"]
