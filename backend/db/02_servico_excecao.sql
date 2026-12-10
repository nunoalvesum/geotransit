-- Excecoes de calendario do GTFS (calendar_dates.txt): feriados e dias especiais.
USE geotransit;

CREATE TABLE IF NOT EXISTS servico_excecao (
  versao_id   BIGINT UNSIGNED NOT NULL,
  servico_id  VARCHAR(64)     NOT NULL,   -- service_id do GTFS
  data        DATE            NOT NULL,
  tipo        TINYINT         NOT NULL,   -- exception_type: 1 = circula nesse dia, 2 = nao circula
  PRIMARY KEY (versao_id, servico_id, data),
  CONSTRAINT fk_excecao_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;
