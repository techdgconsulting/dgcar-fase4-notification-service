# dgcar-fase4-notification-service

Em 17/12/2026, `mvn -B -ntp clean package` passou com 18 testes, nenhum ignorado e 273/294 linhas (92,86%) cobertas. O servidor operacional habilitado por `NOTIFICATION_HEALTH_ENABLED=true` oferece `/live` e `/ready` na porta `NOTIFICATION_HEALTH_PORT`, padrão 8082. A prontidão verifica PostgreSQL e RabbitMQ; a vida verifica as threads. A indisponibilidade do banco foi testada no Kubernetes local, com recuperação sem reinício. As probes não comprovam entrega SMTP nem conectividade do Customer; veja a ADR-197.

O Notification Service é responsável pela entrega e pelo acompanhamento de notificações de status de OS e de orçamento. Sua persistência é PostgreSQL próprio, conforme as ADRs 006 e 139 do repositório de documentação.

Uma consulta interna opcional expõe o processamento e o estado de entrega de uma solicitação v2, sem retornar conteúdo ou destinatário. Ela usa `NOTIFICATION_INTERNAL_ENABLED`, `NOTIFICATION_INTERNAL_BIND`, `NOTIFICATION_INTERNAL_PORT` e `NOTIFICATION_INTERNAL_TOKEN`, conforme a ADR-229 e `openapi/notification-service.yaml`. O Billing implementa a consulta; a configuração de rede e sua validação no ambiente definitivo permanecem pendentes.

`NOTIFICATION_STATUS_BASE_URL` configura a origem pública para acrescentar um link às solicitações por cliente do tipo `STATUS_OS` que contenham um único número legível no corpo. Sem essa configuração ou em mensagens antigas sem número, o corpo é mantido. O link aponta para `/v1/ordens/numero/{numero}/status`, que exige autenticação e titularidade; a origem deve disponibilizar um fluxo autenticado adequado. Use HTTPS no ambiente definitivo. O link é incorporado antes da gravação da notificação, preservando o digest da mensagem recebida. Veja a ADR-220 para limites e validações pendentes.

`NOTIFICATION_CUSTOMER_BASE_URL` configura o endereço base do Customer na consulta de contato e exige `NOTIFICATION_CUSTOMER_TOKEN`. Sem a URL, `NOTIFICATION_CUSTOMER_PORT` mantém o destino local anterior. O token requer transporte e rede protegidos; consulte a ADR-010.

O Dockerfile e `k8s/deployment.yaml` preparam o worker em Kubernetes, com conexões e SMTP fornecidos por Secrets. O Deployment não possui probes de progresso dos workers. A ADR-191 registra a consulta ao Customer validada em pods separados e as limitações, inclusive ausência de validação SMTP real.

## Núcleo implementado

`NotificacaoRepository` registra solicitações com identificador UUID, aceita repetições idênticas e rejeita conteúdo conflitante. O processamento seleciona uma solicitação elegível por vez, sob bloqueio transacional, e invoca a porta `Entregador`. Cada tentativa concluída registra sucesso ou falha; falhas são reagendadas com atraso exponencial até o limite configurado no construtor, quando passam ao estado `FALHOU`. Interrupções preservam a solicitação pendente.

O envio ocorre dentro da transação que mantém o bloqueio da notificação. Se o destinatário aceitar a mensagem e o processo falhar antes do commit, ela poderá ser enviada novamente; a entrega não é exatamente uma vez. O histórico não armazena detalhes das exceções.

## Recepção por RabbitMQ

O consumidor declara a exchange `dgcar.comandos.v1`, a rota `notification.enviar.v1` e a fila `notification.enviar.comandos.v1`. Recebe `SolicitarNotificacao` v1 com `messageId`, `occurredAt`, `correlationId`, `osId` e payload contendo `notificationId`, `tipo`, `destinatario`, `assunto` e `corpo`. A inbox e a notificação são confirmadas juntas no PostgreSQL antes do reconhecimento no broker. Repetições idênticas são idempotentes; identificadores reutilizados com conteúdo divergente são rejeitados.

Mensagens inválidas ou conflitantes seguem para `notification.enviar.falhas.v1` com motivo genérico e tamanho, sem o conteúdo original. O produtor precisa reenviar a solicitação corrigida; uma quarentena que permita recuperação segura ainda não está implementada. Falhas técnicas mantêm o comando original para reentrega. A ADR-140 detalha o contrato e as limitações.

`SolicitarNotificacao` v2 usa o mesmo envelope e substitui `destinatario` por `clienteId` no payload. A solicitação é persistida antes do reconhecimento no RabbitMQ e um processador independente consulta o contato atual no Customer em loopback. Indisponibilidade ou resposta sem o e-mail obrigatório são reagendadas. A versão v1 permanece compatível. As ADRs 142 e 143 descrevem a consulta e o processamento.

## Testes locais

Requer Java 17, Maven e Docker. Execute `mvn test`; os testes criam PostgreSQL e RabbitMQ temporários, aplicam as migrations Flyway e verificam idempotência, falhas, reentrega, retentativas, limite, interrupção e concorrência. Os relatórios JaCoCo são gerados em `target/site/jacoco` e ignorados pelo Git. A suíte usa entregadores de teste e não envia e-mails reais.

Na execução local de `mvn test` em 12/12/2026, os 16 testes passaram, sem testes ignorados. O JaCoCo registrou 233 de 240 linhas (97,08%) e 197 de 278 desvios (70,86%).

## Execução

Execute `mvn package` e inicie `java -jar target/notification-service-0.1.0-SNAPSHOT.jar`. O PostgreSQL próprio e o RabbitMQ precisam estar disponíveis. Configure no ambiente:

| Variável | Uso |
|---|---|
| `NOTIFICATION_JDBC_URL`, `NOTIFICATION_DB_USER`, `NOTIFICATION_DB_PASSWORD` | Conexão e credenciais do banco próprio. |
| `NOTIFICATION_RABBIT_URI` | Conexão com RabbitMQ. |
| `NOTIFICATION_SMTP_HOST`, `NOTIFICATION_SMTP_FROM` | Servidor e remetente de e-mail. |
| `NOTIFICATION_SMTP_PORT` | Porta SMTP, padrão `587`. |
| `NOTIFICATION_SMTP_STARTTLS` | `true` por padrão; `false` somente para `127.0.0.1` ou `::1`, sem credenciais. |
| `NOTIFICATION_SMTP_USER`, `NOTIFICATION_SMTP_PASSWORD` | Credenciais opcionais, fornecidas juntas e somente com STARTTLS. |
| `NOTIFICATION_SMTP_TIMEOUT_MS` | Timeout de conexão, leitura e escrita, padrão `5000` e máximo `30000` ms. |
| `NOTIFICATION_MAX_ATTEMPTS` | Limite de tentativas, padrão `5` e máximo `100`. |
| `NOTIFICATION_IDLE_MS` | Espera entre ciclos sem trabalho ou após erro técnico, padrão `1000` e máximo `60000` ms. |
| `NOTIFICATION_CUSTOMER_PORT`, `NOTIFICATION_CUSTOMER_TOKEN` | Juntos, habilitam a resolução de contato local pela porta do Customer e sua credencial de serviço. |
| `NOTIFICATION_CUSTOMER_TIMEOUT_MS` | Tempo limite da consulta local, padrão `5000` e máximo `30000` ms. |

O processo aplica as migrations e declara as filas antes de iniciar os ciclos. A configuração SMTP não testa conectividade na inicialização; erros de entrega são reagendados. O teste integrado local utiliza um servidor SMTP simulado, que falha uma vez e depois aceita a mensagem. Não coloque credenciais no repositório ou em exemplos compartilhados.

## Limites

O serviço ainda não possui API, operação de reprocessamento ou Dockerfile. A OS produz comandos na abertura e no recebimento do orçamento gerado pelo Billing; a integração ao Customer é limitada a loopback local. A autenticação e o STARTTLS não foram validados com provedor externo. O esquema armazena destinatário e conteúdo; retenção, proteção de dados e operação segura ainda devem ser definidos. Uma aceitação SMTP não comprova leitura pelo destinatário nem entrega exatamente uma vez.
