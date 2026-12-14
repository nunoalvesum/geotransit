-- GeoTransit - repositorio de dados (DC13: MySQL 8)
-- Realiza os 6 objetos de dados vivos do 4SRS:
--   {0a.1.1.d} dados do MAP (rotas, paragens, horarios e ultima versao importada)
--   {0a.1.4.d} dados de temas do MAP
--   {0a.2.1.d} dados de veiculos (posicao e ficha)
--   {0a.4.1.d} dados de fontes, fornecimentos, estado e erros
--   {0a.6.1.d} dados de ajuda
--   {0a.6.2.d} dados de pedidos de suporte
-- Coordenadas em SRID 4326 (WGS 84), como no GTFS. Na funcao ST_Distance_Sphere
-- e nos tipos POINT, a ordem das coordenadas e (latitude, longitude) com SRID 4326.

CREATE DATABASE IF NOT EXISTS geotransit
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE geotransit;

-- ---------------------------------------------------------------------------
-- Comum: autoridades de transporte e regioes
-- ---------------------------------------------------------------------------
CREATE TABLE autoridade (
  id          INT UNSIGNED NOT NULL AUTO_INCREMENT,
  codigo      VARCHAR(40)  NOT NULL,
  nome        VARCHAR(120) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_autoridade_codigo (codigo)
) ENGINE=InnoDB;

CREATE TABLE regiao (
  id          INT UNSIGNED NOT NULL AUTO_INCREMENT,
  nome        VARCHAR(120) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_regiao_nome (nome)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.1.1.d} e {0a.1.4.d}: versoes dos conjuntos importados do MAP (FUN-02, DC6)
-- Cada importacao cria uma versao. So uma versao por (autoridade, tipo, tema)
-- fica ativa; a ativacao so acontece depois de validar o conjunto completo e de
-- gravar os dados (ligacao P10 do pipeline).
-- ---------------------------------------------------------------------------
CREATE TABLE tema (
  id          INT UNSIGNED NOT NULL AUTO_INCREMENT,
  codigo      VARCHAR(40)  NOT NULL,   -- paragens, estacionamento, carregadores, contagens
  nome        VARCHAR(120) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tema_codigo (codigo)
) ENGINE=InnoDB;

CREATE TABLE conjunto_versao (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  autoridade_id   INT UNSIGNED NOT NULL,
  tipo            ENUM('horarios','tema') NOT NULL,
  tema_id         INT UNSIGNED NULL,           -- so quando tipo = 'tema'
  licenca         VARCHAR(200) NULL,           -- CON-01
  importada_em    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  validade_ate    DATE NULL,                   -- fim declarado do feed ou dos calendarios (FUN-11)
  ativa           TINYINT(1) NOT NULL DEFAULT 0,
  -- garante uma so versao ativa por (autoridade, tipo, tema)
  chave_ativa     VARCHAR(60) GENERATED ALWAYS AS (
                    IF(ativa = 1, CONCAT(autoridade_id, ':', tipo, ':', IFNULL(tema_id, 0)), NULL)
                  ) STORED,
  PRIMARY KEY (id),
  UNIQUE KEY uk_versao_ativa (chave_ativa),
  KEY ix_versao_autoridade (autoridade_id, tipo, tema_id, importada_em),
  CONSTRAINT fk_versao_autoridade FOREIGN KEY (autoridade_id) REFERENCES autoridade (id),
  CONSTRAINT fk_versao_tema FOREIGN KEY (tema_id) REFERENCES tema (id),
  CONSTRAINT ck_versao_tema CHECK ((tipo = 'tema' AND tema_id IS NOT NULL)
                                OR (tipo = 'horarios' AND tema_id IS NULL))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.1.1.d}: rotas, paragens e horarios (modelo GTFS)
-- ---------------------------------------------------------------------------
CREATE TABLE rota (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  versao_id    BIGINT UNSIGNED NOT NULL,
  id_externo   VARCHAR(64) NOT NULL,           -- route_id do GTFS
  nome_curto   VARCHAR(40) NULL,
  nome_longo   VARCHAR(200) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_rota (versao_id, id_externo),
  CONSTRAINT fk_rota_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE paragem (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  versao_id    BIGINT UNSIGNED NOT NULL,
  id_externo   VARCHAR(64) NOT NULL,           -- stop_id do GTFS
  nome         VARCHAR(200) NOT NULL,
  posicao      POINT NOT NULL SRID 4326,
  PRIMARY KEY (id),
  UNIQUE KEY uk_paragem (versao_id, id_externo),
  SPATIAL INDEX sx_paragem_posicao (posicao),
  CONSTRAINT fk_paragem_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE servico_calendario (
  versao_id    BIGINT UNSIGNED NOT NULL,
  servico_id   VARCHAR(64) NOT NULL,           -- service_id do GTFS
  segunda      TINYINT(1) NOT NULL, terca TINYINT(1) NOT NULL, quarta TINYINT(1) NOT NULL,
  quinta       TINYINT(1) NOT NULL, sexta TINYINT(1) NOT NULL, sabado TINYINT(1) NOT NULL,
  domingo      TINYINT(1) NOT NULL,
  data_inicio  DATE NOT NULL,
  data_fim     DATE NOT NULL,
  PRIMARY KEY (versao_id, servico_id),
  CONSTRAINT fk_servico_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE viagem (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  versao_id    BIGINT UNSIGNED NOT NULL,
  id_externo   VARCHAR(64) NOT NULL,           -- trip_id do GTFS
  rota_id      BIGINT UNSIGNED NOT NULL,
  servico_id   VARCHAR(64) NOT NULL,
  sentido      TINYINT NULL,                   -- direction_id: 0 ou 1
  destino      VARCHAR(200) NULL,              -- trip_headsign
  PRIMARY KEY (id),
  UNIQUE KEY uk_viagem (versao_id, id_externo),
  KEY ix_viagem_rota (rota_id),
  CONSTRAINT fk_viagem_rota FOREIGN KEY (rota_id) REFERENCES rota (id) ON DELETE CASCADE,
  CONSTRAINT fk_viagem_servico FOREIGN KEY (versao_id, servico_id)
    REFERENCES servico_calendario (versao_id, servico_id)
) ENGINE=InnoDB;

CREATE TABLE horario_paragem (
  viagem_id      BIGINT UNSIGNED NOT NULL,
  sequencia      SMALLINT UNSIGNED NOT NULL,   -- ordem da paragem na viagem (no sentido da rota)
  paragem_id     BIGINT UNSIGNED NOT NULL,
  hora_chegada   TIME NOT NULL,                -- TIME aceita mais de 24 h, como o GTFS
  hora_partida   TIME NOT NULL,
  PRIMARY KEY (viagem_id, sequencia),
  KEY ix_horario_paragem (paragem_id, hora_partida),
  CONSTRAINT fk_horario_viagem FOREIGN KEY (viagem_id) REFERENCES viagem (id) ON DELETE CASCADE,
  CONSTRAINT fk_horario_paragem FOREIGN KEY (paragem_id) REFERENCES paragem (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- Regioes que cada rota e paragem servem (FUN-03, regra 5.4: uma rota serve a
-- regiao se tiver pelo menos uma paragem dentro dos seus limites).
CREATE TABLE paragem_regiao (
  paragem_id  BIGINT UNSIGNED NOT NULL,
  regiao_id   INT UNSIGNED NOT NULL,
  PRIMARY KEY (paragem_id, regiao_id),
  KEY ix_paragem_regiao_regiao (regiao_id),
  CONSTRAINT fk_pr_paragem FOREIGN KEY (paragem_id) REFERENCES paragem (id) ON DELETE CASCADE,
  CONSTRAINT fk_pr_regiao FOREIGN KEY (regiao_id) REFERENCES regiao (id)
) ENGINE=InnoDB;

CREATE TABLE rota_regiao (
  rota_id     BIGINT UNSIGNED NOT NULL,
  regiao_id   INT UNSIGNED NOT NULL,
  PRIMARY KEY (rota_id, regiao_id),
  KEY ix_rota_regiao_regiao (regiao_id),
  CONSTRAINT fk_rr_rota FOREIGN KEY (rota_id) REFERENCES rota (id) ON DELETE CASCADE,
  CONSTRAINT fk_rr_regiao FOREIGN KEY (regiao_id) REFERENCES regiao (id)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.1.4.d}: pontos de cada tema (paragens, estacionamento, carregadores, ...)
-- As paragens deste tema guardam o mesmo identificador que o 1.1 usa nos horarios.
-- ---------------------------------------------------------------------------
CREATE TABLE ponto_tema (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  versao_id    BIGINT UNSIGNED NOT NULL,
  id_externo   VARCHAR(64) NOT NULL,
  nome         VARCHAR(200) NULL,
  posicao      POINT NOT NULL SRID 4326,
  atributos    JSON NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ponto_tema (versao_id, id_externo),
  SPATIAL INDEX sx_ponto_tema_posicao (posicao),
  CONSTRAINT fk_ponto_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.4.1.d}: fontes, fornecimentos, estado e erros
-- Cada fornecimento tem uma so autoridade de origem. O estado e escrito por:
--   gestao de fontes (4.1): 'a_atualizar' ao ativar, 'desligado' ao desligar
--   validacao (4.6): 'a_atualizar' + ultima_atualizacao_valida + validade_horarios_ate
--   rececao (4.5): 'desatualizado' aos 60 s sem dados validos
--   rececao (4.5) ou importacao (4.4): 'sem_ligacao' quando a ligacao falha
-- O painel e o servico de veiculos so leem.
-- ---------------------------------------------------------------------------
CREATE TABLE fornecimento (
  id                          INT UNSIGNED NOT NULL AUTO_INCREMENT,
  autoridade_id               INT UNSIGNED NOT NULL,      -- DC11: indicada no formulario
  tipo_fonte                  ENUM('gateway','mapa','gtfs') NOT NULL,   -- 'gtfs': GTFS direto (horarios fora do MAP), ligado pelo assistente
  simulado                    TINYINT(1) NOT NULL DEFAULT 0,  -- DC7, FUN-10
  endereco                    VARCHAR(500) NULL,
  credencial_cifrada          VARBINARY(1024) NULL,       -- nunca mostrada de novo (INT-14)
  formato                     VARCHAR(40) NULL,           -- formato do gateway
  conjuntos                   JSON NULL,                  -- conjuntos do MAP a importar (FUN-01)
  periodicidade_importacao_min INT UNSIGNED NULL,
  estado                      ENUM('a_atualizar','desatualizado','sem_ligacao','desligado') NOT NULL
                                DEFAULT 'desligado',
  ultima_atualizacao_valida   DATETIME(3) NULL,
  ultimo_erro                 TEXT NULL,
  ultimo_erro_em              DATETIME(3) NULL,
  validade_horarios_ate       DATE NULL,                  -- FUN-11, regra 5.3
  criado_em                   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY ix_fornecimento_autoridade (autoridade_id),
  KEY ix_fornecimento_estado (estado, ultima_atualizacao_valida),
  CONSTRAINT fk_fornecimento_autoridade FOREIGN KEY (autoridade_id) REFERENCES autoridade (id),
  CONSTRAINT ck_fornecimento_mapa CHECK (tipo_fonte = 'gateway' OR simulado = 0)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.2.1.d}: ultima posicao de cada veiculo (FUN-09)
-- ---------------------------------------------------------------------------
CREATE TABLE veiculo_posicao (
  fornecimento_id      INT UNSIGNED NOT NULL,
  veiculo_id           VARCHAR(64) NOT NULL,
  rota_id_externo      VARCHAR(64) NULL,
  viagem_id_externo    VARCHAR(64) NULL,
  proxima_paragem_id_externo VARCHAR(64) NULL,
  posicao              POINT NOT NULL SRID 4326,
  tipo                 ENUM('planeado','observado','simulado') NOT NULL,
  atraso_s             INT NULL,                          -- so com dados observados (INT-06)
  atualizada_em        DATETIME(3) NOT NULL,
  PRIMARY KEY (fornecimento_id, veiculo_id),
  KEY ix_posicao_rota (rota_id_externo),
  CONSTRAINT fk_posicao_fornecimento FOREIGN KEY (fornecimento_id) REFERENCES fornecimento (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.6.1.d}: ajuda (portugues e ingles, USA-05)
-- ---------------------------------------------------------------------------
CREATE TABLE ajuda_conteudo (
  id        INT UNSIGNED NOT NULL AUTO_INCREMENT,
  tipo      ENUM('guia','faq','contacto') NOT NULL,
  tema      VARCHAR(80) NULL,
  idioma    ENUM('pt','en') NOT NULL,
  titulo    VARCHAR(200) NOT NULL,
  texto     TEXT NOT NULL,
  ordem     SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY ix_ajuda (idioma, tipo, tema, ordem)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- {0a.6.2.d}: pedidos de suporte (FUN-14, CON-06)
-- ---------------------------------------------------------------------------
CREATE TABLE pedido_suporte (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  numero          VARCHAR(20) NOT NULL,
  modelo          ENUM('reportar_problema','pedir_ajuda_topico') NOT NULL,
  campos          JSON NOT NULL,
  contacto_email  VARCHAR(254) NULL,       -- quem nao tem conta indica um email
  criado_em       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_pedido_numero (numero)
) ENGINE=InnoDB;
