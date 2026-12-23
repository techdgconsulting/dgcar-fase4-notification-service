package br.com.dgcar.notification;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfiguracaoNotificationTest {
    @Test void exigeConfiguracaoDeInicializacaoValida() {
        assertEquals("valor", NotificationApplication.obrigatoria(Map.of("A", "valor"), "A"));
        assertThrows(IllegalArgumentException.class, () -> NotificationApplication.obrigatoria(Map.of(), "A"));
        assertEquals(5, NotificationApplication.numero(Map.of(), "A", 5));
        assertEquals(7, NotificationApplication.numero(Map.of("A", "7"), "A", 5));
        assertThrows(IllegalArgumentException.class, () -> NotificationApplication.numero(Map.of("A", "0"), "A", 5));
        assertThrows(NumberFormatException.class, () -> NotificationApplication.numero(Map.of("A", "erro"), "A", 5));
        assertTrue(NotificationApplication.tls(Map.of())); assertFalse(NotificationApplication.tls(Map.of("NOTIFICATION_SMTP_STARTTLS", "false")));
        assertThrows(IllegalArgumentException.class, () -> NotificationApplication.tls(Map.of("NOTIFICATION_SMTP_STARTTLS", "sim")));
        assertNull(NotificationApplication.contato(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> NotificationApplication.contato(Map.of("NOTIFICATION_CUSTOMER_PORT","8083")));
        assertNotNull(NotificationApplication.contato(Map.of("NOTIFICATION_CUSTOMER_PORT","8083","NOTIFICATION_CUSTOMER_TOKEN","0123456789abcdefghijklmnopqrstuvwxyz")));
        assertNotNull(NotificationApplication.contato(Map.of("NOTIFICATION_CUSTOMER_BASE_URL","http://customer:8083","NOTIFICATION_CUSTOMER_TOKEN","0123456789abcdefghijklmnopqrstuvwxyz")));
        assertThrows(IllegalArgumentException.class, () -> NotificationApplication.contato(Map.of("NOTIFICATION_CUSTOMER_BASE_URL","http://customer:8083")));
    }
    @Test void exigeTlsForaDeLoopbackERejeitaCredenciaisIncompletas() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new EntregadorSmtp("smtp.example.com", 25, "x@example.com", false, null, null, 1000));
        assertThrows(IllegalArgumentException.class, () -> new EntregadorSmtp("127.0.0.1", 25, "x@example.com", false, "user", "password", 1000));
        assertThrows(IllegalArgumentException.class, () -> new EntregadorSmtp("smtp.example.com", 587, "x@example.com", true, "user", null, 1000));
        assertThrows(IllegalArgumentException.class, () -> new EntregadorSmtp("", 587, "x@example.com", true, null, null, 1000));
        assertThrows(IllegalArgumentException.class, () -> new EntregadorSmtp("smtp.example.com", 70000, "x@example.com", true, null, null, 1000));
        assertThrows(IllegalArgumentException.class, () -> new EntregadorSmtp("smtp.example.com", 587, "x@example.com", true, null, null, 0));
        assertThrows(Exception.class, () -> new EntregadorSmtp("smtp.example.com", 587, "invalido", true, null, null, 1000));
        assertNotNull(new EntregadorSmtp("smtp.example.com", 587, "x@example.com", true, "user", "password", 1000));
    }
}
