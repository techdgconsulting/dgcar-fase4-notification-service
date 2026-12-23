package br.com.dgcar.notification;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Replica o assunto e a mensagem informativa de status da Fase 3. */
final class EmailStatusOs {
    private static final Pattern NUMERO=Pattern.compile("(?<![A-Za-z0-9-])OS-[0-9]{4}-[0-9]{5,19}(?![A-Za-z0-9-])");
    private EmailStatusOs(){}
    record Conteudo(String assunto,String corpo){}
    static Conteudo formatar(NotificacaoRepository.Tipo tipo,String nome,String assunto,String corpo,String link){
        if(tipo!=NotificacaoRepository.Tipo.STATUS_OS)return new Conteudo(assunto,corpo);
        String status=assunto==null?"":assunto.substring(assunto.lastIndexOf(':')+1).trim();
        if(!status.matches("[A-Z][A-Z0-9_]{1,63}"))return new Conteudo(assunto,corpo);
        Matcher matcher=NUMERO.matcher(corpo==null?"":corpo);if(!matcher.find())return new Conteudo(assunto,corpo);String numero=matcher.group();if(matcher.find())return new Conteudo(assunto,corpo);
        String saudacao=nome==null||nome.isBlank()?"cliente":nome;
        StringBuilder texto=new StringBuilder("Ola, ").append(saudacao).append(".\n\nA Ordem de Servico ").append(numero).append(" teve uma atualizacao de status.\n\nStatus atual: ").append(status).append('\n').append(mensagem(status));
        if(link!=null)texto.append("\n\nVoce pode consultar o acompanhamento pelo link:\n").append(link);
        texto.append("\n\nEste e-mail e informativo. Em caso de duvidas, entre em contato com a oficina.\n\nAtt.: Equipe Oficina DGCar\n");
        return new Conteudo("Atualizacao da OS "+numero+": "+status,texto.toString());
    }
    private static String mensagem(String status){return switch(status){
        case "RECEBIDA"->"Sua ordem de servico foi recebida.";
        case "EM_DIAGNOSTICO"->"Seu veiculo esta em diagnostico.";
        case "AGUARDANDO_APROVACAO"->"O orcamento esta aguardando aprovacao.";
        case "EM_EXECUCAO"->"O servico foi aprovado e esta em execucao.";
        case "FINALIZADA"->"O servico foi finalizado.";
        case "AGUARDANDO_RETIRADA"->"Seu veiculo esta aguardando retirada.";
        case "ENTREGUE"->"Seu veiculo foi entregue.";
        case "CANCELADA"->"A ordem de servico foi cancelada.";
        default->"Consulte a oficina para mais detalhes sobre o andamento.";
    };}
}
