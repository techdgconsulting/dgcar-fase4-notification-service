package br.com.dgcar.notification;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LinkAcompanhamentoTest {
 @Test void criaLinkSomenteParaStatusComNumeroUnico(){
  var link=new LinkAcompanhamento("https://oficina.example/");String corpo="A ordem OS-2026-00012 está em execução.";
  assertTrue(link.adicionar(NotificacaoRepository.Tipo.STATUS_OS,corpo).contains("https://oficina.example/v1/ordens/numero/OS-2026-00012/status"));
  assertEquals(corpo,link.adicionar(NotificacaoRepository.Tipo.ORCAMENTO,corpo));
  assertEquals(corpo,new LinkAcompanhamento(null).adicionar(NotificacaoRepository.Tipo.STATUS_OS,corpo));
  String antigo="A ordem 15bf245a-7864-48b9-89d2-736686fa1bb2 foi entregue.";assertEquals(antigo,link.adicionar(NotificacaoRepository.Tipo.STATUS_OS,antigo));
  String ambigua="OS-2026-00012 e OS-2026-00013";assertEquals(ambigua,link.adicionar(NotificacaoRepository.Tipo.STATUS_OS,ambigua));
  String longa="x".repeat(65500)+" OS-2026-00012";assertEquals(longa,link.adicionar(NotificacaoRepository.Tipo.STATUS_OS,longa));
 }
 @Test void rejeitaOrigemInseguraOuComComponentesExtras(){
  assertThrows(IllegalArgumentException.class,()->new LinkAcompanhamento("https://user:senha@example.org"));
  assertThrows(IllegalArgumentException.class,()->new LinkAcompanhamento("https://example.org/outro"));
  assertThrows(IllegalArgumentException.class,()->new LinkAcompanhamento("https://example.org/?token=segredo"));
 }
}
