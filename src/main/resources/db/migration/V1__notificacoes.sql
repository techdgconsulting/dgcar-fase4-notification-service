CREATE TABLE notification_notificacoes (
    id UUID PRIMARY KEY,
    os_id UUID NOT NULL,
    tipo VARCHAR(20) NOT NULL CHECK (tipo IN ('STATUS_OS', 'ORCAMENTO')),
    destinatario VARCHAR(254) NOT NULL,
    assunto VARCHAR(200) NOT NULL,
    corpo TEXT NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDENTE', 'ENVIADA', 'FALHOU')),
    tentativas INTEGER NOT NULL DEFAULT 0 CHECK (tentativas >= 0),
    proxima_tentativa TIMESTAMPTZ NOT NULL,
    criada_em TIMESTAMPTZ NOT NULL,
    enviada_em TIMESTAMPTZ
);
CREATE INDEX notification_pendentes_idx ON notification_notificacoes (proxima_tentativa, criada_em, id) WHERE status = 'PENDENTE';
CREATE TABLE notification_tentativas (
    notificacao_id UUID NOT NULL REFERENCES notification_notificacoes(id),
    numero INTEGER NOT NULL CHECK (numero > 0),
    ocorreu_em TIMESTAMPTZ NOT NULL,
    resultado VARCHAR(6) NOT NULL CHECK (resultado IN ('ENVIO', 'FALHA')),
    PRIMARY KEY (notificacao_id, numero)
);
