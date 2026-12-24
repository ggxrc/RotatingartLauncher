---
status: complete
---
# Steam Workshop para tModLoader

Os commits d03ea5eb e 3aa7c9f7 integram PublishedFile à sessão Steam do launcher, reutilizam SteamDepotEngine para downloads e expõem o gerenciador antes de jogar e pelo menu flutuante do SDL. A Activity privada roda no processo do launcher. O navegador nativo do SteamPatch continua independente e anônimo.

O gerenciador publica arquivos .tmod em Mods, lê o nome interno e usa enabled.json e ModPacks/*.json. Modpacks guardam seleções, sem cópias dos binários. A instalação é explícita e cancelar a inscrição mantém o arquivo. Reinicie o jogo para aplicar mudanças feitas durante a partida.

## Verificação

- tools/TmlModsCheck.kt passou com o compilador Kotlin local, cobrindo seleção de versão, ativação, restauração, nome inseguro, colisão e JSON inválido.
- As chamadas PublishedFile compilaram contra JavaSteam 1.8.0 com JVM 21. git diff --check passou.
- [Testes](https://github.com/ggxrc/RotatingartLauncher/actions/runs/51615690265) e [Safe](https://github.com/ggxrc/RotatingartLauncher/actions/runs/51615690580) concluídos com sucesso. Instalado app-release-safe.apk assinado via phone. Android resolveu a WorkshopActivity no pacote com.app.ralaunch.
- Sem teste de ponta a ponta de busca, inscrição, download e carregamento em partida real. A conta do usuário não foi modificada.
