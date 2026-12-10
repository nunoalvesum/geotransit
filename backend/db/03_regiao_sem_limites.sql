-- Tira os poligonos dos concelhos da BD (a regiao e decidida na ingestao; a BD so guarda o nome e os pares paragem/rota -> regiao).
-- Correr UMA vez numa BD criada com o esquema antigo. Nao mexe em paragem_regiao nem rota_regiao.
USE geotransit;
ALTER TABLE regiao DROP INDEX sx_regiao_limites;
ALTER TABLE regiao DROP COLUMN limites;
