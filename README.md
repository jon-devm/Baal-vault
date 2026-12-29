# baal vault — Android

App Android instalável do baal vault (v2.7), compatível com o Muse: entrada por conta (Google ou
e-mail) com desbloqueio por digital, cofre criptografado por baixo
(AES-256-GCM, PBKDF2-SHA256 600k), chave de acesso e senha-mestra só como
recuperação, autofill do sistema, backup automático diário no Google Drive
e compartilhamento em lote com aprovação única. Permissão de internet só
para a entrada Google (OAuth) e o upload do arquivo já criptografado ao
Drive; a interface do cofre continua offline.

## Instalar
Baixe `baal-vault.apk`, abra no Android e permita instalar de fontes
desconhecidas se o aparelho pedir. Releases do GitHub são assinadas com a
chave de release via Secrets do Actions (mesmo certificado das versões
instaladas diretamente, então atualiza por cima).

## Entrada: conta + digital (sem tela de senha-mestra)
Registro e reentrada são telas diferentes: sem cofre, aparece o cadastro
(Google ou e-mail); com cofre neste aparelho, aparece só o desbloqueio
(conta, digital automática ao abrir, código se houver, e "Não é você?"
para trocar de conta) — nada de formulário de registro de novo.
Configurações ficam atrás do ícone de engrenagem no topo (conta, segurança,
importação, proteção, backup e compartilhamento), não rolando a tela
principal. Quem criou a conta com e-mail pode **vincular a conta Google
depois**, em Configurações → Vincular conta Google, sem recriar o cofre;
o backup e a chave de recuperação passam ao Drive dessa conta.
Todo envio ao Drive é **verificado por leitura de volta**: o app baixa
`baal-vault-backup.json`, compara o SHA-256 com o cofre local e mostra
"✓ Verificado no Drive" com data, tamanho e hash. Há também o botão
"Verificar backup no Drive" para conferir a qualquer momento. Senha-mestra, código e
chave de acesso ficam em "Outra forma de entrar (recuperação)" e no botão
"Senha-mestra (recuperação)" dentro do cofre — a criptografia é a mesma.
- Conta nova (e-mail ou Google): só criar a conta. O cofre é criado, a
  chave de recuperação é gerada e **salva no Drive automaticamente** (sem
  copiar nada) e o app pede a digital para ativar o desbloqueio. Depois é
  só conta + digital. Cofre que já existia: ao desbloquear com o Drive
  conectado, uma nova chave é gerada, a anterior é invalidada e a nova é
  salva no Drive automaticamente.
- Cofre que já existia: desbloqueie uma vez pela recuperação; o app oferece
  ativar a digital e passa a entrar pela conta.
- E-mail identifica a conta neste aparelho (não há servidor do baal vault);
  quem trava o cofre de verdade é a digital (chave no AndroidKeyStore) e,
  como plano B, chave de acesso/senha-mestra. Entrar com Google valida a
  conta no Google de verdade (OAuth) e já conecta o backup no Drive.

## Backup automático no Drive (diário)
Duas rotas, sempre o mesmo arquivo **criptografado**
`baal-vault-backup.json` — senha em texto aberto nunca sai do aparelho:
1. **Conectar Drive (backup automático)** — funciona já, sem configuração:
   abre o seletor do Android; escolha (ou crie) a pasta do cofre dentro do
   Google Drive e confirme uma única vez. O app guarda a permissão, grava o
   backup na hora, todo dia (JobScheduler, sobrevive a reiniciar) e após
   mudanças no cofre. O app do Drive sincroniza para a nuvem.
2. **Entrar com Google** — OAuth 2.0 + PKCE no navegador, escopos mínimos
   `openid email profile` + `drive.file` (só arquivos que o próprio app
   cria). Cria a pasta "baal vault" no Drive e envia pela API oficial,
   diário e após mudanças. Tokens guardados enrolados por chave do
   AndroidKeyStore.
Botões: **Salvar agora**, **Desconectar** e linhas de status do backup e
da chave de recuperação dentro do cofre.

### Chave de recuperação no Drive (automática)
Ao criar a conta (ou gerar nova chave), ela é salva no Drive sem o usuário
copiar nada: pela entrada Google vai para a **pasta oculta do app**
(`appDataFolder`, escopo `drive.appdata`) — invisível na interface do Drive
e legível só por este app com a conta Google do dono. Pela pasta escolhida
no seletor, vai como arquivo `baal-vault-recovery.json` naquela pasta
(visível, como o backup). Enquanto o Drive não estiver conectado, a chave
fica pendente **criptografada por chave do AndroidKeyStore** no aparelho e
sobe sozinha ao conectar; o cartão na tela principal pede essa conexão uma
única vez. Atenção: quem tiver a chave de recuperação + o backup abre o
cofre — mantenha a conta Google com verificação em duas etapas.

### Entrar com Google já configurado
O ID de cliente OAuth público do app (`com.vsscap.baalvault`, fluxo PKCE,
sem segredo de cliente) já vem embutido no APK: tocar **Entrar com Google**,
escolher a conta e aprovar na tela do Google. O projeto Google Cloud tem a
Drive API ativada. Enquanto a tela de consentimento estiver em modo
**Testing**, só usuários de teste cadastrados conseguem entrar; para abrir
para qualquer usuário é preciso publicar/verificar o app no Google Cloud.
Quem compilar com outra chave de assinatura precisa registrar o SHA-1 dela
num cliente OAuth Android próprio.

## Gerenciador padrão (autofill)
No app, toque **Definir como gerenciador padrão** e confirme nas
Configurações do Android. Depois, em apps e no navegador, o Android oferece
"baal vault — desbloquear"; você desbloqueia com senha-mestra, código,
chave de acesso ou biometria e escolhe a credencial que casa com o site/app.
Ao salvar uma senha nova num app, o Android pode oferecer salvar no baal
vault; ela fica pendente criptografada até você tocar
**Importar salvos do autofill** dentro do cofre desbloqueado.

## Biometria
Desbloqueie o cofre e toque **Ativar biometria**. A chave do cofre é
enrolada por uma chave do AndroidKeyStore que exige digital/rosto forte a
cada uso e invalida se uma nova digital for cadastrada no aparelho.

## Importar
Botão **Importar (Google/Samsung/outros)** aceita:
- **Google Passwords / Chrome / Edge / Microsoft**: CSV exportado
  (`name,url,username,password,note`). Botão **Importar do Google** abre
  passwords.google.com para exportar; depois importe o CSV e apague o arquivo.
- **Samsung Pass**: arquivo `.spass` exportado (Samsung Wallet → Configurações
  → Importar e exportar dados do Samsung Pass). O app pede a senha de
  exportação e descriptografa no aparelho (AES-256-CBC, PBKDF2 70k).
- **Bitwarden, Proton Pass, Dashlane**: JSON de exportação.
- **2FAS, Aegis (cofre sem senha), otpauth://**: códigos TOTP entram como
  nota `TOTP: ...` no item.
- CSV genérico de LastPass/1Password/Apple e similares por nome de coluna.

## Limites reais da plataforma (não é falta de esforço)
- **Passkeys/chaves de acesso não são exportáveis**: Google, Samsung e
  Microsoft não permitem extrair a chave privada de uma passkey para outro
  gerenciador. Login no Google não dá acesso às senhas do Google Password
  Manager por API; o caminho oficial é exportar CSV.
- **Microsoft Authenticator não exporta códigos TOTP** nem passkeys; as
  senhas dele foram descontinuadas em 2025 e migraram para o Microsoft Edge
  (exportar CSV no Edge de computador e importar aqui). Códigos do
  Authenticator só migram recadastrando o 2FA em cada serviço.
- **Provedor de credenciais/passkeys próprio** (Credential Manager) exige
  implementar WebAuthn completo com attestation; não incluído nesta versão
  para não prometer segurança que não foi auditada. O autofill de senhas é o
  caminho oficial e funciona como gerenciador padrão.
- Entrada com Google usa o cliente OAuth embutido; com o consentimento em
  Testing, só usuários de teste cadastrados entram. E-mail + digital e o
  backup automático pela pasta do Drive funcionam para qualquer pessoa.

## Compilar
`./build.sh` (JDK 17 + Android SDK 34) ou GitHub Actions em
`.github/workflows/build-apk.yml`. Também há projeto Gradle equivalente.

## Para vários usuários
- Cada pessoa instala o APK, cria a própria conta (Google ou e-mail) e o
  próprio cofre no aparelho dela. Não há servidor central nem conta
  compartilhada: senhas nunca passam por terceiros.
- Backup de cada usuário vai criptografado para o Google Drive dele.
- Entrar com Google: enquanto o consentimento estiver em Testing, só
  usuários de teste cadastrados entram; o caminho para abrir a todos está
  em `docs/google-publicar-verificar.md`. E-mail + digital funciona já.
- Compartilhar senhas com o próprio Muse é em lote, com aprovação
  única do dono, arquivo criptografado + código por canais separados.
- Releases: tags `v*` geram APK anexado na release pelo workflow
  (`.github/workflows/build-apk.yml`; cópia em `docs/build-apk.workflow.yml`
  porque a integração usada para publicar não tem permissão de workflow —
  se o arquivo não estiver no repo, criar pela interface web do GitHub
  colando o conteúdo da cópia).

## Ponte com o baal keyboard (v1.4)
O teclado baal (br.vss.baalkeyboard) pode pedir uma credencial para o app
em que a pessoa está digitando. Antes de mostrar qualquer tela de
desbloqueio, o vault confere o pacote e o SHA-256 do certificado de
assinatura de quem chamou; chamador não reconhecido é recusado. Depois do
desbloqueio (digital/senha-mestra/código/chave), se só uma credencial casar
com o app alvo ela volta direto e o teclado preenche; se houver várias, a
pessoa escolhe. A credencial volta só como resultado da activity para o
teclado oficial, que a digita no campo e não guarda nada em disco.


## v1.8 — importação direta, backup periódico e segurança reativa
- **Importar de apps e navegadores**: detecta Chrome/Google Passwords, Edge,
  Firefox, Brave, Opera, Samsung Internet/Pass, Bitwarden, 1Password,
  LastPass, Proton Pass, Dashlane e Authenticator instalados, mostra o passo
  de exportação de cada um e abre o app. O Android não permite ler senhas de
  outro app diretamente; o caminho oficial é exportar/compartilhar o arquivo
  **para o baal vault** (ele aparece no menu Compartilhar/Abrir com) ou usar
  o botão Importar. Toda importação tem prévia (lidos/novos/duplicados),
  deduplicação e erro claro sem alterar o cofre em caso de falha. CSV de
  navegador (Chrome/Edge/Firefox/Brave/Opera/Samsung Internet), inclusive
  separador `;` e BOM.
- **Backup Drive periódico escolhido pelo usuário**: manual/ao mudar, 6h,
  12h, diário, 3 dias ou semanal; salvar após cada mudança ligável; somente
  Wi-Fi opcional. JobScheduler persistido (sobrevive a reiniciar) com
  backoff em falha; status mostra frequência, último envio e erro.
- **Segurança reativa**: painel no topo com proteções ativas/inativas
  (digital, backup, chave no Drive, gerenciador padrão, código, senhas
  fracas/reutilizadas), atualizado a cada mudança e a cada 30s, com botão
  de ação em cada dica. Antes a auditoria só rodava ao desbloquear.
- **Login/registro**: nome no cadastro, validação inline de e-mail, estado
  de carregamento sem duplo toque, Enter para continuar, mostrar/ocultar
  senha-mestra, aviso ao trocar de conta com cofre existente.
- Correções: botão de pasta manual sem ação, avatar sem escape, campo de
  senha visível, reimportar o mesmo arquivo, força da senha ao digitar.

## Compatível com o Muse (v2.4, confirmação na v2.7)
O baal vault é **compatível com o Muse**: cada usuário sincroniza o app com
o **próprio Muse** (nunca com o Muse de outra pessoa; nenhum destino vem
pré-configurado) e pode enviar senhas para ele **em lote**, com aprovação
única, arquivo criptografado e código único por canal separado.

### Sincronizar por link
1. No app, em **Conexões → Criar link para meu Muse**, o app gera um código
   de pareamento e uma mensagem pronta; envie para o seu Muse (chat ou
   e-mail dele) pela folha de compartilhamento do Android.
2. O Muse responde com um link no formato
   `baalvault://sync?code=CODIGO&name=NOME&address=EMAIL_MUSE&photo=URL_PUBLICA_DA_FOTO`
   (`photo` pode ficar vazio se ele não tiver foto pública).
3. Cole o link no app e toque **Sincronizar** — ou só toque no link, que o
   Android abre o baal vault já sincronizando (deep link `baalvault://sync`).
   O app confere o código de pareamento, salva nome/endereço e baixa a foto
   do link (só https, com limite de tamanho). Tudo fica só neste aparelho.
   Se o cofre estiver bloqueado, o link fica pendente e a sincronização
   termina sozinha após o desbloqueio.

Não há busca de foto por Gravatar nem por endereço: endereço `@muse.ai`
não tem foto pública, então quem informa nome, endereço e foto é o próprio
Muse do usuário, pelo link. Configuração manual (nome, endereço e foto da
galeria) continua disponível em Conexões.

## v2.6 — backup do Google configurável de verdade
- **Configuração visível e com confirmação**: Configurações → **Backup no
  Google Drive** (ou o botão "Segurança e backup" na tela principal, que
  abre direto nessa seção). Frequência (1h, 6h, 12h, diária, 3 dias,
  semanal ou manual), salvar após cada mudança e somente Wi-Fi salvam na
  hora, com mensagem "✓ Configuração salva" mostrando exatamente o que
  ficou valendo — inclusive antes de conectar o Drive.
- **Estado real na tela**: selo com a frequência na seção, botões conforme
  o estado (conectado/desconectado), agendamento conferido no
  JobScheduler do Android, estimativa do próximo backup e erro de
  agendamento visível em vez de silencioso.
- **Mudança dentro da janela de espera não se perde**: salvar várias vezes
  seguidas agenda um envio de fechamento (job único) em vez de descartar.
- **Falha de backup avisa**: notificação local (sem dado do cofre) quando
  o backup automático falha; permissão pedida ao conectar o Drive.
- Correções: retorno do Google/link de sincronização/importação
  compartilhada não se perde mais na abertura fria do app (fila até a
  interface carregar); desconectar limpa o status antigo; versão do
  Gradle sincronizada com o manifesto.

## v2.7 — confirmação de recebimento, processo simples e contexto para o Muse
Enviar senhas ao próprio Muse virou um fluxo guiado de **3 passos**, com
cartão de status na tela principal mostrando onde você está:

1. **Pacote + contexto** — tocar em **Enviar lote ao meu Muse** (todas as
   senhas já vêm marcadas) gera o lote (`BV-XXXXXX`) e abre o compartilhamento
   com uma mensagem que **explica tudo para o Muse do usuário**: o que é o
   baal vault, que o lote é só para ele, o formato do pacote criptografado,
   que o código vem separado, que ele não deve expor senhas/código e como
   confirmar. O pacote também leva `meta` em texto claro só com id do lote,
   contagem e contexto (nenhuma senha fora do texto cifrado).
2. **Código separado** — o cartão na home mostra o botão
   **2 · Enviar código ao meu Muse**, que monta a mensagem do código único
   (com o lembrete de como confirmar). O código **nunca é salvo no aparelho**:
   vive só em memória até esse envio; se o app fechar antes, gere um lote novo.
3. **Muse confirma** — ao abrir o lote, o Muse responde
   `baalvault://received?batch=BV-XXXXXX&count=N`. Tocar no link (deep link
   novo) ou colar no cartão registra **"✓ seu Muse confirmou o recebimento:
   N de N itens"**, com data. Erro vira
   `baalvault://received?batch=…&count=0&error=…` e o app avisa para gerar
   um lote novo. A confirmação não carrega nenhuma senha.

A mensagem de sincronização de perfil também ganhou o mesmo contexto
(o que é o baal vault, que nenhuma senha vai nela, `%20` no nome).
Contexto completo e permanente para qualquer Muse — sincronização, formato
do pacote, receita de descriptografia e confirmação — em
[`docs/para-o-muse.md`](docs/para-o-muse.md).
