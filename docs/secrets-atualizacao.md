# Secrets e atualização automática

## Notificação de atualização (igual ao Fr7)
O app consulta a release mais recente do GitHub no máximo a cada 6 horas e,
se houver versão maior que a instalada, mostra aviso com botão Baixar.
Não baixa nem instala sozinho; quem confirma é o usuário.

## Secrets do GitHub Actions (assinatura de release)
Criar em: repositório > Settings > Secrets and variables > Actions > New repository secret.
São 4, um passo único de cadastro, valores só lá, nunca no chat nem no código:

1. `RELEASE_KEYSTORE_BASE64` — keystore de release em base64
2. `RELEASE_KEYSTORE_PASSWORD` — senha do keystore
3. `RELEASE_KEY_ALIAS` — alias da chave
4. `RELEASE_KEY_PASSWORD` — senha da chave

Sem os Secrets, o build usa a chave debug atual (mesma assinatura já registrada
no login Google). Com os Secrets, passa a assinar release automaticamente.
Atenção: trocar a chave de assinatura muda o SHA-1; nesse caso é preciso
registrar o novo SHA-1 no cliente OAuth Android do Google Cloud e usuários
precisam desinstalar/reinstalar uma vez. Por isso, só trocar com decisão consciente.

## Caminho adotado (2026-12-29)
A keystore de release foi gerada reempacotando o MESMO certificado que ja assina
o app (SHA-1 AC:4D:ED:F8:7A:6E:06:33:23:F9:A5:22:6B:0C:58:F0:52:D4:61:78),
apenas com senhas fortes novas (formato PKCS12: senha da chave = senha do keystore).
Assim o SHA-1 nao muda, o login Google continua valendo, nao precisa reinstalar
e a atualizacao instala por cima. Os valores dos 4 Secrets foram entregues ao dono
em arquivo confidencial fora do repositorio; `release.keystore` fica local e esta
no .gitignore. Trocar um dia por chave totalmente nova muda o SHA-1: exige registrar
o novo SHA-1 no cliente OAuth Android e desinstalar/reinstalar uma vez.
