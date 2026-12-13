// Build do site na Vercel: copia frontend/ para vercel-site/ e prepara o index.html com os dados reais.
// O servidor Java faz isto ao servir a página (ServidorGeoTransit.ficheiros); na Vercel a página é estática, por isso faz-se aqui:
//   - tira os dados fictícios e os servidores simulados (demonstracao/ não vai para o site);
//   - põe no lugar deles um script que vai buscar window.GT_INICIO a /api/consulta/inicio (a Vercel reencaminha /api para o Render)
//     e, se o servidor ainda estiver a arrancar, abre a-carregar.html, que entra sozinha quando ele responder;
//   - aponta o og:url e o og:image para o endereço do site na Vercel.
// Corre-se com: node deploy/vercel-build.mjs   (é o buildCommand do vercel.json)
import { cpSync, rmSync, readFileSync, writeFileSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const raiz = join(dirname(fileURLToPath(import.meta.url)), '..');
const origem = join(raiz, 'frontend'), destino = join(raiz, 'vercel-site');
rmSync(destino, { recursive: true, force: true });
cpSync(origem, destino, { recursive: true, filter: f => !/[\\/]frontend[\\/](demonstracao|LEIA-ME\.md)/.test(f) });

const ficheiro = join(destino, 'index.html');
let html = readFileSync(ficheiro, 'utf8');
const versao = (html.match(/servidores-simulados\.js\?v=(\d+)/) || [])[1] || Date.now();
const inicio = `<script>
/* dados de arranque (UC01): vêm do servidor Java (Render) por /api; enquanto ele arranca mostra-se a-carregar.html */
(function () {
  try {
    var x = new XMLHttpRequest(); x.open('GET', '/api/consulta/inicio', false); x.send();
    if (x.status !== 200) throw new Error('estado ' + x.status);
    window.GT_INICIO = JSON.parse(x.responseText);
    if (!window.GT_INICIO || window.GT_INICIO.erro) throw new Error('a carregar');
  } catch (e) { location.replace('/a-carregar.html'); throw e; }
})();
</script>
<script src="ligacao-ao-servidor/servidores-reais.js?v=${versao}"></script>`;
const antes = html;
html = html.replace(/<script src="demonstracao\/dados-ficticios\.js[^"]*"><\/script>\s*/, '')
           .replace(/<script src="demonstracao\/servidores-simulados\.js[^"]*"><\/script>/, () => inicio);
if (html === antes || html.includes('demonstracao/')) throw new Error('index.html: não encontrei os scripts da demonstração para trocar');

const site = process.env.VERCEL_PROJECT_PRODUCTION_URL ? 'https://' + process.env.VERCEL_PROJECT_PRODUCTION_URL : null;
if (site) html = html.replace(/https:\/\/geotransit\.onrender\.com/g, site);
writeFileSync(ficheiro, html);

// a-carregar.html: quando o servidor responder, volta à página principal (no Java era a mesma página a recarregar)
const carregar = join(destino, 'a-carregar.html');
if (existsSync(carregar)) {
  const c = readFileSync(carregar, 'utf8').replace("if (r.ok) location.reload();", "if (r.ok) location.replace('/');");
  writeFileSync(carregar, c);
}
console.log('vercel-site pronto' + (site ? ' (' + site + ')' : ''));
