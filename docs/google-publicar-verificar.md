# Publicar/verificar o app Google para outros usuários

Estado atual: projeto Google Cloud `baal-vault-519202`, Drive API ativada,
tela de consentimento em **Testing** (só usuários de teste entram com Google).
E-mail + digital e backup pela pasta do Drive já funcionam para qualquer pessoa.

## Próximos passos (dono do projeto, no Google Cloud Console)
1. **Branding/consentimento**: nome do app, e-mail de suporte, logo e domínios
   autorizados conferidos em APIs e serviços → Tela de consentimento OAuth.
2. **Escopos**: manter só `openid email profile` + `drive.file`.
   `drive.file` é escopo não sensível (só arquivos criados pelo app),
   o que normalmente dispensa a verificação pesada de escopos restritos.
3. **Publicar**: na tela de consentimento, mudar o status de Testing para
   **In production** (Publish app). Se o Google pedir verificação, enviar
   justificativa curta: app de cofre de senhas, backup criptografado no
   Drive do próprio usuário, sem acesso a arquivos de terceiros.
4. **Política de privacidade**: publicar uma página pública (pode ser no
   GitHub Pages deste repositório) explicando que o cofre fica no aparelho,
   o backup vai criptografado ao Drive do usuário e nenhum dado é vendido
   ou compartilhado. O Google costuma exigir essa URL para produção.
5. **Testar com conta fora da lista de teste** após publicar: entrar com
   Google, aprovar, conferir backup criado na pasta "baal vault" do Drive.
6. **Assinatura**: o cliente OAuth Android está ligado ao SHA-1 da chave
   atual. Se trocar a chave (release/Play Store), registrar o novo SHA-1
   num cliente OAuth Android antes de distribuir, senão o login quebra.

## O que NÃO fazer
- Não pedir escopo amplo de Drive (`drive`/`drive.readonly`): dispara
  verificação restrita e assusta o usuário.
- Não embutir segredo de cliente: o fluxo é PKCE, sem segredo.
