UPDATE notification_solicitacoes_cliente SET status='PENDENTE', proxima_tentativa=CURRENT_TIMESTAMP
WHERE status='SEM_CONTATO';
