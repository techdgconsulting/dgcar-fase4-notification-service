package br.com.dgcar.notification;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.Objects;
import java.util.Properties;

/** Envia texto por SMTP; STARTTLS é obrigatório fora do loopback local. */
public final class EntregadorSmtp implements NotificacaoRepository.Entregador {
    private final String host, usuario, senha;
    private final int porta;
    private final InternetAddress remetente;
    private final Session sessao;

    public EntregadorSmtp(String host, int porta, String remetente, boolean startTls, String usuario, String senha, int timeoutMs) throws Exception {
        if (host == null || host.isBlank() || porta <= 0 || porta > 65535 || timeoutMs <= 0 || timeoutMs > 30000)
            throw new IllegalArgumentException("Configuração SMTP inválida");
        boolean autenticado = usuario != null && !usuario.isBlank();
        if (autenticado != (senha != null && !senha.isBlank())) throw new IllegalArgumentException("Credenciais SMTP incompletas");
        if (!startTls && (!host.equals("127.0.0.1") && !host.equals("::1") || autenticado))
            throw new IllegalArgumentException("SMTP sem TLS permitido apenas em loopback sem credenciais");
        this.remetente = new InternetAddress(Objects.requireNonNull(remetente), true); this.remetente.validate();
        if (remetente.contains("\r") || remetente.contains("\n") || remetente.indexOf('@') <= 0) throw new IllegalArgumentException("Remetente inválido");
        this.host = host; this.porta = porta; this.usuario = autenticado ? usuario : null; this.senha = autenticado ? senha : null;
        var propriedades = new Properties();
        propriedades.setProperty("mail.smtp.connectiontimeout", Integer.toString(timeoutMs));
        propriedades.setProperty("mail.smtp.timeout", Integer.toString(timeoutMs));
        propriedades.setProperty("mail.smtp.writetimeout", Integer.toString(timeoutMs));
        propriedades.setProperty("mail.smtp.starttls.enable", Boolean.toString(startTls));
        propriedades.setProperty("mail.smtp.starttls.required", Boolean.toString(startTls));
        propriedades.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        propriedades.setProperty("mail.smtp.auth", Boolean.toString(autenticado));
        this.sessao = Session.getInstance(propriedades);
    }

    @Override public void enviar(NotificacaoRepository.Notificacao notificacao) throws Exception {
        Objects.requireNonNull(notificacao);
        var destino = new InternetAddress(notificacao.destinatario(), true); destino.validate();
        var mensagem = new MimeMessage(sessao); mensagem.setFrom(remetente); mensagem.setRecipient(Message.RecipientType.TO, destino);
        mensagem.setSubject(notificacao.assunto(), "UTF-8"); mensagem.setText(notificacao.corpo(), "UTF-8"); mensagem.saveChanges();
        try (var transporte = sessao.getTransport("smtp")) {
            transporte.connect(host, porta, usuario, senha); transporte.sendMessage(mensagem, mensagem.getAllRecipients());
        }
    }
}
