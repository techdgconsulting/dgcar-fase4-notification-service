package br.com.dgcar.notification;

import java.net.URI;
import java.util.regex.Pattern;

/** Adiciona link somente quando há número legível inequívoco e origem configurada. */
public final class LinkAcompanhamento {
 private static final Pattern NUMERO=Pattern.compile("(?<![A-Za-z0-9-])OS-[0-9]{4}-[0-9]{5,19}(?![A-Za-z0-9-])");
 private final String origem;
 public LinkAcompanhamento(String base){
  if(base==null||base.isBlank()){origem=null;return;}
  URI u=URI.create(base);String caminho=u.getRawPath();
  if(!("https".equals(u.getScheme())||"http".equals(u.getScheme()))||u.getHost()==null||u.getUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||caminho==null||!caminho.isEmpty()&&!"/".equals(caminho))throw new IllegalArgumentException("Origem pública inválida");
  origem=base.endsWith("/")?base.substring(0,base.length()-1):base;
 }
 public String adicionar(NotificacaoRepository.Tipo tipo,String corpo){
  String url=url(tipo,corpo);if(url==null)return corpo;
  String resultado=corpo+"\n\nVoce pode consultar o acompanhamento pelo link:\n"+url;
  return resultado.length()<=65536?resultado:corpo;
 }
 public String url(NotificacaoRepository.Tipo tipo,String corpo){
  if(origem==null||tipo!=NotificacaoRepository.Tipo.STATUS_OS||corpo==null)return null;
  var m=NUMERO.matcher(corpo);if(!m.find())return null;String numero=m.group();if(m.find())return null;
  return origem+"/v1/ordens/numero/"+numero+"/status";
 }
}
