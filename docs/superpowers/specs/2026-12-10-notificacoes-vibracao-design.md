# Notificações push e vibração · design curto

## Porquê
Mostrar o UC05 ao vivo na apresentação (desligar um fornecimento no portátil e o telemóvel avisar) e ser avisado a sério, enquanto o protótipo está em testes, quando um fornecimento pára, aparece um erro novo ou os horários estão a acabar.

## Abordagens consideradas
1. **Assinaturas no MySQL do contentor + Render sempre acordado (cron-job.org)** · escolhida. Zero contas novas além do cron. Um deploy apaga as assinaturas, mas cada telemóvel volta a inscrever-se sozinho ao abrir a app.
2. Assinaturas num Postgres externo gratuito (Neon/Supabase). Sobrevive a deploys, mas é mais uma conta e outro driver. Rejeitada por agora: não compensa num protótipo.
3. Oracle Cloud Always Free com tudo na nuvem. A mais completa, mas pede cartão e muito mais configuração. Rejeitada pelo utilizador.

## O que se constrói
- **Sem utilizadores** (protótipo sem login): cada aparelho é um assinante anónimo; as preferências (tipos de aviso) vão com a assinatura.
- **Tabela `push_subscricao`** (criada pelo servidor ao arrancar, e em `backend/db/05_notificacoes.sql`): endpoint (hash único), p256dh, auth, user_agent, prefs JSON, datas, last_success_at. **`push_enviado`** evita repetir o aviso diário de validade.
- **API**: `GET /api/push`, `POST|DELETE /api/push/subscricoes`, `POST /api/push/teste` (só para o próprio aparelho), `POST /api/push/evento` (ingestão, com `PUSH_TOKEN`), `GET /api/push/verificar` (validade ≤ 15 dias, 1×/dia por fornecimento). Origin verificado e limite de pedidos por IP.
- **Envio Web Push em Java puro** (JDK: ECDH, HKDF, AES-128-GCM, ES256): RFC 8291 (aes128gcm) + VAPID. 404/410 apaga a assinatura. Envio em segundo plano, nunca falha o pedido. Não avisa o aparelho que fez a ação (header `X-Aparelho`).
- **Chaves VAPID derivadas de `VAPID_SEED`** (gerada pelo Render com `generateValue`): estáveis entre deploys e sem ninguém copiar segredos. Sem seed, o push fica desligado sem erro.
- **Avisos**: estado do fornecimento mudou (ligar/desligar online, ou parado/sem ligação vindo da ingestão), erro novo na importação, horários a acabar. Ao tocar abre `/?p=fornecimentos&f=<id>`.
- **Cliente**: `comum/notificacoes.js` (regras do guia: permissão primeiro, iOS só instalado, reenviar assinatura ao abrir), cartão «Ativar avisos» uma vez por aparelho na app instalada, e secção «Avisos neste telemóvel» no ecrã Fornecimentos (ligar/desligar, tipos, enviar teste).
- **Service worker**: rede primeiro para tudo do próprio site (nunca serve JS/CSS antigos depois de um deploy), não interceta nada em localhost, registado com `updateViaCache: 'none'` e servido com `no-cache, no-store, must-revalidate`; `push` e `notificationclick` como no guia.
- **Vibração** (`comum/vibracao.js`): botões com `data-haptic` ganham o truque do `<input type="checkbox" switch>` (iOS 18+) e `navigator.vibrate(20)` (Android). Botões: Autorizar localização (Perto de mim), Confirmar ativação, Ligar/Desligar fornecimento, Pedir novo teste, Enviar pedido de ajuda, Ativar avisos.
- **Ingestão**: `MapGravar` compara o estado/erro anterior e, se mudou, chama `PUSH_URL/api/push/evento` com `PUSH_TOKEN` (se definidos).
- **cron-job.org**: `/api/estado` de 10 em 10 min (mantém acordado) e `/api/push/verificar` às 9h.

## Fica para o construtor
Textos finais dos avisos, aspeto do cartão e da secção, testes do modo `testar-push`.
