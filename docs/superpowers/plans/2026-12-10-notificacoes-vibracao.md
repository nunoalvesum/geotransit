# Notificações push e vibração · plano

> Execução: nativa (o utilizador pediu para avançar sem nova revisão).

**Goal:** avisos push do UC05 em iPhone/Android e vibração nos botões principais.
**Architecture:** servidor Java único envia Web Push (RFC 8291 + VAPID) só com o JDK; assinaturas no MySQL; SW e cliente em JS sem build.
**Spec:** `docs/superpowers/specs/2026-12-10-notificacoes-vibracao-design.md`

## Global Constraints
- Sem dependências novas no servidor (só JDK 17 + driver MySQL já existente).
- Push desligado sem erro se faltar `VAPID_SEED`.
- `Notification.requestPermission()` é o primeiro `await` do clique; nunca pedir ao abrir.
- SW: rede primeiro no próprio site; nada intercetado em localhost; `updateViaCache: 'none'`.

## Review Focus
- Assinatura expirada (404/410) → apagada, sem erro no pedido.
- `url` do aviso de outro site → abre a página inicial.
- Corpo inválido em `/api/push/subscricoes` (endpoint http, chaves não base64url) → 400.
- Aviso de validade pedido duas vezes no mesmo dia → enviado só uma vez.
- Botão desativado envolvido pela vibração → não dispara.

### Task 1: Web Push no servidor
**Files:** Create `backend/db/05_notificacoes.sql`; Modify `backend/servidor/ServidorGeoTransit.java`.
**Produces:** `static void enviarPush(Map<String,Object> payload, String tipo, String excluirHash)`; endpoints da spec; modo `testar-push`.
- [ ] `testar-push`: urlSegura("/x")="/x", urlSegura("https://mau.pt")="/", topic("f3 validade!")="f3-validade-", prefs filtram por tipo, cifra aes128gcm decifrada com a chave do destinatário dá o texto original, JWT ES256 verifica com a chave pública derivada da seed.
- [ ] Implementar e correr `java ... ServidorGeoTransit testar-push` → "TUDO CERTO".

### Task 2: Cliente, service worker e vibração
**Files:** Create `frontend/comum/notificacoes.js`, `frontend/comum/vibracao.js`; Modify `frontend/sw.js`, `frontend/index.html`, `frontend/separadores/fornecimentos/*`, `frontend/comum/arranque.js`, `frontend/comum/base.css`, botões `data-haptic` nos `.html`.
- [ ] Ativar avisos no Chrome em localhost (flag `?sw=1`), «Enviar teste» chega ao sistema; tocar abre o fornecimento.

### Task 3: Ingestão avisa o servidor
**Files:** Modify `backend/ingestao/MapGravar.java`.
- [ ] Com `PUSH_URL`/`PUSH_TOKEN`, mudança de estado ou erro novo faz POST `/api/push/evento`; sem eles não faz nada.

### Task 4: Deploy
- [ ] `render.yaml` com `VAPID_SEED` e `PUSH_TOKEN` gerados; commit, push; Render; cron-job.org (`/api/estado` 10 min, `/api/push/verificar` 9h).
