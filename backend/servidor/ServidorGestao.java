// ---- RASTREABILIDADE (M2) -----------------------------------------------------------------------------------------
// Pacote(s) (M2):  Gestao de fontes (no: servidor de gestao)
// Papel (pattern): Layers: camada de logica (controlos); o teste de ligacao e sincrono e a ativacao passa pela BD (M2 8.6)
// Objeto(s) 4SRS:  {0a.4.1.c}, {0a.4.2.c}, {0a.5.1.c}
// UC folha (M2):   4.1, 4.2 (o 4.3 fundiu-se no 4.1); 5.1 (o 5.2 fundiu-se no 5.1)
// Requisitos:      FUN-07, FUN-11, USA-03, USA-04; FUN-13 e INT-05 nao se aplicam no M2
// Decisoes:        DC8, DC11, DC12, DC13
// ----------------------------------------------------------------------------------------------------------------------
// ServidorGestao.java - servidor de gestao (UC04, UC05)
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

class ServidorGestao extends ServidorBase {

    // ================================================================== SERVIDOR DE GESTÃO (UC04, UC05)
    static String estadoTexto(String e) {
        return switch (e) { case "a_atualizar" -> "a atualizar"; case "sem_ligacao" -> "sem liga\u00e7\u00e3o"; default -> e; };
    }
    static List<Object> fornecimentos() throws SQLException {
        List<Object> out = new ArrayList<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT f.id, a.codigo, f.tipo_fonte, f.simulado, f.endereco, f.estado, DATE_FORMAT(f.ultima_atualizacao_valida,'%d-%m-%Y %H:%i'), "
                    + "DATE_FORMAT(f.validade_horarios_ate,'%d-%m-%Y'), DATEDIFF(f.validade_horarios_ate, CURDATE()), f.ultimo_erro, DATE_FORMAT(f.ultimo_erro_em,'%d-%m-%Y %H:%i'), "
                    + "DATE_FORMAT(f.ultima_atualizacao_valida,'%Y-%m-%dT%H:%i:%s') FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id ORDER BY f.id")) {
                boolean mapa = l[2].equals("mapa"), gtfs = l[2].equals("gtfs"), sim = "1".equals(l[3]);
                Integer dias = l[8] == null ? null : Integer.parseInt(l[8]);
                String nota = dias == null ? null : dias < 0 ? "expirou" : dias <= 15 ? "acaba em \u2264 15 dias" : null;
                out.add(obj("id", "f" + l[0], "kind", mapa ? "MAP" : gtfs ? "GTFS direto" : sim ? "Gateway simulado" : "Gateway", "name", mapa ? "MAP \u00b7 rotas, paragens, hor\u00e1rios e temas" : gtfs ? "GTFS direto" : "Gateway",
                    "authority", l[1], "authorityName", nomeAutoridade(l[1]), "simulated", sim, "url", l[4], "state", estadoTexto(l[5]),
                    "last", l[6] == null ? "\u2014" : l[6], "lastIso", l[11], "validity", l[7] == null ? "\u2014" : l[7], "validityWarn", nota != null, "validityNote", nota,
                    "lastError", l[9] == null ? null : ultimoErro(l[10], l[9])));
            }
        }
        return out;
    }
    // UC05 passo 3 / USA-04: a ingestão grava "ficheiro, linha N: motivo [valor] (total)"; o painel mostra cada parte no seu campo
    static final java.util.regex.Pattern ERRO = java.util.regex.Pattern.compile("^([\\w.-]+\\.(?:txt|csv|json|geojson|zip))(?:, linha (\\d+))?: (.+?)(?: \\[(.*)\\])?(?: \\((\\d+)\\))?$");
    static Map<String, Object> ultimoErro(String quando, String texto) {
        java.util.regex.Matcher m = ERRO.matcher(texto.trim());
        if (!m.matches()) return obj("when", quando, "reason", texto);
        return obj("when", quando, "file", m.group(1), "line", m.group(2), "value", m.group(4), "reason", m.group(3),
            "count", m.group(5) == null ? null : Integer.parseInt(m.group(5)));
    }
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    // UC04 passos 2-3 (e UC05 passo 4): testa a fonte e devolve uma amostra do que lá está
    static Map<String, Object> testar(String tipo, String autoridade, String url) {
        try {
            if (tipo.equalsIgnoreCase("MAP")) {
                if (autoridade.isEmpty()) return obj("ok", false, "field", "authority", "reason", "Falta indicar a autoridade.");
                String u = MAP_API + "?rows=100&fq=organization:" + java.net.URLEncoder.encode(autoridade, StandardCharsets.UTF_8);
                HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() != 200) return obj("ok", false, "reason", "O MAP respondeu com o c\u00f3digo " + r.statusCode() + ".");
                List<Object> res = lista(mapa(lerJson(r.body()).get("result")).get("results"));
                if (res.isEmpty()) return obj("ok", false, "field", "authority", "reason", "O MAP respondeu, mas n\u00e3o tem conjuntos de dados publicados por esta autoridade.");
                List<Object> titulos = new ArrayList<>(); for (Object o : res) titulos.add(str(mapa(o), "title"));
                return obj("ok", true, "reason", "O MAP respondeu ao teste.", "sample", obj("datasets", titulos));
            }
            if (tipo.equalsIgnoreCase("GTFS")) {   // GTFS direto (horarios fora do MAP): so um pedido HEAD, o ficheiro pode ter dezenas de MB
                if (autoridade.isEmpty()) return obj("ok", false, "field", "authority", "reason", "Falta indicar a autoridade.");
                if (!url.toLowerCase().startsWith("https://")) return obj("ok", false, "field", "url", "reason", "O endere\u00e7o tem de come\u00e7ar por https:// (as liga\u00e7\u00f5es usam HTTPS com TLS 1.2 ou superior).");
                HttpResponse<Void> hr = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
                int codigo = hr.statusCode(); java.net.http.HttpHeaders cab = hr.headers();
                if (codigo == 405 || codigo == 501) {   // o servidor nao aceita HEAD: um GET so para ler os cabecalhos (o corpo nao se descarrega)
                    HttpResponse<InputStream> gr = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                    gr.body().close(); codigo = gr.statusCode(); cab = gr.headers();
                }
                if (codigo != 200) return obj("ok", false, "field", "url", "reason", "A fonte respondeu com o c\u00f3digo " + codigo + ".");
                String tp = cab.firstValue("content-type").orElse("sem tipo indicado"), lm = cab.firstValue("last-modified").orElse("sem data");
                long mb = cab.firstValueAsLong("content-length").orElse(0L) / 1048576;
                return obj("ok", true, "reason", "A fonte respondeu ao teste.", "sample", obj("datasets", List.of("Ficheiro GTFS \u00b7 " + tp + (mb > 0 ? " \u00b7 " + mb + " MB" : "") + " \u00b7 atualizado em " + lm)));
            }
            if (!url.toLowerCase().startsWith("https://")) return obj("ok", false, "field", "url", "reason", "O endere\u00e7o tem de come\u00e7ar por https:// (as liga\u00e7\u00f5es usam HTTPS com TLS 1.2 ou superior).");
            HttpResponse<byte[]> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() >= 400) return obj("ok", false, "field", "url", "reason", "A fonte respondeu com o c\u00f3digo " + r.statusCode() + ".");
            String ct = r.headers().firstValue("content-type").orElse("sem tipo indicado");
            return obj("ok", true, "reason", "A fonte respondeu ao teste.", "sample", obj("datasets", List.of("Resposta HTTP " + r.statusCode() + " \u00b7 " + Math.max(1, r.body().length / 1024) + " KB \u00b7 " + ct)));
        } catch (IllegalArgumentException e) {
            return obj("ok", false, "field", "url", "reason", "O endere\u00e7o n\u00e3o \u00e9 v\u00e1lido.");
        } catch (Exception e) {
            return obj("ok", false, "field", "url", "reason", "A fonte n\u00e3o respondeu ao pedido de liga\u00e7\u00e3o (" + e.getClass().getSimpleName() + ").");
        }
    }
    static Map<String, Object> ativar(Map<String, Object> b) throws SQLException {
        String kind = str(b, "kind"), aut = str(b, "authorityId"), url = str(b, "url"); boolean sim = Boolean.TRUE.equals(b.get("simulated"));
        try (Connection db = ligar()) {
            boolean gtfsAut = kind.equalsIgnoreCase("GTFS");
            List<String[]> a = q(db, gtfsAut ? "SELECT id FROM autoridade WHERE codigo = ? OR LOWER(nome) = LOWER(?) ORDER BY id LIMIT 1" : "SELECT id FROM autoridade WHERE codigo = ?", gtfsAut ? new Object[] { aut, aut } : new Object[] { aut });
            if (a.isEmpty() && gtfsAut && !aut.trim().isEmpty()) {   // GTFS direto: a autoridade e escrita a mao; se ainda nao existe, cria-se (codigo = o nome sem acentos nem espacos)
                String cod = java.text.Normalizer.normalize(aut.trim(), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
                if (cod.length() > 40) cod = cod.substring(0, 40);
                if (cod.isEmpty()) return obj("erro", "Nome de autoridade inv\u00e1lido.");
                x(db, "INSERT INTO autoridade(codigo, nome) VALUES (?, ?)", cod, aut.trim());
                a = q(db, "SELECT id FROM autoridade WHERE codigo = ?", cod);
            }
            if (a.isEmpty()) return obj("erro", "Autoridade desconhecida: " + aut);
            long aid = Long.parseLong(a.get(0)[0]); boolean mapa = kind.equalsIgnoreCase("MAP"), gtfs = kind.equalsIgnoreCase("GTFS");
            if (gtfs && !url.toLowerCase().startsWith("https://")) return obj("erro", "O endere\u00e7o tem de come\u00e7ar por https://");
            if (mapa) {
                List<String[]> f = q(db, "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1", aid);
                if (!f.isEmpty()) { x(db, "UPDATE fornecimento SET estado = 'a_atualizar' WHERE id = ?", Long.parseLong(f.get(0)[0])); return obj("id", "f" + f.get(0)[0], "kind", "MAP", "existia", true); }
                x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, estado) VALUES (?, 'mapa', 0, 'a_atualizar')", aid);
            } else if (gtfs) {   // GTFS direto: a importacao (MapImportar.fontesDiretas) le-o da BD em cada ciclo
                List<String[]> g = q(db, "SELECT id FROM fornecimento WHERE tipo_fonte = 'gtfs' AND autoridade_id = ? AND endereco = ? ORDER BY id LIMIT 1", aid, url);
                if (!g.isEmpty()) { x(db, "UPDATE fornecimento SET estado = 'a_atualizar' WHERE id = ?", Long.parseLong(g.get(0)[0])); return obj("id", "f" + g.get(0)[0], "kind", "GTFS direto", "existia", true); }
                x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, endereco, formato, estado) VALUES (?, 'gtfs', 0, ?, 'GTFS', 'a_atualizar')", aid, url);
            } else x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, endereco, formato, estado) VALUES (?, 'gateway', ?, ?, 'GTFS-Realtime', 'a_atualizar')", aid, sim ? 1 : 0, url);
            String id = q(db, "SELECT LAST_INSERT_ID()").get(0)[0];
            return obj("id", "f" + id, "kind", mapa ? "MAP" : gtfs ? "GTFS direto" : sim ? "Gateway simulado" : "Gateway",
                "aviso", mapa || gtfs ? null : "A credencial n\u00e3o foi guardada: falta definir a chave de cifra no servidor.");
        }
    }
    static Map<String, Object> mudarEstado(String id, String estado) throws SQLException {
        try (Connection db = ligar()) { x(db, "UPDATE fornecimento SET estado = ? WHERE id = ?", estado, Long.parseLong(id.substring(1))); }
        return obj("id", id, "state", estadoTexto(estado));
    }
    static Map<String, Object> novoTeste(String id) throws SQLException {
        try (Connection db = ligar()) {
            List<String[]> l = q(db, "SELECT a.codigo, f.tipo_fonte, f.endereco FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.id = ?", Long.parseLong(id.substring(1)));
            if (l.isEmpty()) return obj("ok", false, "reason", "Fornecimento desconhecido.");
            return testar(l.get(0)[1].equals("mapa") ? "MAP" : l.get(0)[1].equals("gtfs") ? "GTFS" : "Gateway", l.get(0)[0], l.get(0)[2] == null ? "" : l.get(0)[2]);
        }
    }


}
