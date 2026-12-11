-- Avisos push (UC05): aparelhos inscritos e avisos diários já enviados.
-- O servidor cria estas tabelas sozinho ao arrancar; este script é só para quem quiser criá-las à mão.
-- Protótipo sem login: cada aparelho é um assinante anónimo; prefs = tipos de aviso que quer (estado, erros, validade).
USE geotransit;

CREATE TABLE IF NOT EXISTS push_subscricao (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  endpoint_hash     CHAR(64)     NOT NULL,     -- SHA-256 do endpoint (o endpoint pode ter até 2048 caracteres)
  endpoint          TEXT         NOT NULL,
  p256dh            VARCHAR(200) NOT NULL,
  auth              VARCHAR(64)  NOT NULL,
  user_agent        VARCHAR(300) NULL,
  prefs             JSON         NULL,
  criada_em         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  atualizada_em     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  ultimo_sucesso_em DATETIME(3)  NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_push_endpoint (endpoint_hash)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS push_enviado (
  chave       VARCHAR(120) NOT NULL,           -- ex.: validade|2026-12-16
  enviado_em  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (chave)
) ENGINE=InnoDB;
