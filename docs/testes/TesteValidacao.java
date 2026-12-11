import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

// Teste dos critérios FUN-02 / USA-04 / FIA-02: ficheiros GTFS inválidos conhecidos passam por MapValidar.validar
// (objeto 4.6 do 4SRS). Cada caso tem uma linha errada; a linha errada tem de ser recusada com ficheiro, linha e motivo,
// e as linhas válidas têm de continuar.
public class TesteValidacao {
    static Map<String, String> base() {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("agency.txt", "agency_id,agency_name,agency_url,agency_timezone\nA,Teste,https://x.pt,Europe/Lisbon\n");
        f.put("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\nS1,Paragem 1,41.55,-8.42\nS2,Paragem 2,41.56,-8.43\n");
        f.put("routes.txt", "route_id,agency_id,route_short_name,route_long_name,route_type\nR1,A,1,Linha 1,3\n");
        f.put("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nSV,1,1,1,1,1,0,0,20261201,20261231\n");
        f.put("trips.txt", "route_id,service_id,trip_id,direction_id\nR1,SV,T1,0\n");
        f.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT1,08:00:00,08:00:00,S1,1\nT1,08:10:00,08:10:00,S2,2\n");
        return f;
    }
    static byte[] zip(Map<String, String> f) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (Map.Entry<String, String> e : f.entrySet()) { z.putNextEntry(new ZipEntry(e.getKey())); z.write(e.getValue().getBytes(StandardCharsets.UTF_8)); z.closeEntry(); }
        }
        return b.toByteArray();
    }
    static int falhas = 0;
    static void caso(String nome, String ficheiro, String extra, String motivoEsperado) throws Exception {
        Map<String, String> f = base();
        if (ficheiro != null) f.put(ficheiro, f.get(ficheiro) + extra);
        MapValidar.Resultado r = MapValidar.validar(zip(f));
        String chave = ficheiro + "|" + motivoEsperado;
        boolean ok;
        if (motivoEsperado == null) ok = r.rejeitados.isEmpty();
        else ok = r.rejeitados.getOrDefault(chave, 0) == 1 && r.rejeitados.size() == 1;
        int[] st = r.lidasMantidas.getOrDefault("stop_times.txt", new int[] { -1, -1 });
        System.out.printf("%s %-42s rejeitados=%s exemplos=%s  stop_times lidas/mantidas=%d/%d%n", ok ? "PASSA" : "FALHA", nome, r.rejeitados, r.exemplos, st[0], st[1]);
        if (!ok) falhas++;
        if (motivoEsperado != null) {
            String texto = MapValidar.textoErro(chave, r.rejeitados.get(chave), r.exemplos);
            Map<String, Object> campos = ServidorGeoTransit.ultimoErro("11-12-2026 10:00", texto);
            boolean ok2 = ficheiro.equals(campos.get("file")) && campos.get("line") != null && motivoEsperado.equals(campos.get("reason")) && campos.get("value") != null;
            System.out.printf("      gravado: \"%s\"%n      painel:  %s  %s%n", texto, campos, ok2 ? "PASSA" : "FALHA");
            if (!ok2) falhas++;
        }
    }
    public static void main(String[] a) throws Exception {
        caso("0. GTFS valido (controlo)", null, "", null);
        caso("1. paragem sem coordenadas", "stops.txt", "S3,Paragem 3,,\n", "coordenadas em falta ou invalidas");
        caso("2. paragem fora de Portugal", "stops.txt", "S4,Paragem 4,48.85,2.35\n", "coordenadas fora de Portugal");
        caso("3. viagem de uma rota inexistente", "trips.txt", "R9,SV,T2,0\n", "rota inexistente ou rejeitada");
        caso("4. hora invalida no horario", "stop_times.txt", "T1,8h20,08:20:00,S2,3\n", "hora invalida");
        caso("5. calendario com inicio depois do fim", "calendar.txt", "SV2,1,1,1,1,1,0,0,20261231,20261201\n", "inicio depois do fim");
        Map<String, Object> antigo = ServidorGeoTransit.ultimoErro("10-12-2026 21:22", "shapes.txt: tracado com menos de 2 pontos (11)");
        boolean ok3 = "shapes.txt".equals(antigo.get("file")) && antigo.get("line") == null && Integer.valueOf(11).equals(antigo.get("count"));
        System.out.println((ok3 ? "PASSA" : "FALHA") + " 6. erro ja gravado em producao (formato antigo): " + antigo); if (!ok3) falhas++;
        String sh = MapValidar.textoErro("shapes.txt|tracado com menos de 2 pontos", 11, Map.of("shapes.txt|tracado com menos de 2 pontos", List.of("SH7")));
        System.out.println(("shapes.txt: tracado com menos de 2 pontos [SH7] (11)".equals(sh) ? "PASSA" : "FALHA") + " 7. erro do conjunto (sem linha): " + sh);
        System.out.println(falhas == 0 ? "TODOS PASSAM" : falhas + " FALHA(S)");
    }
}
