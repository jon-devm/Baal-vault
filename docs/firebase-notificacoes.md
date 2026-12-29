# Firebase Cloud Messaging (notificações) — baal vault + baal keyboard

Estado em 2026-12-29: camada de notificações pronta e compilando nos dois
apps (`BaalNotifications.java`, canais `atualizacoes`/`seguranca`/`backup`).
O serviço FCM está pronto em `firebase/BaalMessagingService.java` de cada
projeto, mas **ainda não ativo**: falta o projeto Firebase (passo no
console, abaixo) e a migração do build para Gradle.

## Por que não ligou direto no APK atual

O build atual é manual (`build.sh`: aapt2 + javac + d8, sem Gradle) e o
CI do GitHub usa esse script. O `firebase-messaging` 26.0.3 (versão
conferida no Google Maven em 2026-12-29) traz ~25 AARs transitivos com
recursos e entradas de manifest que precisam de merge — isso é trabalho
do Gradle + plugin `com.google.gms.google-services`. Vendorizar AAR na
mão no `build.sh` quebraria o build assinado pelas Secrets. Caminho
certo: ativar junto com a migração do CI para Gradle, sem pressa e sem
quebrar a release.

## Passo no console (Jonathan ou navegador autorizado)

1. Abrir https://console.firebase.google.com e **adicionar o Firebase ao
   projeto Google Cloud existente `baal-vault-519202`** (não criar outro:
   reaproveita o OAuth/Drive já configurados).
2. Adicionar app Android **baal vault**: pacote `com.vsscap.baalvault`,
   SHA-1 do certificado atual (o mesmo já registrado no login Google).
3. Adicionar app Android **baal keyboard**: pacote `br.vss.baalkeyboard`,
   SHA-1 do certificado do teclado.
4. Baixar o `google-services.json` de cada app. Ele **não é segredo**
   (contém api key de cliente, app id e sender id), mas mesmo assim não
   colar no chat: entregar como arquivo e colocar em `app/` de cada
   projeto.
5. Nada de chave de servidor no app/repo/chat: enviar push depois é via
   FCM HTTP v1 com conta de serviço, e esse JSON **é segredo** — fica só
   em GitHub Secrets (ex.: `FIREBASE_SERVICE_ACCOUNT`) ou no servidor.

## Ativação no código (quando o json existir)

1. Migrar build/CI para Gradle mantendo a assinatura via Secrets
   (`firebase/gradle-snippet.txt` tem plugins e versão).
2. Mover `firebase/BaalMessagingService.java` para
   `app/src/main/java/<pacote>/` nos dois projetos.
3. Colar `firebase/manifest-snippet.xml` no manifest de cada app
   (inclui `POST_NOTIFICATIONS`) e pedir a permissão em runtime no
   Android 13+.
4. Assinar os tópicos `atualizacoes-vault` / `atualizacoes-teclado` ou
   enviar por token; testar com mensagem de teste do console
   (Cloud Messaging → Send test message) no aparelho.
5. Conferir: notificação aparece com app fechado, toque abre a URL/app,
   e o aviso de atualização do GitHub continua funcionando sem push.

## Formato do push (data payload)

```json
{ "tipo": "atualizacao|seguranca|backup", "titulo": "...", "corpo": "...", "url": "https://..." }
```

Regra permanente: **nunca** enviar senha, item do cofre, código ou dado
sensível em notificação — push é só aviso ("nova versão", "backup
concluído", "revise a segurança"), o conteúdo fica no app.
