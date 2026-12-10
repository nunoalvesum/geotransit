-- Tracado das linhas (shapes.txt do GTFS): o percurso que o autocarro faz na estrada.
-- Sem isto, o mapa so consegue ligar as paragens em linha reta.
-- Pode correr-se mais de uma vez (nao repete nada).
USE geotransit;

CREATE TABLE IF NOT EXISTS tracado (
  versao_id   BIGINT UNSIGNED NOT NULL,
  tracado_id  VARCHAR(64)     NOT NULL,     -- shape_id do GTFS
  percurso    LINESTRING      NOT NULL SRID 4326,
  PRIMARY KEY (versao_id, tracado_id),
  CONSTRAINT fk_tracado_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- cada viagem aponta para o seu tracado (shape_id do GTFS); fica vazio se o GTFS nao o tiver
SET @existe = (SELECT COUNT(*) FROM information_schema.columns
               WHERE table_schema = 'geotransit' AND table_name = 'viagem' AND column_name = 'tracado_id');
SET @sql = IF(@existe = 0, 'ALTER TABLE viagem ADD COLUMN tracado_id VARCHAR(64) NULL AFTER destino', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
