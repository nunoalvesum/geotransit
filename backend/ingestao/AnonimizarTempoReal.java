import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

// AnonimizarTempoReal - filter opcional do pipeline do tempo real (Pipes and Filters, DC2), para o TM9 (recombinar o pipeline).
// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no de ingestao)
// Papel (pattern): Filter (anonimizar): troca o id de cada veiculo por um hash, o resto da mensagem fica igual
// Objeto(s) 4SRS:  nenhum proprio (filter inserido entre {0a.4.6.c} validar e a gravacao de {0a.2.1.d})
// Entrada (pipe):  map.tempo-real.validado
// Saida (pipe):    map.tempo-real.anonimizado
// Nota:            so corre quando GRAVAR_TEMPO_REAL_DE=map.tempo-real.anonimizado (rota "tempo-real-anonimizar" em Ingestao.java).
//                  O Receber, o Validar e o Gravar nao mudam: so muda o canal de onde a gravacao le.
// ----------------------------------------------------------------------------------------------------------------------
public class AnonimizarTempoReal {
    static final ObjectMapper om = new ObjectMapper();
    static final String SAL = System.getenv().getOrDefault("ANONIMIZAR_SAL", "geotransit");

    /** O mesmo id da sempre o mesmo hash (o veiculo continua a mover-se no mapa), mas nao se volta ao id original. */
    static String hash(String id) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest((SAL + "|" + id).getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder("anon-");
        for (int i = 0; i < 6; i++) sb.append(String.format("%02x", d[i]));
        return sb.toString();
    }

    /** Uma mensagem de map.tempo-real.validado -> a mesma mensagem com o campo "veiculo" de cada item trocado pelo hash. */
    static String anonimizar(String valor) throws Exception {
        JsonNode j = om.readTree(valor);
        for (String lista : new String[] { "veiculos", "atrasos" })
            for (JsonNode it : j.path(lista))
                if (it.hasNonNull("veiculo")) ((ObjectNode) it).put("veiculo", hash(it.get("veiculo").asText()));
        return om.writeValueAsString(j);
    }
}
