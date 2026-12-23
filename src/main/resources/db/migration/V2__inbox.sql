CREATE TABLE notification_inbox (
    message_id UUID PRIMARY KEY,
    notificacao_id UUID NOT NULL REFERENCES notification_notificacoes(id),
    digest CHAR(64) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    ocorrido_em TIMESTAMPTZ NOT NULL,
    recebida_em TIMESTAMPTZ NOT NULL
);
