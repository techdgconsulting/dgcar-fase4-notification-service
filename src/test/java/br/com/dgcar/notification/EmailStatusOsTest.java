package br.com.dgcar.notification;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class EmailStatusOsTest {
 @ParameterizedTest
 @CsvSource({
  "RECEBIDA,Sua ordem de servico foi recebida.",
  "EM_DIAGNOSTICO,Seu veiculo esta em diagnostico.",
  "AGUARDANDO_APROVACAO,O orcamento esta aguardando aprovacao.",
  "EM_EXECUCAO,O servico foi aprovado e esta em execucao.",
  "FINALIZADA,O servico foi finalizado.",
  "AGUARDANDO_RETIRADA,Seu veiculo esta aguardando retirada.",
  "ENTREGUE,Seu veiculo foi entregue.",
  "CANCELADA,A ordem de servico foi cancelada."
 })
 void preservaConteudoLegadoPorStatus(String status,String mensagem){
  var resultado=EmailStatusOs.formatar(NotificacaoRepository.Tipo.STATUS_OS,"Maria","Atualização da OS: "+status,"A ordem OS-2026-00001 foi atualizada.","https://oficina.example/v1/ordens/numero/OS-2026-00001/status");
  assertEquals("Atualizacao da OS OS-2026-00001: "+status,resultado.assunto());
  assertTrue(resultado.corpo().contains("Ola, Maria."));assertTrue(resultado.corpo().contains("Status atual: "+status));assertTrue(resultado.corpo().contains(mensagem));
  assertTrue(resultado.corpo().contains("Voce pode consultar o acompanhamento pelo link:"));assertTrue(resultado.corpo().contains("https://oficina.example/v1/ordens/numero/OS-2026-00001/status"));
  assertTrue(resultado.corpo().contains("Este e-mail e informativo."));assertTrue(resultado.corpo().contains("Att.: Equipe Oficina DGCar"));
 }
 @Test void usaSaudacaoGenericaEDeixaOrcamentoIntacto(){
  var status=EmailStatusOs.formatar(NotificacaoRepository.Tipo.STATUS_OS," ","Atualização da OS: ENTREGUE","OS-2026-00001 entregue",null);
  assertTrue(status.corpo().contains("Ola, cliente."));assertFalse(status.corpo().contains("consulta o acompanhamento"));
  var orcamento=EmailStatusOs.formatar(NotificacaoRepository.Tipo.ORCAMENTO,"Maria","Orçamento disponível para aprovação","Links opacos",null);
  assertEquals("Orçamento disponível para aprovação",orcamento.assunto());assertEquals("Links opacos",orcamento.corpo());
 }
}
