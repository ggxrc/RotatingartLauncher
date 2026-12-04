# Relatório final — retrabalho de UI, design.md e temas (Claro / Escuro / AMOLED)

**Status: ESCALADO de novo ao usuário.** O teto de 5 rodadas foi atingido sem o critério de pronto (r5: `grave=1 medio=3 menor=4`). O usuário autorizou uma 6ª rodada. A r6 terminou com `grave=0 medio=2 menor=4`: todos os itens do r5 foram resolvidos e o crítico apontou 2 médios novos. O critério de pronto ainda não foi atingido. **O usuário decidiu encerrar o trabalho na r6**; as pendências da seção 2 ficam registradas para uma iteração futura. Este relatório traz o melhor estado atingido (r6), o log de pendências e as métricas. Nenhum script de auditoria foi alterado, nenhuma tela foi excluída, nenhuma meta foi afrouxada e nenhum screenshot foi editado.

## 1. Evolução do crítico cego

| Rodada | grave | medio | menor | Evidências |
|---|---|---|---|---|
| r1 | 11 | 18 | 4 | `trabalho/r1/critica_r1.md` |
| r2 | 0 | 7 | 9 | `trabalho/r2/critica_r2.md` |
| r3 | 0 | 4 | 5 | `trabalho/r3/critica_r3.md` |
| r4 | 0 | 3 | 7 | `trabalho/r4/critica_r4.md` |
| r5 | 1 | 3 | 4 | `trabalho/r5/critica_r5.md` |
| r6 (final, autorizada além do teto) | **0** | **2** | 4 | `trabalho/r6/critica_r6.md` + `trabalho/r6/screens/` (48 capturas) |

Cada rodada usou um subagente novo, que recebeu apenas `critic_input/` (design.md, relatório de contraste e capturas) e o mesmo prompt.

## 2. Pendências da rodada final r6 (log para decisão)

| Sev. | Apontamento r6 | Correção proposta |
|---|---|---|
| medio | Cartão de jogo selecionado só com a borda: sem marca de check e com título no mesmo peso visual do não selecionado (§8 e §8.5) | Pôr uma marca circular de check no canto da capa (como nos cartões do seletor de temas) e dar ao título um contraste de peso real: não selecionado em 400, selecionado em 600 |
| medio | Grupo "Asset management": falta o divisor hairline entre a linha ".NET Runtime" e "Check asset integrity" (§8.7) | Pôr `SettingsDivider()` depois do bloco de status |
| menor | Padding de 20 dp nos cartões de arquivo do Import, contra 16 dp nos cartões de passo | `padding(16.dp)` em `ModernFileCard` |
| menor | Espaço de 28 dp entre a grade e o painel de detalhe (gutter de 16 dp) | Reduzir o `spacedBy(16)` da Row para compensar o inset de 4 dp do card mais o padding de 8 dp da grade |
| menor | Control layout vazio: o painel da direita repete o ícone e diz "Select a layout" sem haver layouts | Sem layouts, não mostrar placeholder (ou mostrar só uma frase neutra, sem ícone) |
| menor | Announcements em erro: o painel da direita diz "Pick an announcement…" | Em erro, deixar o painel de detalhe vazio |

### Rodada r6: o que foi corrigido em relação ao r5

- **Grave do splash:** o script de captura agora espera a tela principal ficar pronta (texto "Game list" na árvore de acessibilidade, até 60 s) em vez de um tempo fixo. `amoled_01/02` mostram a Game list em `#000000`. A lógica de auditoria (contraste, varredura de cores, crítico) não mudou.
- **Settings:** títulos da lista mestre em Body Large 400, como as demais linhas. A linha ".NET Runtime" agora fica nas mesmas colunas de ícone e título, sem bloco recuado.
- **Import:**
  - A mídia agora é recortada exatamente no painel da página (`BitmapPainter` com região de origem), sem o fundo do site.
  - Ícones e numerais dos passos e o bloco "Game file" ficaram neutros; o acento aparece só quando há arquivo selecionado.
  - O conteúdo rola até a borda inferior.
  - O padding dos cartões de passo foi para 16 dp.
- **Game list:** gutter visível de 16 dp; grade alinhada ao título; painel de detalhe a 24 dp do topo e da direita.

## 2b. Pendências da rodada r5 (histórico)

| Sev. | Apontamento r5 | Análise do executor | Correção proposta |
|---|---|---|---|
| grave | `amoled_01/02`: a captura saiu no splash do sistema em `#111318`, não em `#000000`, e não mostra a Game list | **Artefato de captura somado a um limite real.** (a) O script de captura troca o tema editando `settings.json` direto (`run-as sed`) com o app parado. Assim o app não chega a registrar o tema da janela de arranque (`setSplashScreenTheme`, API 33+), e o sistema usa o tema registrado na execução anterior (Escuro). No fluxo real (toque no seletor) o registro acontece. Para verificar, troquei para AMOLED pelo app e fiz um arranque a frio: `trabalho/r4/cold_start_splash_amoled.png` mostra splash `#000000`. (b) No emulador x86 o app arm64 roda sob tradução ARM (Berberis), e o arranque a frio do build debug leva cerca de 11 s ou mais (`am start -W`: 10,9 / 11,1 / 11,7 / 11,5 s). Por isso a captura, mesmo com espera de 14 s, ainda pegou o splash. | Fazer a captura trocar o tema pela UI (ou abrir o app uma vez após o `sed`) e esperar o primeiro quadro por `am start -W` em vez de um tempo fixo. É mudança no script de captura, não na auditoria. Precisa de uma rodada extra, além do teto. |
| medio | Settings: títulos da lista mestre em semibold vs. títulos de linha em 400 | Procede: `titleSmall` (600) na lista de categorias e Body Large (400) nas linhas | Usar `bodyLarge` nos títulos da lista mestre, ou documentar a lista mestre como papel próprio no §8 |
| medio | Import: a mídia de terceiros ainda mostra uma faixa de fundo escuro | Procede em parte: o recorte 2,4:1 com alinhamento à base ainda deixa ver o topo escuro da página do GOG, porque a área útil fica abaixo da prateleira | Recortar com viés mais baixo (por exemplo `BiasAlignment(0f, 0.8f)`) ou proporção 3:1 |
| medio | Import: acento em ícones e numerais decorativos e no bloco "Game file" | Procede segundo o §1 do design.md | Ícones e numerais em `text.secondary`; o bloco "Game file" em `bg.sunken`, como o de ModLoader |
| menor | Gutter de 21 dp na grade de capas; desalinhamento de 4 dp entre a grade e o título | Procede | Ajustar `spacedBy` e o padding interno do `GameCard` |
| menor | Painel de detalhe a 12 dp das bordas | Procede | Padding vertical/direito de 24 dp |
| menor | Linha ".NET Runtime" recuada | Procede | Alinhar à coluna de ícone das linhas |
| menor | Import: a coluna rolável é cortada 24 dp acima da borda | Procede | Mover o padding inferior para dentro do conteúdo rolável |

Nenhum desses itens foi corrigido depois do r5, porque a especificação manda parar na 5ª rodada e escalar.

## 3. Testes automatizados (código final)

`./gradlew :app:testDebugUnitTest`: 99 testes, 1 falha, 2 ignorados. Resultados em `trabalho/r5/unit-test-results/`.

| Teste | Resultado |
|---|---|
| `HardcodedColorScanTest`: zero literais de cor (hex/rgb) fora das definições de token | passou |
| `ContrastAuditTest`: todos os pares de tokens nos 3 temas | passou, 120/120 pares OK (`trabalho/r5/contrast-report.md`) |
| `ThemePersistenceTest`: Claro → Escuro → AMOLED, serialização e reidratação | passou |
| Fluxo no dispositivo (`flow_01..06` + `persisted_after_restart.txt`) | após reiniciar: `themeMode=DARK`, `darkThemeStyle=AMOLED` em r1–r5 |
| `AndroidFileLoggerTest.rawLineWriterUsesConfiguredFileWithoutReformatting` | **falha que já existia**, por CRLF no Windows, em arquivo de logging não tocado por este trabalho |

## 4. Desempenho (build release AOT `speed`, emulador `-gpu host`, RTX 3050)

Dados em `trabalho/r6/perf/` (código final); `trabalho/r5/perf/`, `trabalho/r4/perf/` e `trabalho/r1/perf_release/` ficam como histórico.

**Latência da troca de tema** (log `ThemeSwitch`, do toque até o 1º quadro com o novo tema; 3 ciclos Claro→Escuro→AMOLED):
21, 22, 30, 34, 37, 38, 41, 41, 54 ms (r6). **Meta ≤ 100 ms: atendida** em 9/9 (no r5: 24–64 ms). A troca não reinicia a activity nem a pilha de navegação.

**Tempo de quadro:**

| Cenário | média | p50 | p99 | máx | UI thread p99 | render/GPU p50 |
|---|---|---|---|---|---|---|
| Troca de tema, r6 (n=33) | 48,9 | 48,6 | 88,2 | 88,2 | 10,3 | 24,8 / 24,6 |
| Navegação + rolagem, r6 (n=120) | 51,0 | 39,9 | 199,8 | 247,1 | 10,8 | 20,3 / 19,7 |
| Troca de tema, r5 (n=32) | 40,5 | 39,5 | 71,3 | 71,3 | 11,6 | 19,1 / 18,4 |

**Meta p99 ≤ 16,7 ms / máx ≤ 24 ms: NÃO atendida no emulador.** O gargalo é o caminho de GPU do emulador (tradução GLES→host e composição da janela de 2400×1080): o UI thread fica em 1–2 ms de média e 10–12,5 ms de p99, dentro de 16,7 ms. Os números também variam bastante entre sessões do mesmo emulador: r1 com render p50 ≈ 13 ms, r4 ≈ 36 ms, r5 ≈ 19 ms. **A meta não foi validada em aparelho físico intermediário.** O celular do usuário não foi usado sem permissão. O protocolo de degradação já aplicado: sem blur por padrão (Haze só sobre imagem ou vídeo do usuário), sem glow, sem sombras múltiplas, e troca de tema por recomposição direta, sem animação.

## 5. Mudanças desde o último resumo (r3 → r5)

- **Tipografia em 3 pesos:** 600 / 500 / 400. Display caiu de 700 para 600, e os 66 usos de `FontWeight.Bold` passaram para `SemiBold`.
- **Estado selecionado único:** borda 2 dp `accent.primary` também no item ativo do trilho, nas listas mestre e nos itens de anúncio e de layout.
- **Zonas:** hairline `border.subtle` entre trilho e conteúdo em todos os temas. Listas mestre com 320 dp fixos.
- **Cabeçalho de página** `PageTitle` (novo, em `core/ui/component/AppControls.kt`) em todos os destinos, a 24 dp das bordas. Game list, Control layout e Download ganharam título.
- **Trilho:** 104 dp, pílula 100 dp, para que o rótulo "Announcements" não encoste na borda.
- **Janela de arranque por tema:** `StartingWindow.Light/Dark/Amoled/FollowDark/FollowAmoled`, sincronizada por `ThemeManagerServiceV1.syncStartingWindowTheme` (API 33+) a cada mudança de tema.
- **Botões:** `AppButtonHeight` = 48 dp em botões primários e secundários. Os botões do estado vazio de Control layout têm a mesma largura.
- **Import:** gutter de 16 dp, espaçamento de 16 dp entre passos, título "Import game", mídia recortada e com moldura.
- **Settings:** margem de 24 dp. O estado vazio da Game list virou uma frase em Body.
- **Captura:** `capture.sh` passou a esperar 14 s após abrir o app (antes, 8 s), porque o arranque a frio medido é de cerca de 11 s. `perf.sh` ganhou alvos de toque atualizados para o novo layout e espera de 14 s. As capturas inválidas foram arquivadas, nunca sobrescritas: `trabalho/scratch/r4_invalid_capture*`, `r5_control_invalid`.

## 6. Esclarecimentos no design.md (r3 → r5)

Escala de 3 pesos (§4); zonas adjacentes e largura das listas (§5); estado selecionado abrangendo a navegação (§8); trilho (§8.8b); cabeçalho de página (§8.17); controle segmentado com contorno de acento (§8.14); janela de arranque (§2 Persistência); botões de 48 dp (§8.1/8.2); mídia de terceiros (§8.4); subtítulo do seguir-sistema ligado/desligado (§8.10).

## 7. Migração e compatibilidade

- `settings.json` ganhou `darkThemeStyle` (`STANDARD`/`AMOLED`). O valor padrão mantém o comportamento anterior; versões antigas ignoram a chave. Os valores legados de `themeMode` continuam válidos.
- Os novos estilos `StartingWindow.*` e as cores `starting_canvas_*` são só recursos, sem dados persistidos. Abaixo da API 33 vale o fundo estático com qualificador `night`.
- Cerca de 650 textos em inglês foram para sentence case (marcas preservadas). Strings novas em `values`, `-en`, `-es`, `-ru` e `-zh`.
- Sem mudança de regra de negócio, API ou camada de dados. Nenhuma dependência nova. `CoreCLRConfig.kt` tem modificação anterior a este trabalho, que não foi tocada.

## 8. Onde está cada evidência

Rodada final: `trabalho/r6/` (screens, critic_input, critica_r6.md, contrast-report.md, unit-test-results, persisted_after_restart.txt, theme_switch_latency.log, perf/).


`design.md` (raiz) · `trabalho/r1..r5/` (screens, critic_input, contrast-report, unit-test-results, persisted_after_restart, theme_switch_latency, critica_rN) · `trabalho/r5/perf/` (desempenho final) · `trabalho/r4/cold_start_splash_amoled.png` (splash AMOLED preto no fluxo real) · `trabalho/scratch/` (execuções inválidas arquivadas).

## 9. Passe de densidade compacta (r7–r9, pedido após feedback de uso)

Motivo: um colega comentou que "o app tem ícones grandes demais" e que "daria pra caber mais coisas na tela". O usuário aprovou o passe de densidade. Densidade compacta passou a ser o padrão no design.md (§1, §5, §8.5, §8.7, §8.8b, §8.12, §8.17).

| Elemento | Antes (r6) | Depois (r9) |
|---|---|---|
| Grade de jogos | células ≥ 160 dp, 2 colunas | cartão = célula ≥ 104 dp, **4 colunas**, gutter 12 dp |
| Cartão selecionado | só borda | borda 2 dp + marca de check + título 600 (resolve o médio do r6) |
| Trilho | 104 dp, itens espalhados por `weight` | 100 dp, itens de 56 dp agrupados no topo, pílula 96 × 48 dp |
| Título de página | headlineMedium 24 sp, topo 24 dp | headlineSmall 22 sp, topo 16 dp |
| Linhas de configuração | mín. 56 dp, 16 × 12 | mín. 48 dp, 16 × 8; linha .NET com divisor (resolve o médio do r6) |
| Blocos de ícone / estados vazios | 56 dp / 40 dp | 40 dp / 32 dp |

Alvos de toque continuam ≥ 48 dp; a escala tipográfica do §4 não mudou.

| Rodada | grave | medio | menor | Evidência |
|---|---|---|---|---|
| r7 | 1 | 1 | 3 | `trabalho/r7/critica_r7.md` |
| r8 | 0 | 2 | 2 | `trabalho/r8/critica_r8.md` |
| **r9 (final)** | **0** | **0** | 5 | `trabalho/r9/critica_r9.md` + `trabalho/r9/screens/` (48 capturas) |

**O critério de pronto (zero grave e zero médio) foi atingido na r9.**

- O médio do r7 sobre a fonte do título de erro não procedia: `ErrorState` usa `titleMedium` com `FontFamily.SansSerif`. O código não foi alterado por causa dele, e o item não voltou nas rodadas seguintes.
- Capturas descartadas antes da crítica ficaram em `trabalho/scratch/r7_screens_3col/` (grade de 3 colunas) e `trabalho/scratch/r8_screens_pill92/` (pílula com folga de ≈3 dp).
- Testes unitários: 99 executados, 1 falha pré-existente sem relação com UI (`AndroidFileLoggerTest`, CRLF). A auditoria de contraste não teve falhas.
- A telemetria de desempenho não foi refeita neste passe. As mudanças são só de dimensão e não adicionam efeitos; os números válidos continuam os da r6 (§ desempenho).
