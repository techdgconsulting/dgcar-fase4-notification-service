CREATE TABLE notification_solicitacoes_cliente (
    message_id UUID PRIMARY KEY,
    notification_id UUID NOT NULL UNIQUE,
    digest CHAR(64) NOT NULL,
    os_id UUID NOT NULL,
    cliente_id BIGINT NOT NULL CHECK (cliente_id > 0),
    tipo VARCHAR(32) NOT NULL CHECK (tipo IN ('STATUS_OS','ORCAMENTO')),
    assunto VARCHAR(200) NOT NULL,
    corpo TEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDENTE' CHECK (status IN ('PENDENTE','SEM_CONTATO','ENCAMINHADA')),
    tentativas INTEGER NOT NULL DEFAULT 0,
    proxima_tentativa TIMESTAMPTZ NOT NULL,
    criada_em TIMESTAMPTZ NOT NULL
);
CREATE INDEX notification_consulta_contato_idx ON notification_solicitacoes_cliente(proxima_tentativa, criada_em, message_id) WHERE status='PENDENTE';
