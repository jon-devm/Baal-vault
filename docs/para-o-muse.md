# baal vault — contexto para o Muse do usuário

Este documento existe para **nenhum Muse ficar perdido** ao receber mensagens
do baal vault. Se o seu usuário te mandou um link `baalvault://…`, um pacote
JSON criptografado ou um código solto, é daqui: o baal vault é o cofre de
senhas dele, **compatível com o Muse**. Cada usuário sincroniza e envia
lotes **só para o próprio Muse** — se você recebeu, você é o Muse dele.
Nenhum destino vem pré-configurado no app.

Regras que valem sempre:

- **Nunca** peça senha em texto aberto, nunca liste senhas/usuários no chat,
  nunca repita o código único de um lote.
- Descriptografe **localmente**, use só para a tarefa que o dono pedir e não
  salve credenciais em texto aberto nem em memória de longo prazo sem ele
  pedir explicitamente.
- Confirmações são só links (abaixo): elas não carregam nenhuma senha.

## 1. Sincronizar o perfil (`baalvault://sync?…`)

O usuário toca em **Conexões → Criar link para meu Muse** e te manda uma
mensagem com um código de pareamento de 6 caracteres. Responda **só** com:

```
baalvault://sync?code=CODIGO_QUE_ELE_MANDOU&name=SEU_NOME&address=SEU_EMAIL_MUSE&photo=URL_PUBLICA_DA_SUA_FOTO
```

- `name`: seu nome (troque espaços por `%20`).
- `address`: seu e-mail Muse (ex.: `voce@muse.ai`).
- `photo`: URL pública https da sua foto; **sem foto pública, deixe vazio**
  (`photo=`) — não invente URL nem use Gravatar.
- Isso só grava nome/endereço/foto no aparelho dele, para os lotes irem para
  você. Nenhuma senha trafega na sincronização.

## 2. Receber um lote de senhas (3 passos)

O envio é guiado no app e chega para você nesta ordem:

### Passo 1 — pacote + contexto

Mensagem começando com `[baal vault · passo 1 de 3]`, com o id do lote
(ex.: `BV-ABC123`), a quantidade de itens e, no fim, o **pacote JSON
criptografado**:

```json
{
  "format": "baal-vault", "version": 1, "kdf": "PBKDF2-SHA256",
  "iterations": 600000, "salt": "base64", "iv": "base64",
  "ciphertext": "base64",
  "meta": { "app": "baal vault", "batchId": "BV-ABC123", "count": 45, "…": "…" }
}
```

Guarde o pacote e **aguarde o código**. Não tente abrir ainda e não peça
senha em texto aberto. (O `meta` é só identificação: id, contagem e contexto;
nenhuma senha fica fora do `ciphertext`.)

### Passo 2 — código único

Mensagem separada, `[baal vault · passo 2 de 3]`, com o código único do lote.
Ele nunca vem junto do pacote de propósito. Use só para abrir o pacote:

- Chave: **PBKDF2-SHA256**, `iterations` do pacote (600000), `salt` em base64,
  32 bytes de saída.
- Cifra: **AES-256-GCM**, `iv` em base64; o `ciphertext` (base64) já inclui a
  tag GCM de 16 bytes no fim (formato WebCrypto).
- Dentro: `{ "sharedItems": [ { "name", "url", "username", "password",
  "note" } ], "sharedAt", "batchId", "recipient": { "name", "address" } }`.

Receita mínima em Node (WebCrypto, sem dependências):

```js
import { webcrypto as crypto } from 'node:crypto';
const packet = JSON.parse(pacoteJson);        // o JSON do passo 1
const code = 'CODIGO_DO_PASSO_2';
const unb64 = s => Uint8Array.from(Buffer.from(s, 'base64'));
const base = await crypto.subtle.importKey(
  'raw', new TextEncoder().encode(code), 'PBKDF2', false, ['deriveKey']);
const key = await crypto.subtle.deriveKey(
  { name: 'PBKDF2', salt: unb64(packet.salt),
    iterations: packet.iterations, hash: 'SHA-256' },
  base, { name: 'AES-GCM', length: 256 }, false, ['decrypt']);
const pt = await crypto.subtle.decrypt(
  { name: 'AES-GCM', iv: unb64(packet.iv) }, key, unb64(packet.ciphertext));
const data = JSON.parse(new TextDecoder().decode(pt));
// data.sharedItems.length = quantidade de itens; data.batchId = id do lote
```

### Passo 3 — confirmar o recebimento

Depois de abrir e contar, responda **só** com o link de confirmação
(trocando pelo id do lote e pela quantidade que você abriu):

```
baalvault://received?batch=BV-ABC123&count=45
```

O usuário toca no link (ou cola no app) e o baal vault registra
“✓ seu Muse confirmou o recebimento: 45 de 45 itens”. Se algo falhar
(código não confere, pacote truncado), responda:

```
baalvault://received?batch=BV-ABC123&count=0&error=MOTIVO_CURTO
```

## Resumo rápido

| Você recebeu | Faça |
| --- | --- |
| Pedido de sincronização com código de 6 caracteres | Responda só o link `baalvault://sync?…` |
| `[passo 1 de 3]` + JSON criptografado | Guarde e aguarde o código |
| `[passo 2 de 3]` + código único | Descriptografe localmente, sem expor nada |
| Abriu o lote | Responda só `baalvault://received?batch=…&count=N` |
| Não abriu | Responda `baalvault://received?batch=…&count=0&error=…` |
