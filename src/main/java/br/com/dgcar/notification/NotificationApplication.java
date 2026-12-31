package br.com.dgcar.notification;

import com.rabbitmq.client.ConnectionFactory;
import java.time.Clock;
import java.util.Map;
import org.postgresql.ds.PGSimpleDataSource;

public final class NotificationApplication {
    private NotificationApplication() {}
    public static void main(String[] args) {
        try {
            var env = System.getenv(); var banco = new PGSimpleDataSource();
            banco.setURL(obrigatoria(env, "NOTIFICATION_JDBC_URL")); banco.setUser(obrigatoria(env, "NOTIFICATION_DB_USER")); banco.setPassword(obrigatoria(env, "NOTIFICATION_DB_PASSWORD"));
            var rabbit = new ConnectionFactory(); rabbit.setUri(obrigatoria(env, "NOTIFICATION_RABBIT_URI")); rabbit.setConnectionTimeout(5000); rabbit.setHandshakeTimeout(5000);
            var smtp = new EntregadorSmtp(obrigatoria(env, "NOTIFICATION_SMTP_HOST"), numero(env, "NOTIFICATION_SMTP_PORT", 587), obrigatoria(env, "NOTIFICATION_SMTP_FROM"),
                tls(env), env.get("NOTIFICATION_SMTP_USER"), env.get("NOTIFICATION_SMTP_PASSWORD"), numero(env, "NOTIFICATION_SMTP_TIMEOUT_MS", 5000));
            var consulta=contato(env);
            var runtime = NotificationRuntime.iniciar(banco, rabbit, smtp, numero(env, "NOTIFICATION_MAX_ATTEMPTS", 5), numero(env, "NOTIFICATION_IDLE_MS", 1000), Clock.systemUTC(),
                e -> System.err.println("Falha no processamento de notificações: " + e.getClass().getSimpleName()), consulta==null?null:consulta::consultar,new LinkAcompanhamento(env.get("NOTIFICATION_STATUS_BASE_URL")));
            HealthServer health = null;ConsultaInternaNotificacao interna=null;
            try {
                if ("true".equalsIgnoreCase(env.get("NOTIFICATION_HEALTH_ENABLED"))) {
                    int porta = numero(env, "NOTIFICATION_HEALTH_PORT", 8082);
                    if (porta > 65535) throw new IllegalArgumentException("Porta inválida");
                    var dbHealth = new PGSimpleDataSource();
                    dbHealth.setURL(obrigatoria(env, "NOTIFICATION_JDBC_URL")); dbHealth.setUser(obrigatoria(env, "NOTIFICATION_DB_USER")); dbHealth.setPassword(obrigatoria(env, "NOTIFICATION_DB_PASSWORD"));
                    dbHealth.setConnectTimeout(2); dbHealth.setSocketTimeout(2);
                    var rabbitHealth = new ConnectionFactory(); rabbitHealth.setUri(obrigatoria(env, "NOTIFICATION_RABBIT_URI"));
                    rabbitHealth.setConnectionTimeout(2000); rabbitHealth.setHandshakeTimeout(2000);
                    health = HealthServer.start(porta, runtime::ativo, dbHealth, rabbitHealth);
                }
                if("true".equalsIgnoreCase(env.get("NOTIFICATION_INTERNAL_ENABLED")))interna=ConsultaInternaNotificacao.iniciar(new NotificacaoRepository(banco,numero(env,"NOTIFICATION_MAX_ATTEMPTS",5)),env.getOrDefault("NOTIFICATION_INTERNAL_BIND","127.0.0.1"),numero(env,"NOTIFICATION_INTERNAL_PORT",8084),obrigatoria(env,"NOTIFICATION_INTERNAL_TOKEN"));
            } catch (Exception e) { if(health!=null)health.close();runtime.close(); throw e; }
            var healthFinal = health;var internaFinal=interna;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (healthFinal != null) healthFinal.close();if(internaFinal!=null)internaFinal.close(); try { runtime.close(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }, "notification-shutdown"));
            System.out.println("Notification: consumidor e entregador iniciados");
        } catch (Exception e) {
            String detalhe = e instanceof IllegalArgumentException && e.getMessage() != null ? ": " + e.getMessage() : "";
            System.err.println("Falha ao iniciar Notification: " + e.getClass().getSimpleName() + detalhe);
            System.exit(1);
        }
    }
    static String obrigatoria(Map<String,String> env, String nome) {
        String valor = env.get(nome); if (valor == null || valor.isBlank()) throw new IllegalArgumentException("Configuração ausente: " + nome); return valor;
    }
    static int numero(Map<String,String> env, String nome, int padrao) {
        String valor = env.get(nome); if (valor == null || valor.isBlank()) return padrao;
        int numero = Integer.parseInt(valor); if (numero <= 0) throw new IllegalArgumentException("Configuração inválida: " + nome); return numero;
    }
    static boolean tls(Map<String,String> env) {
        String valor = env.getOrDefault("NOTIFICATION_SMTP_STARTTLS", "true");
        if ("true".equalsIgnoreCase(valor)) return true;
        if ("false".equalsIgnoreCase(valor)) return false;
        throw new IllegalArgumentException("Configuração TLS inválida");
    }
    static ConsultaContatoLocal contato(Map<String,String> env) {
        if(!env.containsKey("NOTIFICATION_CUSTOMER_PORT")&&!env.containsKey("NOTIFICATION_CUSTOMER_BASE_URL")&&!env.containsKey("NOTIFICATION_CUSTOMER_TOKEN"))return null;
        String token=obrigatoria(env,"NOTIFICATION_CUSTOMER_TOKEN");var timeout=java.time.Duration.ofMillis(numero(env,"NOTIFICATION_CUSTOMER_TIMEOUT_MS",5000));
        if(env.containsKey("NOTIFICATION_CUSTOMER_BASE_URL"))return new ConsultaContatoLocal(obrigatoria(env,"NOTIFICATION_CUSTOMER_BASE_URL"),token,timeout);
        return new ConsultaContatoLocal(Integer.parseInt(obrigatoria(env,"NOTIFICATION_CUSTOMER_PORT")),token,timeout);
    }
}
