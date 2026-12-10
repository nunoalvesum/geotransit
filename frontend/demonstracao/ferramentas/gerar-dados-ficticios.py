"""Gera frontend/demonstracao/dados-ficticios.js com dados FICTÍCIOS para a demonstração do GeoTransit (as 5 regiões do Pentágono Urbano).
Base: o desenho esquemático dos mockups (metro.py). Nada disto vem do MAP."""
import sys, math, json, random, pathlib
ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import metro

rnd = random.Random(42)
PX_M = 8.0              # 1 px do esquema = 8 m (fictício)
SPEED_PX_MIN = 37.5     # 18 km/h
HUB_KEYS = ["Avenida Central", "Pr. Conde de Agrolongo", "Rua do Raio", "Estação CF", "Hospital", "Avenida da Liberdade", "Rua 25 de Abril"]
STREETS = ["Largo da Feira", "Rua Nova", "Escola Básica", "Igreja", "Cruzamento", "Bairro Novo", "Mercado", "Quinta", "Rotunda", "Parque",
           "Pavilhão", "Cemitério", "Centro de Saúde", "Fonte", "Capela", "Junta de Freguesia", "Bombeiros", "Correios", "Lar", "Estádio",
           "Biblioteca", "Piscinas", "Tribunal", "Zona Industrial", "Ponte", "Alameda", "Praceta", "Escola Secundária II", "Campo da Feira", "Cruzeiro"]

REGIONS = [
    {"id": "braga", "name": "Braga", "center": (41.5505, -8.4200), "lines": list(range(18)), "flip": (False, False),
     "authority": {"id": "braga", "name": "Braga (TUB)"}, "dynamic": "observado",
     "hubs": {k: k for k in HUB_KEYS}, "terms": None, "pois": None,
     "nums": {0: "33", 1: "72", 2: "73", 6: "7"}, "fict": ["31", "2", "5", "10", "12", "21", "24", "41", "43", "53", "55", "60", "61", "62"]},
    {"id": "barcelos", "name": "Barcelos", "center": (41.5317, -8.6190), "lines": [0, 1, 2, 3, 4, 7, 10, 13], "flip": (True, False),
     "authority": {"id": "barcelos", "name": "Barcelos"}, "dynamic": "planeado",
     "hubs": dict(zip(HUB_KEYS, ["Centro", "Largo da Porta Nova", "Estação", "Campo da Feira", "Hospital", "Câmara Municipal", "Escola Secundária"])),
     "terms": ["Lugar de Cima", "Quinta do Monte", "Vila Nova", "Outeiro", "Ribeira", "Souto", "Fontainhas", "Portela", "Agra", "Barreiro", "Pedreira", "Bouça"]},
    {"id": "famalicao", "name": "Famalicão", "center": (41.4080, -8.5198), "lines": [3, 5, 6, 8, 11, 12, 14, 15], "flip": (False, True),
     "authority": {"id": "famalicao", "name": "Famalicão"}, "dynamic": "simulado",
     "hubs": dict(zip(HUB_KEYS, ["Centro", "Praça", "Estação", "Parque da Devesa", "Hospital", "Câmara Municipal", "Mercado"])),
     "terms": ["Lugar do Paço", "Monte", "Quintã", "Gandra", "Calvário", "Telhado", "Barrosas", "Seara", "Assento", "Lameira", "Carvalhal", "Corredoura"]},
    {"id": "guimaraes", "name": "Guimarães", "center": (41.4425, -8.2918), "lines": [0, 2, 4, 6, 7, 9, 12, 13, 17], "flip": (True, True),
     "authority": {"id": "guimaraes", "name": "Guimarães"}, "dynamic": "planeado",
     "hubs": dict(zip(HUB_KEYS, ["Centro", "Largo do Toural", "Estação", "Universidade", "Hospital", "Câmara Municipal", "Mercado"])),
     "terms": ["Penha", "Lugar Novo", "Cruzeiro", "Outeiro de Baixo", "Agrelo", "Rio de Cima", "Sobreiro", "Vinha", "Covas", "Eira", "Picoto", "Lameiras"]},
    {"id": "viana", "name": "Viana do Castelo", "center": (41.7230, -8.8000), "geoScale": 0.62,   # rede mais compacta, a norte do rio Lima e a leste da costa: nenhuma rota vai para o mar nem atravessa o estuário
     "lines": [1, 3, 5, 8, 10, 11, 14, 16], "flip": (False, False),
     "authority": {"id": "viana", "name": "Viana do Castelo"}, "dynamic": "planeado",
     "hubs": dict(zip(HUB_KEYS, ["Centro", "Praça da República", "Estação", "Jardim", "Hospital", "Câmara Municipal", "Doca"])),
     "terms": ["Monte de Santa Luzia", "Areosa", "Meadela", "Lugar da Praia", "Abelheira", "Quinta Velha", "Cardielos", "Portuzelo", "Alvarães", "Darque", "Cabedelo", "Perre"]},
]

def seglen(a, b): return math.hypot(b[0]-a[0], b[1]-a[1])
def dens(pts, step):
    out = []
    for i in range(len(pts)-1):
        a, b = pts[i], pts[i+1]; n = max(1, int(seglen(a, b)//step))
        for k in range(n):
            t = k/n; out.append((a[0]+(b[0]-a[0])*t, a[1]+(b[1]-a[1])*t))
    out.append(pts[-1]); return out

def build_region(R):
    fx, fy = R["flip"]
    T = lambda p: ((1000 - p[0]) if fx else p[0], (760 - p[1]) if fy else p[1])
    lat0, lon0 = R["center"]
    def geo(x, y, wob=True):
        if wob:
            x += 9*math.sin(y/37.0) + 5*math.sin(x/23.0); y += 8*math.sin(x/41.0) + 4*math.cos(y/19.0)
        k = R.get("geoScale", 1)
        return [round(lat0 - (y-380)*0.000072*k, 6), round(lon0 + (x-500)*0.000096*k, 6)]
    rid = R["id"]
    hubs = [(T(p), R["hubs"][n]) for p, _, _, n, _ in metro.HUBS if n]
    stops = {}
    def add_stop(name, x, y, key=None):
        sid = f"{rid}:{key}" if key else f"{rid}:S{len(stops)+1:03d}"
        if sid not in stops:
            if not key:
                base, n = name, 2
                while any(s["name"] == name for s in stops.values()):
                    name = f"{base} {['', '', 'II', 'III', 'IV', 'V', 'VI', 'VII'][n] if n < 8 else n}"; n += 1
            stops[sid] = {"id": sid, "region": rid, "name": name, "x": round(x, 1), "y": round(y, 1), "geo": geo(x, y), "routes": []}
        return sid
    hub_ids = {n: add_stop(n, p[0], p[1], key="H_" + n.replace(" ", "_").replace(".", "")) for p, n in hubs}
    term_names = {}
    def term_name(orig):
        if R["terms"] is None: return metro.END_NAMES[orig][0]
        if orig not in term_names: term_names[orig] = R["terms"][len(term_names) % len(R["terms"])]
        return term_names[orig]
    routes = []; street_i = 0; fi = 0
    for li in R["lines"]:
        fam, k, pts0, num = metro.LINES[li]
        pts = [T(p) for p in pts0]
        if R.get("nums") and li in R["nums"]: short = R["nums"][li]
        elif R.get("fict"): short = R["fict"][fi]; fi += 1
        else: short = str(len(routes) + 1)
        p = metro.offset_poly(pts, k)
        total = sum(seglen(pts[i], pts[i+1]) for i in range(len(pts)-1))
        def dist_along(q):
            acc, bd, best = 0, 1e9, 0
            for i in range(len(pts)-1):
                a, b = pts[i], pts[i+1]; L = seglen(a, b)
                t = max(0, min(1, ((q[0]-a[0])*(b[0]-a[0])+(q[1]-a[1])*(b[1]-a[1]))/(L*L)))
                d = seglen((a[0]+(b[0]-a[0])*t, a[1]+(b[1]-a[1])*t), q)
                if d < bd: bd, best = d, acc + L*t
                acc += L
            return best, bd
        cand = []
        for end0, end, pos in ((pts0[0], pts[0], 0.0), (pts0[-1], pts[-1], total)):
            if tuple(end0) in metro.END_NAMES:
                nm = term_name(tuple(end0))
                cand.append((pos, add_stop(nm, end[0], end[1], key="T_" + nm.replace(" ", "_").replace(".", "").replace("'", ""))))
            else:
                hp, hn = min(hubs, key=lambda h: seglen(h[0], end))
                if seglen(hp, end) <= 60: cand.append((pos, hub_ids[hn]))
                else:
                    nm2 = STREETS[street_i % len(STREETS)]; street_i += 1
                    cand.append((pos, add_stop(nm2, end[0], end[1])))
        for hp, hn in hubs:
            d_al, d = dist_along(hp)
            if d < 14 and all(abs(d_al - c[0]) > 25 and c[1] != hub_ids[hn] for c in cand):
                cand.append((d_al, hub_ids[hn]))
        n = int(total // 70)
        for i in range(1, n+1):
            pos = total*i/(n+1)
            if any(abs(pos - c[0]) < 35 for c in cand): continue
            acc = 0
            for j in range(len(pts)-1):
                L = seglen(pts[j], pts[j+1])
                if acc + L >= pos:
                    t = (pos-acc)/L; x = pts[j][0]+(pts[j+1][0]-pts[j][0])*t; y = pts[j][1]+(pts[j+1][1]-pts[j][1])*t; break
                acc += L
            nm = STREETS[street_i % len(STREETS)]; street_i += 1
            cand.append((pos, add_stop(nm, x, y)))
        cand.sort()
        seq = [sid for _, sid in cand]
        for sid in seq:
            if short not in stops[sid]["routes"]: stops[sid]["routes"].append(f"{rid}-{short}")
        dyn = R["dynamic"]
        if rid == "braga" and (short == "72" or fam == "green"): dyn = "planeado"
        routes.append({
            "id": f"{rid}-{short}", "region": rid, "short": short, "name": f"{stops[seq[0]]['name']} – {stops[seq[-1]]['name']}",
            "color": metro.FAM[fam], "family": fam, "authority": R["authority"]["id"], "svg": metro.rounded_path(p),
            "pts": [[round(x, 1), round(y, 1)] for x, y in p], "geo": [geo(x + k*2.5, y + k*2.5) for x, y in dens(pts, 12)],
            "stops": seq, "offsets": [round(d, 1) for d, _ in cand], "length": round(total, 1),
            "dynamic": dyn, "timetable": not (rid == "braga" and short == "73"),
            "first": 6*60 + rnd.choice([0, 10, 20, 30]), "last": 21*60, "headway": rnd.choice([15, 20, 30, 40]), "minutesPerPx": round(1/SPEED_PX_MIN, 4)})
    # cada linha da mesma família fica com um tom diferente da cor da família (do mais escuro ao mais claro),
    # para se seguir cada linha no mapa; nas famílias claras (amarelo, laranja) os tons vão para o escuro
    TONES = {1: [0], 2: [0, .26], 3: [-.22, 0, .22], 4: [-.30, -.08, .13, .30]}
    def shade(hx, t):
        c = [int(hx[i:i+2], 16) for i in (1, 3, 5)]
        c = [round(v + (255 - v) * t) if t > 0 else round(v * (1 + t)) for v in c]
        return "#%02x%02x%02x" % tuple(c)
    for fam in metro.FAM:
        members = [r for r in routes if r["family"] == fam]
        tones = TONES.get(len(members), [0] * len(members))
        if fam in ("yellow", "orange"): tones = sorted((-abs(t) * .8 for t in tones), reverse=True)
        for r, t in zip(members, tones): r["color"] = shade(metro.FAM[fam], t)
    for s in stops.values(): s["routes"] = sorted(set(s["routes"]))
    used = {sid for r in routes for sid in r["stops"]}
    poi_src = metro.POIS + [((560, 222), "Hospital de Braga")] if rid == "braga" else \
        [((520, 400), "Câmara Municipal"), ((430, 450), "Biblioteca Municipal"), ((580, 600), "Mercado"), ((170, 700), "Parque da Cidade")]
    pois = [{"name": n if rid == "braga" or n == "Câmara Municipal" else n, "x": T((x, y))[0], "y": T((x, y))[1], "geo": geo(*T((x, y)), False)} for (x, y), n in poi_src]
    if rid != "braga":
        for p in pois: p["name"] = f"{p['name']} ({R['name']})"
    def tpath(d):   # espelha um caminho SVG simples (só M/L/C/S/h/v/l/z com coordenadas absolutas ou relativas simples)
        return d
    river = "M0 640 C120 600 200 660 300 650 S470 640 540 660 S700 740 820 720 S940 650 1000 660"
    parks = ["M560 420 h90 l40 40 v60 h-130 z", "M150 650 h80 l30 30 v50 h-110 z"]
    tr = f"{'translate(1000 0) scale(-1 1)' if fx else ''} {'translate(0 760) scale(1 -1)' if fy else ''}".strip()
    chargers = [{"name": f"Posto de carregamento {i+1}", "x": T(p)[0], "y": T(p)[1], "geo": geo(*T(p), False)} for i, p in enumerate([(455, 360), (610, 300), (380, 470), (720, 520)])]
    parking = [] if rid in ("braga", "viana") else [{"name": f"Parque de estacionamento {i+1}", "x": T(p)[0], "y": T(p)[1], "geo": geo(*T(p), False)} for i, p in enumerate([(500, 300), (640, 420), (360, 520)])]
    region = {"id": rid, "name": R["name"], "hasData": True, "center": list(R["center"]), "geoScale": R.get("geoScale", 1), "transform": tr, "river": river, "parks": parks,
              "riverLabel": list(T((890, 745 if not fy else 735))),
              "pois": pois, "chargers": chargers, "parking": parking, "centerStop": hub_ids[R["hubs"]["Avenida Central"]]}
    return region, routes, [s for s in stops.values() if s["id"] in used]

regions, routes, stops = [], [], []
for R in REGIONS:
    g, r, s = build_region(R); regions.append(g); routes += r; stops += s

data = {
    "aviso": "DADOS FICTÍCIOS para demonstração. Não vêm do MAP.",
    "importedAt": "2026-12-09T06:00:00", "pxToMeters": PX_M,
    "regions": regions,
    "authorities": [{"id": R["authority"]["id"], "name": R["authority"]["name"], "region": R["id"], "published": True, "license": "CC BY 4.0"} for R in REGIONS]
                   + [{"id": "outra", "name": "Outra autoridade", "region": "braga", "published": False}],
    "routes": routes, "stops": stops,
}
out = ROOT / "dados-ficticios.js"
out.write_text("// " + data["aviso"] + "\nwindow.GT_DATA = " + json.dumps(data, ensure_ascii=False) + ";\n")
print("bytes", out.stat().st_size)
for g in regions:
    rs = [r for r in routes if r["region"] == g["id"]]
    print(g["name"], len(rs), "rotas", len([s for s in stops if s["region"] == g["id"]]), "paragens ·", ", ".join(r["short"] + " " + r["name"] for r in rs[:3]))
