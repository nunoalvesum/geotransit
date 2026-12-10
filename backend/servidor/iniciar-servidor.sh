#!/bin/sh
# Arranca o servidor do GeoTransit (interface + consulta + gestao + suporte) em http://localhost:8080
# Precisa do MySQL ligado, com a base que a ingestao preenche (pasta backend).
cd "$(dirname "$0")/../.." && exec java -Dfile.encoding=UTF-8 -cp "backend/ingestao/*" backend/servidor/ServidorGeoTransit.java "$@"
