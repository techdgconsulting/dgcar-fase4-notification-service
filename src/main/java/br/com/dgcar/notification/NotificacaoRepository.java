package br.com.dgcar.notification;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import javax.sql.DataSource;

/** Persistência local e processamento de notificações com entrega ao menos uma vez. */
public final class NotificacaoRepository {
    public enum Tipo { STATUS_OS, ORCAMENTO }
    public enum Resultado { VAZIA, ENVIADA, REAGENDADA, FALHOU }
    public record Notificacao(UUID id, UUID osId, Tipo tipo, String destinatario, String assunto, String corpo) {
        public Notificacao {
            Objects.requireNonNull(id); Objects.requireNonNull(osId); Objects.requireNonNull(tipo);
            validarTexto(destinatario, 254); validarTexto(assunto, 200); validarTexto(corpo, 65536);
            if (destinatario.indexOf('@') <= 0 || destinatario.endsWith("@") || destinatario.contains("\n") || destinatario.contains("\r")
                || assunto.contains("\n") || assunto.contains("\r")) throw new IllegalArgumentException("Destinatário ou assunto inválido");
        }
        private static void validarTexto(String texto, int limite) {
            if (texto == null || texto.isBlank() || texto.length() > limite) throw new IllegalArgumentException("Texto inválido");
        }
    }
    @FunctionalInterface public interface Entregador { void enviar(Notificacao notificacao) throws Exception; }
    public record Contato(String nome,String email) { public Contato { if(email==null||email.isBlank())throw new IllegalArgumentException("E-mail obrigatório"); } }
    @FunctionalInterface public interface ConsultaContato { Optional<Contato> consultar(long clienteId) throws java.io.IOException, InterruptedException; }
    public static final class Conflito extends IllegalArgumentException {
        public Conflito() { super("Identificador já utilizado para outra notificação"); }
    }

    private final DataSource banco;
    private final int limiteTentativas;
    private final LinkAcompanhamento link;

    public record EstadoEntrega(UUID mensagemId,UUID notificacaoId,UUID osId,String statusSolicitacao,String statusEntrega,int tentativas,Instant enviadaEm){}
    public EstadoEntrega consultarEntrega(UUID mensagemId)throws SQLException{
        Objects.requireNonNull(mensagemId);
        String sql="SELECT s.notification_id,s.os_id,s.status,n.status,COALESCE(n.tentativas,0),n.enviada_em FROM notification_solicitacoes_cliente s LEFT JOIN notification_notificacoes n ON n.id=s.notification_id WHERE s.message_id=?";
        try(var c=banco.getConnection();var q=c.prepareStatement(sql)){q.setObject(1,mensagemId);try(var r=q.executeQuery()){if(!r.next())return null;var enviada=r.getTimestamp(6);return new EstadoEntrega(mensagemId,r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4),r.getInt(5),enviada==null?null:enviada.toInstant());}}
    }

    public record SolicitacaoCliente(UUID mensagemId, UUID notificacaoId, String digest, UUID osId, long clienteId, Tipo tipo, String assunto, String corpo) {
        public SolicitacaoCliente {
            Objects.requireNonNull(mensagemId); Objects.requireNonNull(notificacaoId); Objects.requireNonNull(osId); Objects.requireNonNull(tipo);
            if (clienteId <= 0 || digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Solicitação inválida");
            new Notificacao(notificacaoId, osId, tipo, "validacao@exemplo.com", assunto, corpo);
        }
    }

    public void registrarSolicitacaoCliente(SolicitacaoCliente s, Instant agora) throws SQLException {
        Objects.requireNonNull(s); Objects.requireNonNull(agora);
        try (var c=banco.getConnection()) {
            c.setAutoCommit(false);
            try {
                int inseridos;
                try(var p=c.prepareStatement("INSERT INTO notification_solicitacoes_cliente(message_id,notification_id,digest,os_id,cliente_id,tipo,assunto,corpo,proxima_tentativa,criada_em) VALUES (?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING")) {
                    p.setObject(1,s.mensagemId()); p.setObject(2,s.notificacaoId()); p.setString(3,s.digest()); p.setObject(4,s.osId()); p.setLong(5,s.clienteId()); p.setString(6,s.tipo().name()); p.setString(7,s.assunto()); p.setString(8,s.corpo()); p.setTimestamp(9,Timestamp.from(agora)); p.setTimestamp(10,Timestamp.from(agora)); inseridos=p.executeUpdate();
                }
                if(inseridos==0) try(var p=c.prepareStatement("SELECT notification_id,digest FROM notification_solicitacoes_cliente WHERE message_id=?")) {
                    p.setObject(1,s.mensagemId()); try(var r=p.executeQuery()) { if(!r.next() || !s.notificacaoId().equals(r.getObject(1,UUID.class)) || !s.digest().equals(r.getString(2))) throw new Conflito(); }
                }
                c.commit();
            } catch(SQLException|RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Resolve o contato atual; falhas técnicas e ausência inválida são reagendadas. */
    public boolean resolverContatoUm(ConsultaContato consulta, Instant agora) throws SQLException, InterruptedException {
        Objects.requireNonNull(consulta); Objects.requireNonNull(agora);
        try(var c=banco.getConnection()) {
            c.setAutoCommit(false);
            try {
                UUID msg,id,os; long cliente; Tipo tipo; String assunto,corpo; int tentativas;
                try(var p=c.prepareStatement("SELECT message_id,notification_id,os_id,cliente_id,tipo,assunto,corpo,tentativas FROM notification_solicitacoes_cliente WHERE status='PENDENTE' AND proxima_tentativa<=? ORDER BY proxima_tentativa,criada_em,message_id FOR UPDATE SKIP LOCKED LIMIT 1")) {
                    p.setTimestamp(1,Timestamp.from(agora)); try(var r=p.executeQuery()) {
                        if(!r.next()){c.commit();return false;}
                        msg=r.getObject(1,UUID.class);id=r.getObject(2,UUID.class);os=r.getObject(3,UUID.class);cliente=r.getLong(4);tipo=Tipo.valueOf(r.getString(5));assunto=r.getString(6);corpo=r.getString(7);tentativas=r.getInt(8);
                    }
                }
                Optional<Contato> contato;
                try { contato=Objects.requireNonNull(consulta.consultar(cliente)); if(contato.isEmpty())throw new java.io.IOException("Contato obrigatório ausente"); }
                catch(java.io.IOException e) {
                    long atraso=Math.min(3600L,30L*(1L<<Math.min(tentativas,7)));
                    try(var p=c.prepareStatement("UPDATE notification_solicitacoes_cliente SET tentativas=LEAST(tentativas+1,1000000),proxima_tentativa=? WHERE message_id=?")){p.setTimestamp(1,Timestamp.from(agora.plusSeconds(atraso)));p.setObject(2,msg);p.executeUpdate();}
                    c.commit();return true;
                }
                var dadosContato=contato.orElseThrow();var status=EmailStatusOs.formatar(tipo,dadosContato.nome(),assunto,corpo,link.url(tipo,corpo));
                String corpoFinal=tipo==Tipo.STATUS_OS&&!status.assunto().equals(assunto)?status.corpo():link.adicionar(tipo,corpo);
                registrar(c,new Notificacao(id,os,tipo,dadosContato.email(),status.assunto(),corpoFinal),agora);
                try(var p=c.prepareStatement("UPDATE notification_solicitacoes_cliente SET status='ENCAMINHADA' WHERE message_id=?")){p.setObject(1,msg);p.executeUpdate();}
                c.commit();return true;
            } catch(SQLException|RuntimeException|InterruptedException e){c.rollback();if(e instanceof InterruptedException)Thread.currentThread().interrupt();throw e;}
        }
    }
    public NotificacaoRepository(DataSource banco, int limiteTentativas) {
        this(banco,limiteTentativas,new LinkAcompanhamento(null));
    }
    public NotificacaoRepository(DataSource banco, int limiteTentativas, LinkAcompanhamento link) {
        this.banco = Objects.requireNonNull(banco);
        if (limiteTentativas <= 0 || limiteTentativas > 100) throw new IllegalArgumentException("Limite de tentativas inválido");
        this.limiteTentativas = limiteTentativas;
        this.link=Objects.requireNonNull(link);
    }

    /** Retorna false na repetição idêntica e rejeita reuso de identificador com outro conteúdo. */
    public boolean registrar(Notificacao n, Instant agora) throws SQLException {
        Objects.requireNonNull(n); Objects.requireNonNull(agora);
        try (var c = banco.getConnection()) {
            c.setAutoCommit(false);
            try {
                boolean criada = registrar(c, n, agora); c.commit(); return criada;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Registra inbox e notificação na mesma transação, inclusive quando o ID da notificação já existe. */
    public boolean registrarMensagem(UUID mensagemId, String digest, String correlacao, Instant ocorrido, Notificacao n, Instant agora) throws SQLException {
        Objects.requireNonNull(mensagemId); Objects.requireNonNull(n); Objects.requireNonNull(agora); Objects.requireNonNull(ocorrido);
        if (digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Digest inválido");
        if (correlacao == null || correlacao.isBlank() || correlacao.length() > 128) throw new IllegalArgumentException("Correlação inválida");
        try (var c = banco.getConnection()) {
            c.setAutoCommit(false);
            try {
                boolean criada = registrar(c, n, agora);
                int inseridos;
                try (var p = c.prepareStatement("INSERT INTO notification_inbox(message_id,notificacao_id,digest,correlation_id,ocorrido_em,recebida_em) VALUES (?,?,?,?,?,?) ON CONFLICT (message_id) DO NOTHING")) {
                    p.setObject(1, mensagemId); p.setObject(2, n.id()); p.setString(3, digest); p.setString(4, correlacao); p.setTimestamp(5, Timestamp.from(ocorrido)); p.setTimestamp(6, Timestamp.from(agora)); inseridos = p.executeUpdate();
                }
                if (inseridos == 0) {
                    try (var p = c.prepareStatement("SELECT notificacao_id,digest FROM notification_inbox WHERE message_id=?")) {
                        p.setObject(1, mensagemId); try (var r = p.executeQuery()) {
                            if (!r.next() || !n.id().equals(r.getObject(1, UUID.class)) || !digest.equals(r.getString(2))) throw new Conflito();
                        }
                    }
                }
                c.commit(); return criada;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    private static boolean registrar(Connection c, Notificacao n, Instant agora) throws SQLException {
        int inseridos;
        try (var p = c.prepareStatement("INSERT INTO notification_notificacoes(id,os_id,tipo,destinatario,assunto,corpo,status,proxima_tentativa,criada_em) VALUES (?,?,?,?,?,?,'PENDENTE',?,?) ON CONFLICT (id) DO NOTHING")) {
            p.setObject(1, n.id()); p.setObject(2, n.osId()); p.setString(3, n.tipo().name()); p.setString(4, n.destinatario());
            p.setString(5, n.assunto()); p.setString(6, n.corpo()); p.setTimestamp(7, Timestamp.from(agora)); p.setTimestamp(8, Timestamp.from(agora)); inseridos = p.executeUpdate();
        }
        if (inseridos == 0) {
            try (var p = c.prepareStatement("SELECT os_id,tipo,destinatario,assunto,corpo FROM notification_notificacoes WHERE id=?")) {
                p.setObject(1, n.id()); try (var r = p.executeQuery()) {
                    if (!r.next() || !n.osId().equals(r.getObject(1, UUID.class)) || !n.tipo().name().equals(r.getString(2))
                        || !n.destinatario().equals(r.getString(3)) || !n.assunto().equals(r.getString(4)) || !n.corpo().equals(r.getString(5))) throw new Conflito();
                }
            }
        }
        return inseridos == 1;
    }

    /** Bloqueia uma notificação durante o envio; falhas são reagendadas e registradas sem dados da exceção. */
    public Resultado processarUm(Entregador entregador, Instant agora) throws SQLException {
        Objects.requireNonNull(entregador); Objects.requireNonNull(agora);
        try (Connection c = banco.getConnection()) {
            c.setAutoCommit(false);
            try {
                Notificacao n; int tentativa;
                try (var p = c.prepareStatement("SELECT id,os_id,tipo,destinatario,assunto,corpo,tentativas FROM notification_notificacoes WHERE status='PENDENTE' AND proxima_tentativa<=? ORDER BY proxima_tentativa,criada_em,id FOR UPDATE SKIP LOCKED LIMIT 1")) {
                    p.setTimestamp(1, Timestamp.from(agora));
                    try (var r = p.executeQuery()) {
                        if (!r.next()) { c.commit(); return Resultado.VAZIA; }
                        n = new Notificacao(r.getObject(1, UUID.class), r.getObject(2, UUID.class), Tipo.valueOf(r.getString(3)), r.getString(4), r.getString(5), r.getString(6));
                        tentativa = Math.addExact(r.getInt(7), 1);
                    }
                }
                boolean enviado;
                try { entregador.enviar(n); enviado = true; }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new SQLException("Envio interrompido", e); }
                catch (Exception e) { enviado = false; }
                Resultado resultado = enviado ? Resultado.ENVIADA : tentativa >= limiteTentativas ? Resultado.FALHOU : Resultado.REAGENDADA;
                long atrasoSegundos = Math.min(3600L, 30L * (1L << Math.min(tentativa - 1, 7)));
                try (var p = c.prepareStatement("UPDATE notification_notificacoes SET status=?,tentativas=?,proxima_tentativa=?,enviada_em=? WHERE id=?")) {
                    p.setString(1, enviado ? "ENVIADA" : resultado == Resultado.FALHOU ? "FALHOU" : "PENDENTE"); p.setInt(2, tentativa);
                    p.setTimestamp(3, Timestamp.from(enviado ? agora : agora.plusSeconds(atrasoSegundos)));
                    p.setTimestamp(4, enviado ? Timestamp.from(agora) : null); p.setObject(5, n.id()); p.executeUpdate();
                }
                try (var p = c.prepareStatement("INSERT INTO notification_tentativas(notificacao_id,numero,ocorreu_em,resultado) VALUES (?,?,?,?)")) {
                    p.setObject(1, n.id()); p.setInt(2, tentativa); p.setTimestamp(3, Timestamp.from(agora)); p.setString(4, enviado ? "ENVIO" : "FALHA"); p.executeUpdate();
                }
                c.commit(); return resultado;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }
}
