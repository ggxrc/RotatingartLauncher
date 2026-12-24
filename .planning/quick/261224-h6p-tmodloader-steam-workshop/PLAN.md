# Workshop Steam para tModLoader

1. Reusar SteamSession, PublishedFile e SteamDepotEngine para busca paginada, inscrições e instalação de .tmod. Verificar app, conta e caminhos antes de publicar conteúdo.
2. Compartilhar Mods/enabled.json e Mods/ModPacks/*.json com tModLoader. Ler cabeçalho TMOD e preservar mods externos. Expor uma tela antes de jogar e no menu flutuante.
3. Verificar formatos com testes, conferir diff e executar Actions Safe. Instalar apenas o APK assinado. Não alterar inscrições reais durante testes.

## Artifacts this phase produces
Serviço da Workshop, tela Compose, testes, SUMMARY.md e registro em STATE.md.

<threat_model>
Não passar tokens ao jogo. Restringir a atividade ao app e resolver instalação pelo repositório. Isolar download, validar manifesto e nomes, recusar sobrescrita de arquivos alheios, não habilitar código automaticamente.
</threat_model>

<automated>git diff --check e build Safe no Actions</automated>
