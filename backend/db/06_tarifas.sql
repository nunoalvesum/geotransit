-- Tarifas (preco do bilhete) do GTFS: fare_attributes.txt e fare_rules.txt, e a zona de cada paragem (stops.txt: zone_id).
-- So algumas redes as publicam (Braga, CIM do Cavado, Barcelos, CIM do Ave); Guimaraes e Famalicao nao.
-- Pode correr-se mais de uma vez (nao repete nada). A gravacao (MapGravar) tambem cria isto se faltar.
USE geotransit;

CREATE TABLE IF NOT EXISTS tarifa (
  versao_id   BIGINT UNSIGNED NOT NULL,
  tarifa_id   VARCHAR(64)     NOT NULL,     -- fare_id do GTFS
  preco       DECIMAL(7,2)    NOT NULL,     -- bilhete inteiro
  moeda       CHAR(3)         NOT NULL DEFAULT 'EUR',
  PRIMARY KEY (versao_id, tarifa_id),
  CONSTRAINT fk_tarifa_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- em que viagens vale cada tarifa: por rota, por zona de origem/destino ou pelas zonas por onde passa (vazio = qualquer)
CREATE TABLE IF NOT EXISTS tarifa_regra (
  versao_id   BIGINT UNSIGNED NOT NULL,
  tarifa_id   VARCHAR(64)     NOT NULL,
  rota        VARCHAR(64)     NOT NULL DEFAULT '',
  origem      VARCHAR(32)     NOT NULL DEFAULT '',
  destino     VARCHAR(32)     NOT NULL DEFAULT '',
  contem      VARCHAR(32)     NOT NULL DEFAULT '',
  PRIMARY KEY (versao_id, tarifa_id, rota, origem, destino, contem),
  CONSTRAINT fk_tarifa_regra_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- zona tarifaria de cada paragem (zone_id do GTFS); fica vazia se o GTFS nao a tiver
SET @existe = (SELECT COUNT(*) FROM information_schema.columns
               WHERE table_schema = 'geotransit' AND table_name = 'paragem' AND column_name = 'zona');
SET @sql = IF(@existe = 0, 'ALTER TABLE paragem ADD COLUMN zona VARCHAR(32) NULL AFTER nome', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
