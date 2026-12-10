# Copia a base local (contentor geotransit-mysql do docker-compose) para deploy/geotransit.sql.gz.
# Depois: git add deploy/geotransit.sql.gz; git commit; git push  ->  o Render volta a publicar com os dados novos.
Set-Location $PSScriptRoot
$destino = Join-Path $PSScriptRoot "geotransit.sql.gz"
docker exec geotransit-mysql sh -c "mysqldump -uroot -pgeotransit --databases geotransit --hex-blob --single-transaction --no-tablespaces --set-gtid-purged=OFF 2>/dev/null | gzip -9 > /tmp/gt.sql.gz"
if ($LASTEXITCODE -ne 0) { Write-Host "Falhou. O Docker e o contentor geotransit-mysql estao ligados? (docker compose up -d)"; exit 1 }
docker cp geotransit-mysql:/tmp/gt.sql.gz $destino
Write-Host ("Exportado: {0} ({1:N1} MB)" -f $destino, ((Get-Item $destino).Length / 1MB))
