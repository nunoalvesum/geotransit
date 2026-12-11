#!/bin/sh
# Arranca o servidor do GeoTransit (interface + consulta + gestao + suporte) em http://localhost:8080
# Precisa do MySQL ligado, com a base que a ingestao preenche (pasta backend).
# O servidor esta dividido em varios ficheiros (um por pacote do M2): compila primeiro e arranca depois.
cd "$(dirname "$0")/../.." || exit 1
OUT="${TMPDIR:-/tmp}/geotransit-servidor"; mkdir -p "$OUT"
javac --release 17 -encoding UTF-8 -nowarn -cp "backend/ingestao/*" -d "$OUT" backend/servidor/*.java || exit 1
exec java -Dfile.encoding=UTF-8 -cp "$OUT:backend/ingestao/*" ServidorGeoTransit "$@"
