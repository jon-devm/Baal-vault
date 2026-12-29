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
