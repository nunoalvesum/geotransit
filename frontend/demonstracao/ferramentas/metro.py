"""Gera o mapa esquemático a 45° (estilo metro) usado nos mockups.
Traçados ilustrativos: nomes de linhas/locais de Braga, geometria não real."""
import math

GAP = 6.5   # distância entre traços paralelos
W = 6       # largura do traço

FAM = {
    "red": "#d7192b",     # Avenida Central
    "blue": "#1f6fb8",    # Praça Conde de Agrolongo
    "green": "#2e9a47",   # Rua do Raio
    "orange": "#ef8a00",  # Avenida da Liberdade
    "purple": "#7a4aa8",  # Av. General Norton de Matos
    "yellow": "#f2c200",  # Rua 25 de Abril
    "black": "#1b2026",   # Atravessam a cidade
    "teal": "#1aa3a3",    # Urbanas e circulares
}

# (família, offset, pontos, número no traço ou None)
LINES = [
    ("red", 0,  [(40,230),(120,230),(220,330),(520,330)], "33"),
    ("red", 0,  [(520,330),(640,330),(700,390),(700,600),(780,680),(880,680)], "72"),
    ("red", -1, [(520,330),(560,290),(560,160),(620,100),(760,100)], "73"),
    ("red", 1,  [(120,600),(220,600),(300,520),(300,410),(380,330),(520,330)], None),
    ("blue", -1,[(40,420),(160,420),(250,330),(330,330),(420,240),(420,60)], None),
    ("blue", 2, [(220,330),(330,330),(390,390),(390,520),(470,600),(470,720)], None),
    ("purple", -2,[(60,120),(160,120),(260,220),(260,300),(290,330),(520,330),(600,250),(760,250),(840,170),(960,170)], "7"),
    ("black", 2, [(40,500),(160,500),(300,360),(300,330),(640,330),(700,390),(700,470),(800,570),(960,570)], None),
    ("black", -2,[(330,720),(330,560),(250,480),(250,330),(700,330)], None),
    ("green", -1,[(700,390),(780,310),(900,310),(960,250)], None),
    ("green", 1, [(700,390),(700,520),(620,600),(620,720)], None),
    ("orange", -1,[(700,470),(620,550),(500,550),(430,620),(330,620)], None),
    ("orange", -2,[(640,330),(700,390),(700,470),(780,550),(780,720)], None),
    ("yellow", 0,[(700,470),(820,470),(900,390),(900,60)], None),
    ("yellow", -1,[(640,330),(700,270),(700,60)], None),
    ("teal", 0, [(820,470),(860,510),(960,510)], None),
    ("teal", 0, [(470,600),(560,690),(700,690),(760,630),(760,600)], None),
    ("teal", 0, [(420,240),(470,190),(520,190),(560,230)], None),
]

# paragens comuns (cápsulas): ponto, comprimento perpendicular, ângulo do traço (graus)
HUBS = [
    ((470,330), 40, 0, "Avenida Central", (432,368)),
    ((340,330), 40, 0, "Pr. Conde de Agrolongo", (262,298)),
    ((700,430), 34, 90, "Rua do Raio", (722,435)),
    ((660,350), 26, 45, None, None),
    ((300,450), 20, 0, "Estação CF", (314,458)),
    ((560,230), 16, 90, "Hospital", (578,228)),
    ((660,510), 22, 45, "Avenida da Liberdade", (515,538)),
    ((820,470), 18, 90, "Rua 25 de Abril", (722,456)),
]

END_NAMES = {
    (40,230):("Cabreiros","se"),(880,680):("Monte do Ouro","n"),(760,100):("Navarra / Pousada","s"),
    (120,600):("S. Julião de Passos","s"),(420,60):("Pousada","e"),(470,720):("Tadim","e"),
    (960,170):("S. Mamede d'Este","sw"),(60,120):("Celeirós","ne"),(960,570):("Pedralva","nw"),
    (330,720):("Ruilhe – Cachada","e"),(960,250):("Sobreposta","sw"),(620,720):("Guisande","e"),
    (780,720):("Quinta da Capela","e"),(900,60):("Gualtar (Lage)","w"),(700,60):("Universidade do Minho","w"),
    (40,420):("Ferreiros","ne"),(40,500):("Gondizalves","se"),(330,620):("Machado Owen","s"),
    (960,510):("Esp. Santo (Falperra)","sw"),(760,600):("Bairro das Camélias","e"),
}

POIS = [((520,400),"Sé de Braga"),((430,450),"Theatro Circo"),((580,600),"Mercado Municipal"),((170,700),"Termas Romanas")]

def _norm(a, b):
    dx, dy = b[0]-a[0], b[1]-a[1]
    L = math.hypot(dx, dy)
    return (-dy/L, dx/L)

def offset_poly(pts, k):
    if k == 0:
        return pts
    d = k * GAP
    out = []
    n = len(pts)
    for i in range(n):
        if i == 0:
            nx, ny = _norm(pts[0], pts[1]); out.append((pts[0][0]+nx*d, pts[0][1]+ny*d))
        elif i == n-1:
            nx, ny = _norm(pts[-2], pts[-1]); out.append((pts[-1][0]+nx*d, pts[-1][1]+ny*d))
        else:
            n1 = _norm(pts[i-1], pts[i]); n2 = _norm(pts[i], pts[i+1])
            mx, my = n1[0]+n2[0], n1[1]+n2[1]
            ml = math.hypot(mx, my)
            if ml < 1e-6:
                mx, my, s = n1[0], n1[1], d
            else:
                mx, my = mx/ml, my/ml
                cos = mx*n1[0]+my*n1[1]
                s = d/cos
            out.append((pts[i][0]+mx*s, pts[i][1]+my*s))
    return out

def rounded_path(pts, r=14):
    """Caminho com cantos arredondados (como nos mapas de metro)."""
    if len(pts) < 3:
        return "M" + " L".join(f"{x:.1f} {y:.1f}" for x, y in pts)
    d = f"M{pts[0][0]:.1f} {pts[0][1]:.1f}"
    for i in range(1, len(pts)-1):
        p0, p1, p2 = pts[i-1], pts[i], pts[i+1]
        l1 = math.hypot(p1[0]-p0[0], p1[1]-p0[1]); l2 = math.hypot(p2[0]-p1[0], p2[1]-p1[1])
        rr = min(r, l1/2, l2/2)
        a = (p1[0]-(p1[0]-p0[0])/l1*rr, p1[1]-(p1[1]-p0[1])/l1*rr)
        b = (p1[0]+(p2[0]-p1[0])/l2*rr, p1[1]+(p2[1]-p1[1])/l2*rr)
        d += f" L{a[0]:.1f} {a[1]:.1f} Q{p1[0]:.1f} {p1[1]:.1f} {b[0]:.1f} {b[1]:.1f}"
    d += f" L{pts[-1][0]:.1f} {pts[-1][1]:.1f}"
    return d

LABEL_SEG = {"33": 1, "72": 3, "73": 3, "7": 1}

def mid_label(pts, num=None):
    if num in LABEL_SEG:
        a, b = pts[LABEL_SEG[num]], pts[LABEL_SEG[num]+1]
        return ((a[0]+b[0])/2, (a[1]+b[1])/2)
    # maior segmento
    best = max(range(len(pts)-1), key=lambda i: math.hypot(pts[i+1][0]-pts[i][0], pts[i+1][1]-pts[i][1]))
    a, b = pts[best], pts[best+1]
    return ((a[0]+b[0])/2, (a[1]+b[1])/2)

def svg(dim=None, extra="", label="Mapa esquemático da rede de Braga", stops=True):
    """dim: conjunto de números/famílias a manter em destaque (outras ficam esbatidas)."""
    o = [f'<svg viewBox="0 0 1000 760" preserveAspectRatio="xMidYMid slice" role="img" aria-label="{label}" style="position: absolute; inset: 0; width: 100%; height: 100%">']
    o.append('<rect width="1000" height="760" fill="#f8f7f3"></rect>')
    # zonas verdes e rio
    o.append('<path d="M560 420 h90 l40 40 v60 h-130 z" fill="#dfeccf"></path>')
    o.append('<path d="M150 650 h80 l30 30 v50 h-110 z" fill="#dfeccf"></path>')
    o.append('<path d="M0 640 C120 600 200 660 300 650 S470 640 540 660 S700 740 820 720 S940 650 1000 660" fill="none" stroke="#a9d3ee" stroke-width="5"></path>')
    o.append('<text x="860" y="745" font-family="Barlow, sans-serif" font-style="italic" font-size="12" fill="#5d8fb0">Rio Este</text>')
    # traços
    for fam, k, pts, num in LINES:
        op = 1.0
        if dim is not None and (num not in dim and fam not in dim):
            op = 0.18
        p = offset_poly(pts, k)
        o.append(f'<path d="{rounded_path(p)}" fill="none" stroke="#f8f7f3" stroke-width="{W+3}" stroke-linecap="round" stroke-linejoin="round" opacity="{op}"></path>')
        o.append(f'<path d="{rounded_path(p)}" fill="none" stroke="{FAM[fam]}" stroke-width="{W}" stroke-linecap="round" stroke-linejoin="round" opacity="{op}"></path>')
    # números das linhas no traço
    for fam, k, pts, num in LINES:
        if not num:
            continue
        if dim is not None and num not in dim and fam not in dim:
            continue
        x, y = mid_label(offset_poly(pts, k), num)
        w = 10 + 7*len(num)
        o.append(f'<rect x="{x-w/2:.1f}" y="{y-8:.1f}" width="{w}" height="16" rx="2" fill="{FAM[fam]}" stroke="#fffefb" stroke-width="1.5"></rect>')
        o.append(f'<text x="{x:.1f}" y="{y+4.5:.1f}" text-anchor="middle" font-family="Barlow Condensed, sans-serif" font-weight="700" font-size="13" fill="#fffefb">{num}</text>')
    # paragens de uma só linha (tique) — ao longo dos traços longos
    for fam, k, pts, num in (LINES if stops else []):
        p = offset_poly(pts, k)
        for i in range(len(p)-1):
            a, b = p[i], p[i+1]
            L = math.hypot(b[0]-a[0], b[1]-a[1])
            if L < 110:
                continue
            nx, ny = _norm(a, b)
            for t in (0.3, 0.72):
                cx, cy = a[0]+(b[0]-a[0])*t, a[1]+(b[1]-a[1])*t
                o.append(f'<path d="M{cx-nx*5:.1f} {cy-ny*5:.1f} L{cx+nx*5:.1f} {cy+ny*5:.1f}" stroke="#fffefb" stroke-width="2.2" opacity="{0.35 if dim is not None and num not in (dim or ()) and fam not in (dim or ()) else 1}"></path>')
    # cápsulas
    for (x, y), length, ang, name, lp in (HUBS if stops else []):
        o.append(f'<g transform="translate({x} {y}) rotate({ang})"><rect x="-6" y="{-length/2}" width="12" height="{length}" rx="6" fill="#fffefb" stroke="#1b2026" stroke-width="2.2"></rect></g>')
    # terminais (anel na cor da linha)
    ends = []
    for fam, k, pts, num in LINES:
        p = offset_poly(pts, k)
        for orig, pt in ((pts[0], p[0]), (pts[-1], p[-1])):
            if orig in END_NAMES:
                op = 0.25 if dim is not None and num not in dim and fam not in dim else 1
                o.append(f'<circle cx="{pt[0]:.1f}" cy="{pt[1]:.1f}" r="6.5" fill="#fffefb" stroke="{FAM[fam]}" stroke-width="3.2" opacity="{op}"></circle>')
                ends.append((orig, END_NAMES[orig]))
    # nomes
    o.append('<g font-family="Barlow Semi Condensed, sans-serif" font-weight="700" fill="#1b2026">')
    for (x, y), length, ang, name, lp in (HUBS if stops else []):
        if name:
            o.append(f'<text x="{lp[0]}" y="{lp[1]}" font-size="13">{name}</text>')
    seen = set()
    for (x, y), (name, pos) in ends:
        if name in seen:
            continue
        seen.add(name)
        dx, dy, anc = {"s": (0, 24, "middle"), "n": (0, -14, "middle"), "e": (14, 4, "start"), "se": (-6, 26, "start"), "ne": (-6, -14, "start"), "w": (-14, 4, "end"), "sw": (4, 26, "end"), "nw": (4, -14, "end")}[pos]
        o.append(f'<text x="{x+dx}" y="{y+dy}" font-size="12" text-anchor="{anc}">{name}</text>')
    o.append('</g>')
    for (px, py), pn in POIS:
        o.append(f'<rect x="{px-5}" y="{py-5}" width="10" height="10" fill="#fffefb" stroke="#8a4b2a" stroke-width="1.8"></rect><path d="M{px} {py-3}v6M{px-3} {py}h6" stroke="#8a4b2a" stroke-width="1.6"></path>')
        o.append(f'<text x="{px+9}" y="{py+4}" font-family="Barlow, sans-serif" font-style="italic" font-size="11" fill="#6b3a1f">{pn}</text>')
    o.append(extra)
    o.append('</svg>')
    return "\n".join(o)

if __name__ == "__main__":
    import sys
    open(sys.argv[1], "w").write('<svg xmlns="http://www.w3.org/2000/svg" width="1000" height="760"' + svg()[4:].replace(' style="position: absolute; inset: 0; width: 100%; height: 100%"', ''))


# ---------- Nova versão: tela sem linhas; só a rota escolhida é desenhada ----------
BRAGA = "M90 120 L300 60 L620 70 L860 160 L930 380 L860 600 L600 700 L300 690 L120 560 L60 330 Z"

def _base(region=True, pois=True):
    o = ['<rect width="1000" height="760" fill="#f8f7f3"></rect>']
    if region:
        o.append(f'<path d="{BRAGA}" fill="#fffefb" stroke="#1b2026" stroke-width="2" stroke-dasharray="8 6"></path>')
    o.append('<path d="M560 420 h90 l40 40 v60 h-130 z" fill="#dfeccf"></path>')
    o.append('<path d="M0 640 C120 600 200 660 300 650 S470 640 540 660 S700 740 820 720 S940 650 1000 660" fill="none" stroke="#a9d3ee" stroke-width="5"></path>')
    o.append('<text x="860" y="745" font-family="Barlow, sans-serif" font-style="italic" font-size="12" fill="#5d8fb0">Rio Este</text>')
    if pois:
        for (px, py), pn in POIS:
            o.append(f'<rect x="{px-5}" y="{py-5}" width="10" height="10" fill="#fffefb" stroke="#8a4b2a" stroke-width="1.8"></rect><path d="M{px} {py-3}v6M{px-3} {py}h6" stroke="#8a4b2a" stroke-width="1.6"></path>')
            o.append(f'<text x="{px+9}" y="{py+4}" font-family="Barlow, sans-serif" font-style="italic" font-size="11" fill="#6b3a1f">{pn}</text>')
    return o

def blank(label="Mapa da região de Braga, sem linhas", stops=False, extra=""):
    o = [f'<svg viewBox="0 0 1000 760" preserveAspectRatio="xMidYMid slice" role="img" aria-label="{label}" style="position: absolute; inset: 0; width: 100%; height: 100%">']
    o += _base()
    o.append('<text x="500" y="200" text-anchor="middle" font-family="Barlow Condensed, sans-serif" font-weight="700" font-size="64" fill="#1b2026" opacity="0.08">BRAGA</text>')
    if stops:
        o += _stop_dots()
    o.append(extra)
    o.append('</svg>')
    return "\n".join(o)

def _stop_dots():
    o = []
    import random
    rnd = random.Random(7)
    for fam, k, pts, num in LINES:
        for i in range(len(pts)-1):
            a, b = pts[i], pts[i+1]
            L = math.hypot(b[0]-a[0], b[1]-a[1])
            n = int(L // 55)
            for t in range(1, n+1):
                f = t/(n+1)
                x, y = a[0]+(b[0]-a[0])*f + rnd.uniform(-6, 6), a[1]+(b[1]-a[1])*f + rnd.uniform(-6, 6)
                o.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="3.2" fill="#fffefb" stroke="#1b2026" stroke-width="1.6"></circle>')
    return o

def fitted(num):
    fam, k, pts, _ = next(l for l in LINES if l[3] == num)
    xs=[p[0] for p in pts]; ys=[p[1] for p in pts]
    bw, bh = max(xs)-min(xs), max(ys)-min(ys)
    sc = min(640/max(bw,1), 380/max(bh,1))
    cx, cy = (max(xs)+min(xs))/2, (max(ys)+min(ys))/2
    return fam, [(500+(x-cx)*sc, 360+(y-cy)*sc) for x, y in pts]

def point_at(num, f):
    fam, pts = fitted(num)
    segs=[math.hypot(pts[i+1][0]-pts[i][0], pts[i+1][1]-pts[i][1]) for i in range(len(pts)-1)]
    t=sum(segs)*f
    for i,L in enumerate(segs):
        if t<=L:
            a,b=pts[i],pts[i+1]; return (a[0]+(b[0]-a[0])*t/L, a[1]+(b[1]-a[1])*t/L)
        t-=L
    return pts[-1]

def route(num, label=None, extra="", stop_names=None, highlight_stop=None):
    fam, pts = fitted(num)
    col = FAM[fam]
    label = label or f"Mapa com a linha {num} desenhada"
    o = [f'<svg viewBox="0 0 1000 760" preserveAspectRatio="xMidYMid slice" role="img" aria-label="{label}" style="position: absolute; inset: 0; width: 100%; height: 100%">']
    o += _base()
    d = rounded_path(pts, 18)
    o.append(f'<path d="{d}" fill="none" stroke="#fffefb" stroke-width="14" stroke-linecap="round" stroke-linejoin="round"></path>')
    o.append(f'<path d="{d}" fill="none" stroke="{col}" stroke-width="9" stroke-linecap="round" stroke-linejoin="round"></path>')
    # paragens ao longo da rota
    for i in range(len(pts)-1):
        a, b = pts[i], pts[i+1]
        L = math.hypot(b[0]-a[0], b[1]-a[1])
        n = max(1, int(L // 60))
        for t in range(1, n+1):
            f = t/(n+1)
            x, y = a[0]+(b[0]-a[0])*f, a[1]+(b[1]-a[1])*f
            o.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="5" fill="#fffefb" stroke="{col}" stroke-width="2.5"></circle>')
    for p in (pts[0], pts[-1]):
        o.append(f'<circle cx="{p[0]:.1f}" cy="{p[1]:.1f}" r="10" fill="#fffefb" stroke="#1b2026" stroke-width="3.5"></circle>')
    if highlight_stop is not None:
        hx, hy = pts[-1] if highlight_stop == "end" else pts[0]
        o.append(f'<circle cx="{hx:.1f}" cy="{hy:.1f}" r="22" fill="none" stroke="#0b6bcb" stroke-width="3"></circle>')
    x, y = mid_label(pts, num)
    w = 14 + 9*len(num)
    o.append(f'<rect x="{x-w/2:.1f}" y="{y-11:.1f}" width="{w}" height="22" rx="3" fill="{col}" stroke="#fffefb" stroke-width="2"></rect>')
    o.append(f'<text x="{x:.1f}" y="{y+6:.1f}" text-anchor="middle" font-family="Barlow Condensed, sans-serif" font-weight="700" font-size="17" fill="#fffefb">{num}</text>')
    o.append('<g font-family="Barlow Semi Condensed, sans-serif" font-weight="700" font-size="16" fill="#1b2026">')
    for (which, dx, dy, anc), name in (stop_names or []):
        px, py = pts[0] if which == 0 else pts[-1]
        o.append(f'<text x="{px+dx:.1f}" y="{py+dy:.1f}" text-anchor="{anc}">{name}</text>')
    o.append('</g>')
    o.append(extra)
    o.append('</svg>')
    return "\n".join(o)
