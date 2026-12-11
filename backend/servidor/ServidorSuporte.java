// ---- RASTREABILIDADE (M2) -----------------------------------------------------------------------------------------
// Pacote(s) (M2):  Ajuda e suporte (no: servidor de consulta)
// Papel (pattern): Layers: camada de logica (controlos)
// Objeto(s) 4SRS:  {0a.6.1.c} ajuda() le {0a.6.1.d} (tabela ajuda_conteudo); {0a.6.2.c} abrirPedido() grava {0a.6.2.d} (tabela pedido_suporte)
// UC folha (M2):   6.1, 6.2
// Requisitos:      FUN-14, CON-06, USA-05
// Decisoes:        DC13
// ----------------------------------------------------------------------------------------------------------------------
// ServidorSuporte.java - suporte (UC06)
// (parte do antigo ServidorGeoTransit.java, dividido por pacote do M2; ver docs/rastreabilidade-codigo.md)
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

class ServidorSuporte extends ServidorBase {

    // ================================================================== SUPORTE (UC06)
    static Map<String, Object> abrirPedido(Map<String, Object> b) throws SQLException {
        String texto = str(b, "texto");
        // UC06 A2: campos obrigatorios do modelo (o frontend ja avisa, o servidor confirma): descricao e email de contacto, com formato valido
        List<String> faltam = new ArrayList<>();
        if (texto.isEmpty()) faltam.add("descrição");
        if (!str(b, "email").matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) faltam.add("email de contacto");
        if (!faltam.isEmpty()) return obj("erro", "Faltam campos obrigatórios: " + String.join(", ", faltam) + ".", "campos", faltam);
        String modelo = str(b, "modelo").toLowerCase().startsWith("reportar") ? "reportar_problema" : "pedir_ajuda_topico";
        String email = str(b, "email"); if (email.length() > 254) email = email.substring(0, 254);
        try (Connection db = ligar()) {
            x(db, "INSERT INTO pedido_suporte(numero, modelo, campos, contacto_email) VALUES (UUID_SHORT(), ?, ?, ?)", modelo,
                json(obj("texto", texto, "nome", str(b, "nome"), "topico", str(b, "topic"))), email.isEmpty() ? null : email);
            long id = Long.parseLong(q(db, "SELECT LAST_INSERT_ID()").get(0)[0]);
            String numero = String.format("GT-%d-%05d", LocalDate.now(FUSO).getYear(), id);
            x(db, "UPDATE pedido_suporte SET numero = ? WHERE id = ?", numero, id);
            return obj("numero", numero);
        }
    }
    static List<Object> ajuda(String idioma) throws SQLException {
        List<Object> out = new ArrayList<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT tipo, tema, titulo, texto FROM ajuda_conteudo WHERE idioma = ? ORDER BY tipo, tema, ordem", idioma.equals("en") ? "en" : "pt"))
                out.add(obj("tipo", l[0], "tema", l[1], "titulo", l[2], "texto", l[3]));
        }
        return out;
    }


}
