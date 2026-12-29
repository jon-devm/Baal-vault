# baal vault — Android

App Android instalável do baal vault (v1.2): entrada por conta (Google ou
e-mail) com desbloqueio por digital, cofre criptografado por baixo
(AES-256-GCM, PBKDF2-SHA256 600k), chave de acesso e senha-mestra só como
recuperação, autofill do sistema, backup automático diário no Google Drive
e compartilhamento em lote com aprovação única. Permissão de internet só
para a entrada Google (OAuth) e o upload do arquivo já criptografado ao
Drive; a interface do cofre continua offline.

## Instalar
Baixe `baal-vault.apk`, abra no Android e permita instalar de fontes
desconhecidas se o aparelho pedir. Assinatura é de debug (instalação direta);
para Play Store seria preciso keystore de release.

## Entrada: conta + digital (sem tela de senha-mestra)
A tela inicial é a conta: avatar/e-mail, **Desbloquear com digital**,
**Entrar com Google** ou **Continuar com e-mail**. Senha-mestra, código e
chave de acesso ficam em "Outra forma de entrar (recuperação)" e no botão
"Senha-mestra (recuperação)" dentro do cofre — a criptografia é a mesma.
- Conta nova (e-mail ou Google): o cofre é criado, a chave de acesso de
  recuperação aparece uma vez (guardar fora do aparelho) e o app pede a
  digital para ativar o desbloqueio. Depois é só conta + digital.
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
Botões: **Backup agora no Drive**, **Desconectar Drive** e linha de status
com último backup/erro dentro do cofre.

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
- Compartilhar senhas com o baal (assistente) é em lote, com aprovação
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
