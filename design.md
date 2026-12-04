# RA Launcher — Sistema de design

Fonte única da verdade da interface do RA Launcher (launcher Android, em paisagem, que roda jogos .NET/FNA como Terraria, Celeste e Stardew Valley).
O código espelha este documento em `app/src/main/java/com/app/ralaunch/core/theme/`:

| Arquivo | Conteúdo |
|---|---|
| `DesignTokens.kt` | Valores de cor (Claro / Escuro / AMOLED), espaçamento, raios, tokens fixos de overlay e ilustração. Kotlin puro, testável em JVM. |
| `Color.kt` | `AppColorTokens` (tokens em `Color` do Compose) e `OverlayColors`. |
| `Theme.kt` | `RaLaunchTheme` / `RaLaunchAppTheme`, mapeamento token → Material 3, barras do sistema, telemetria de troca. |
| `ThemeResolution.kt` | Resolução da preferência persistida para a variante renderizada. |
| `Typography.kt`, `Shape.kt` | Escala tipográfica e raios. |

Nenhuma tela usa cor literal: cores vêm de `MaterialTheme.colorScheme` (derivado dos tokens) ou de `AppTokens.colors`. O teste `HardcodedColorScanTest` garante isso.

---

## 1. Princípios visuais

**A capa do jogo é a única cor alta da tela.** O launcher é uma estante: o cromado (barra lateral, painéis, listas) fica em neutros grafite frios e silenciosos, e a arte dos jogos carrega a cor. O acento ("Lagoon", ciano-petróleo) aparece só onde há ação ou seleção.

- **Densidade:** compacta (padrão). Paisagem com três zonas (trilho de navegação · conteúdo · painel de detalhe). O conteúdo ganha a tela: cartões de capa a partir de 104 dp (4 colunas na grade em 2400 × 1080 a 420 dpi), linhas de configuração com 48 dp de altura mínima, linha superior das páginas a 16 dp, ícones de bloco 40 dp e de estado vazio 32 dp. A compactação nunca reduz alvo de toque abaixo de 48 × 48 dp nem tamanho de texto abaixo da escala do §4.
- **Hierarquia:** (1) título do jogo ou da página em Display/Title condensado; (2) rótulos de seção em Section; (3) corpo; (4) legendas em `text.muted`. Nunca mais que três pesos por tela.
- **Elevação:** profundidade por degraus de superfície, não por brilho. Sem glow, sem gradientes decorativos, sem glassmorphism sobre o fundo padrão (o desfoque só existe quando o usuário define imagem/vídeo de fundo).
- **Movimento:** só em resposta ao toque (pressionar, selecionar, abrir). 120–200 ms, curvas padrão, sem molas com quique. `Remove animations` do sistema zera as durações.
- **Texto:** sentence case, sem CAIXA ALTA em rótulos, sem rótulos decorativos acima de títulos.

## 2. Temas

| Tema | Fundo base | Regra |
|---|---|---|
| **Claro** | `#F7F8FA`, cartões `#FFFFFF` | Uma sombra suave por nível; texto quase-preto `#111318`. |
| **Escuro** | Grafite `#111318` | Superfícies escalonadas (+1 degrau por nível) e hairline `border.subtle`; acento dessaturado. |
| **AMOLED** | `#000000` puro | Sombras são invisíveis: hierarquia **obrigatoriamente** por degraus (`#0A0A0C`, `#121216`, `#1A1A1F`) + hairline de 1 px. |

**Persistência.** `settings.json` guarda `themeMode` (`LIGHT` · `DARK` · `FOLLOW_SYSTEM`) e `darkThemeStyle` (`STANDARD` · `AMOLED`). AMOLED é `DARK + AMOLED`; com `FOLLOW_SYSTEM`, `darkThemeStyle` define o estilo noturno. Versões antigas do app leem o arquivo normalmente (ignoram a chave nova). O arquivo é lido de forma síncrona em `Application.onCreate` e hidrata `AppThemeState` antes do primeiro quadro de qualquer activity. A janela de arranque do sistema (desenhada antes de qualquer código do app) também segue o tema: a cada mudança o app registra, via `SplashScreen.setSplashScreenTheme` (API 33+), um dos temas `StartingWindow.*` cujo fundo é o `bg.canvas` da variante (Claro `#F7F8FA`, Escuro `#111318`, AMOLED `#000000`; com seguir-sistema, o fundo resolve pelo modo noturno do sistema). Abaixo da API 33 vale o fundo estático com qualificador `night`.

**Troca ao vivo.** O seletor atualiza `AppThemeState` (recomposição no lugar, sem `recreate()`, pilha de navegação preservada) e depois grava em disco. `RaLaunchTheme` também atualiza ícones da status/navigation bar e o fundo da janela. Mudança de modo do sistema com "Seguir sistema" não recria a activity.

## 3. Tokens semânticos de cor

| Token | Claro | Escuro | AMOLED |
|---|---|---|---|
| `bg.canvas` | `#F7F8FA` | `#111318` | `#000000` |
| `bg.surface` | `#FFFFFF` | `#181B21` | `#0A0A0C` |
| `bg.elevated` | `#FFFFFF` | `#20242B` | `#121216` |
| `bg.sunken` | `#EEF0F4` | `#272B33` | `#1A1A1F` |
| `text.primary` | `#111318` | `#E8EAEF` | `#ECEDF0` |
| `text.secondary` | `#454A55` | `#B3B8C2` | `#B0B3BB` |
| `text.muted` | `#5C6270` | `#8F95A1` | `#8A8D96` |
| `border.subtle` | `#E1E4EA` | `#2B2F38` | `#26262D` |
| `border.strong` | `#7D8390` | `#737986` | `#686B75` |
| `accent.primary` | `#00727C` | `#62C3C7` | `#6CD0D3` |
| `accent.onPrimary` | `#FFFFFF` | `#062A2D` | `#062A2D` |
| `accent.container` | `#D6EFF0` | `#163A3D` | `#0F2A2C` |
| `accent.onContainer` | `#00363B` | `#BDE9EA` | `#C2EEEF` |
| `status.success` | `#1B7A3E` | `#6FCB8C` | `#72D190` |
| `status.onSuccess` | `#FFFFFF` | `#06290F` | `#06290F` |
| `status.warning` | `#8A5700` | `#E5B458` | `#E9B95C` |
| `status.onWarning` | `#FFFFFF` | `#2E1E00` | `#2E1E00` |
| `status.error` | `#B3261E` | `#FF8E85` | `#FF938A` |
| `status.onError` | `#FFFFFF` | `#3A0905` | `#3A0905` |
| `status.errorContainer` | `#FCE4E2` | `#3A1A18` | `#2A1210` |
| `status.onErrorContainer` | `#5C0F0A` | `#FFD9D5` | `#FFD9D5` |
| `scrim` | `#111318 @ 40%` | `#000000 @ 60%` | `#000000 @ 70%` |
| `skeleton.base` | `#E9ECF1` | `#20242B` | `#121216` |
| `skeleton.highlight` | `#F5F6F9` | `#2A2F37` | `#1C1C22` |

| Primeiro plano | Mín. | Claro (pior fundo) | Escuro (pior fundo) | AMOLED (pior fundo) |
|---|---|---|---|---|
| `text.primary` | 4.5 | 16.29 (sunken) | 11.79 (sunken) | 14.81 (sunken) |
| `text.secondary` | 4.5 | 7.79 (sunken) | 7.13 (sunken) | 8.26 (sunken) |
| `text.muted` | 4.5 | 5.36 (sunken) | 4.72 (sunken) | 5.23 (sunken) |
| `accent.primary` | 4.5 | 4.98 (sunken) | 6.86 (sunken) | 9.58 (sunken) |
| `status.success` | 4.5 | 4.72 (sunken) | 7.16 (sunken) | 9.28 (sunken) |
| `status.warning` | 4.5 | 5.34 (sunken) | 7.44 (sunken) | 9.54 (sunken) |
| `status.error` | 4.5 | 5.73 (sunken) | 6.39 (sunken) | 8.08 (sunken) |
| `border.strong` | 3.0 | 3.33 (sunken) | 3.25 (sunken) | 3.26 (sunken) |
| `accent.onPrimary` sobre `accent.primary` | 4.5 | 5.68 | 7.37 | 8.43 |
| `accent.onContainer` sobre `accent.container` | 4.5 | 10.98 | 9.38 | 12.08 |
| `status.onSuccess` sobre `status.success` | 4.5 | 5.38 | 7.96 | 8.44 |
| `status.onWarning` sobre `status.warning` | 4.5 | 6.10 | 8.45 | 8.88 |
| `status.onError` sobre `status.error` | 4.5 | 6.54 | 7.75 | 8.02 |
| `status.onErrorContainer` sobre `status.errorContainer` | 4.5 | 11.35 | 12.04 | 13.53 |

**Mapeamento para Material 3** (componentes de biblioteca usam isto automaticamente): `primary` = accent.primary · `primaryContainer` = accent.container · `background`/`surface`/`surfaceDim`/`surfaceContainerLowest` = bg.canvas · `surfaceContainerLow`/`surfaceContainer` = bg.surface · `surfaceContainerHigh`/`surfaceBright` = bg.elevated · `surfaceContainerHighest`/`surfaceVariant`/`secondaryContainer` = bg.sunken · `onSurface` = text.primary · `onSurfaceVariant`/`secondary` = text.secondary · `outline` = border.strong · `outlineVariant` = border.subtle · `tertiary` = status.success · `error*` = status.error* · `surfaceTint` = transparente (sem tingimento tonal; mantém o AMOLED preto).

**Acento personalizado.** O usuário pode escolher uma cor de tema. `DesignTokens.palette(variant, seed)` usa só o matiz (e saturação limitada) da semente e procura a luminosidade que mantém ≥ 4,6:1 contra todos os fundos e contra `accent.onPrimary`. Nos temas escuros a saturação é reduzida (×0,75). Sementes acromáticas e a antiga semente padrão (`#6750A4`) usam o Lagoon.

### Contraste verificado (WCAG 2.x)

Pior caso de cada primeiro plano contra os quatro fundos (`canvas`, `surface`, `elevated`, `sunken`). Gerado de `DesignTokens.kt`; o teste `ContrastAuditTest` reprova qualquer par abaixo do mínimo e varre 24 matizes de acento personalizado nos três temas.

## 4. Tipografia

Display e Title usam a sans condensada do sistema (`sans-serif-condensed`, Roboto Condensed no Android padrão): letras altas e estreitas, como a lombada de uma caixa de jogo, que acomodam títulos longos em painéis de paisagem sem embarcar fonte (0 KB no APK). O restante usa a sans do sistema. Tamanhos em `sp` (respeitam `fontScale`).

| Papel | Slot Material | Família | Tamanho / altura | Peso | Tracking |
|---|---|---|---|---|---|
| Display | displayLarge / Medium / Small | Condensada | 40/44 · 34/38 · 28/32 | 600 | −0,6 · −0,4 · −0,3 |
| Title | headlineLarge / Medium / Small | Condensada | 26/30 · 24/28 · 22/26 | 600 | −0,2 · −0,2 · −0,1 |
| Section | titleLarge / Medium / Small | Sans | 18/24 · 16/22 · 15/20 | 600 | −0,1 · 0 · +0,1 |
| Body | bodyLarge / bodyMedium | Sans | 15/22 · 14/20 | 400 | +0,1 · +0,15 |
| Caption | bodySmall | Sans | 12/16 | 400 | +0,25 |
| Label | labelLarge / Medium / Small | Sans | 14/18 · 13/16 · 11/14 | 500 | +0,1 · +0,2 · +0,4 |

A escala inteira usa exatamente três pesos — 600 (Display, Title, Section), 500 (Label) e 400 (Body, Caption) — e nenhum componente define peso fora dela; o contraste entre Display e Section vem de tamanho e família, não de peso.

Regras: títulos de seção em `text.primary` (não em acento); valores e legendas em `text.secondary`/`text.muted`; nunca colorir uma palavra isolada de um título.

## 5. Espaçamento, layout e raios

- **Grid:** base 4 pt, ritmo de 8 pt. Escala `Space`: 2 · 4 · 8 · 12 · 16 · 24 · 32 · 48.
- **Margem de página (paisagem):** 24 dp nas laterais e na base, 16 dp no topo (linha do cabeçalho de página e do topo dos painéis de detalhe); gutter entre colunas 12 dp; padding interno de cartão 16 dp; linha de lista 16 dp horizontal × 8 dp vertical, altura mínima 48 dp.
- **Alvo de toque:** mínimo 48 × 48 dp.
- **Safe areas:** conteúdo respeita `WindowInsets.safeDrawing` (recorte de câmera em `shortEdges`, barra de gestos); fundos podem sangrar sob as barras.
- **Larguras de referência:** compacta 360 dp · padrão 390 dp · grande 430 dp (altura útil em paisagem); painéis de lista (coluna mestre de Control layout, Announcements e Settings) têm largura fixa de 320 dp em todas as telas.
- **Zonas adjacentes:** trilho, painel de lista e conteúdo são separados por hairline vertical `border.subtle` em **todos** os temas — no Claro dois níveis 1 lado a lado não teriam sombra entre si e virariam um bloco único.

| Raio | Valor | Uso |
|---|---|---|
| `sm` | 6 dp | chips, inputs, badges, amostras de cor |
| `md` | 10 dp | linhas selecionáveis, miniaturas, botões retangulares |
| `lg` | 16 dp | cartões, painéis, grupos de configuração |
| `xl` | 24 dp | diálogos e bottom sheets |
| `pill` | 50 % | botões primários, tags |

O raio cresce com o tamanho do contêiner; elementos aninhados usam o raio externo menos o padding.

### Elevação por tema

| Nível | Uso | Claro | Escuro | AMOLED |
|---|---|---|---|---|
| 0 | Página | `bg.canvas` | `bg.canvas` | `bg.canvas` (#000) |
| 1 | Cartões, painéis, trilho | `bg.surface` + sombra 1 dp | `bg.surface` + hairline `border.subtle` | `bg.surface` + hairline `border.subtle` |
| 2 | Menus, diálogos, sheets | `bg.elevated` + sombra 6 dp | `bg.elevated` + hairline | `bg.elevated` + hairline |
| — | Poços, inputs, trilhas | `bg.sunken` | `bg.sunken` | `bg.sunken` |

## 6. Regras do AMOLED

1. `bg.canvas` é `#000000` exato — nada de tingimento tonal (`surfaceTint` transparente) nem gradiente sobre ele.
2. Todo contêiner que flutua sobre o preto tem hairline de 1 px em `border.subtle`; a hierarquia nunca depende só de sombra.
3. **Anti "black smearing":** listas e grades roláveis não alternam blocos de preto puro com branco puro. Itens em rolagem ficam sobre `bg.surface` (#0A0A0C), não sobre o preto, e o texto principal é `#ECEDF0` (não `#FFFFFF`), reduzindo o arrasto de pixels que precisam ligar a partir do zero.
4. Skeletons usam `#121216 → #1C1C22`, nunca cinza claro.
5. Scrims de modal são preto 70 %; o conteúdo atrás não vira cinza.

## 7. Tokens fixos (fora do tema)

Superfícies que ficam sobre o quadro do jogo ou sobre arte e por isso não acompanham o tema, definidas em `DesignTokens.Overlay` / `Illustration`: texto sobre mídia (branco, 80 %, 60 %), scrim de mídia (preto), canvas do editor de controles (`#2D2D2D`), xadrez de transparência, cores padrão de controles virtuais (persistidas nos layouts), linhas-guia de encaixe, níveis do overlay de log, paleta do mural de patrocinadores (céu estrelado, sempre escuro) e amostras do seletor de cor (conteúdo do usuário).

## 8. Componentes

Estados obrigatórios em todos os temas: **padrão**, **pressionado** (escala 0,97 ou ripple `accent.primary` 12 %), **foco** (anel 2 dp `accent.primary`), **selecionado** (borda 2 dp `accent.primary` + marca; vale para cartões e rádios — marca = check — e também para o item ativo de navegação no trilho e nas listas mestre — preenchimento `accent.container`, conteúdo `accent.onContainer` e ícone preenchido como marca; o segmento ativo do controle segmentado segue a mesma regra), **desabilitado** (o controle inteiro, fundo e conteúdo, a 38 % de opacidade do seu próprio tom — nunca troca para um cinza neutro), **carregando** (skeleton), **vazio**, **erro**.

1. **Botão primário** — `accent.primary` / `accent.onPrimary`, pílula, altura mínima 48 dp em todas as telas e diálogos (`AppButtonHeight`), Label Large.
2. **Botão secundário** — contorno 1 dp `border.strong`, texto `text.primary`, pílula, altura mínima 48 dp; empilhado com outros botões, todos com a mesma largura.
3. **Botão ghost** — sem contêiner, texto `accent.primary`; ripple só no toque.
4. **Cartão** — `bg.surface`, raio `lg`, elevação nível 1. Selecionado: borda 2 dp acento; sem glow. Capturas de tela de terceiros dentro de um cartão são mídia: recortadas exatamente na região da página a que o passo se refere (sem o fundo da página em volta), largura total do cartão, raio `md` e moldura hairline `border.subtle` — nunca uma faixa de fundo alheio ocupando a largura.
5. **Cartão de jogo** — largura mínima 104 dp (o cartão ocupa a célula inteira, sem recuo); capa quadrada em `bg.sunken` raio `md` com 6 dp de respiro; título em Label Medium `text.primary` (1 linha, reticências), padding 8 dp. Selecionado: borda 2 dp acento + marca circular de check 20 dp (`accent.primary` / `accent.onPrimary`) no canto superior direito da capa, como nos cartões do seletor de temas, e título em 600.
6. **Input** — fundo `bg.sunken`, borda 1 dp `border.strong` (≥ 3:1), foco 2 dp acento, erro 2 dp `status.error` + mensagem Caption.
7. **Lista / linha de configuração** — 16 × 8 dp, altura mínima 48 dp, ícone 20 dp em `text.secondary`, título Body Large `text.primary`, subtítulo Caption `text.secondary`, valor em `text.secondary`, divisor hairline `border.subtle` recuado 16 dp. Grupos em cartão `bg.surface` raio `lg`, título de grupo em Section `text.primary` fora do cartão.
8. **Badge / tag** — pílula, Label Small; neutro `bg.sunken`/`text.primary`; status `status.*` com `status.on*`.
8b. **Trilho de navegação** — 100 dp de largura em `bg.surface`, hairline `border.subtle` na borda direita em todos os temas; itens de 56 dp de altura agrupados no topo (16 dp de margem, 4 dp entre itens), ícone 22 dp e rótulo Label Small em 1 linha; item ativo é uma pílula 96 × 48 dp (raio `lg`) em `accent.container` com borda 2 dp `accent.primary`, ícone preenchido e rótulo `accent.onContainer` — a pílula deixa ≥ 4 dp livres entre o rótulo mais longo ("Announcements") e a borda de 2 dp.
9. **Modal / bottom sheet** — `bg.elevated`, raio `xl`, scrim do tema (dim da janela do diálogo = alfa de `scrim`); AMOLED e Escuro com hairline. Margem mínima de 16 dp acima e abaixo: em paisagem o conteúdo do modal se dimensiona pela altura da tela.
10. **Seletor de temas** (Configurações › Aparência › Tema) — três cartões lado a lado, cada um com uma miniatura do próprio launcher (trilho, grade de capas, painel com botão primário) pintada com a paleta daquele tema e contornada por hairline `border.subtle`. Abaixo da miniatura: nome (Section, 1 linha) e descrição curta (Caption, **1 linha**). Selecionado: borda 2 dp acento + marca circular com check; não selecionado: borda 1 dp `border.subtle` + círculo vazio `border.strong`. Toque aplica ao vivo, com háptico `CLOCK_TICK`, e grava. Abaixo, o interruptor **Seguir tema do sistema**. Ligado, há dois cartões ativos ao mesmo tempo: Claro (tag "De dia") e o estilo noturno escolhido, Escuro ou AMOLED (tag "À noite"); as tags são pílulas `accent.container` numa linha própria abaixo da descrição (nunca sobre a miniatura nem disputando largura com o nome). Essa linha fica sempre reservada, em qualquer modo, para que ligar e desligar o interruptor não desloque o layout. Tocar no outro cartão escuro troca o estilo noturno; tocar em Claro desliga o seguir-sistema. Com o interruptor ligado, o subtítulo diz qual tema está na tela agora (o sistema decide); desligado, ele descreve o que o interruptor faz ("Claro de dia, seu estilo escuro à noite"), porque aí o tema na tela é o do cartão marcado logo acima. Desligar o interruptor congela o tema que está na tela (nenhuma mudança visível). Semântica: grupo de rádio, cada cartão com descrição acessível.
11. **Skeleton** — retângulos raio `sm` em `skeleton.base` com faixa `skeleton.highlight` (1,2 s); estático com Remove animations.
12. **Estado vazio** — ícone 32 dp `text.muted`, uma frase em Body `text.secondary` dizendo o que fazer, um botão primário com a ação.
13. **Erro** — título Section `status.error`, explicação Body `text.secondary` (o que aconteceu e como resolver), ação primária "Tentar de novo".
14. **Controle segmentado** (ex.: origem GOG / Steam) — pílula com contorno 1 dp `border.strong`; segmento ativo em `accent.container` / `accent.onContainer` com check e contorno `accent.primary` (estado selecionado, §8); inativo transparente com `text.primary`.
15. **Slider** — trilha ativa e polegar em `accent.primary`; trilha inativa em `border.strong` (≥ 3:1 contra qualquer superfície); valor atual em Body `text.secondary` à direita do título.
16. **Conteúdo web embutido** (login GOG) — a WebView usa o fundo `bg.canvas`, recebe escurecimento algorítmico nos temas escuros e, se a página não carregar, é substituída pelo componente Erro do app (nunca pela página de erro do navegador). Mensagens de erro ficam numa faixa no fluxo do layout, acima do conteúdo, nunca sobrepostas a ele.
17. **Cabeçalho de página** — todo destino de primeiro nível (Game list, Control layout, Download, Import, Announcements, Settings) abre com o nome do destino em Title (headlineSmall condensado, 22 sp, 600, `text.primary`), a 24 dp da borda esquerda e 16 dp da borda superior da sua zona, sem divisor abaixo; um contador ou ação opcional fica alinhado à direita na mesma linha.

## 9. Acessibilidade e desempenho

- Contraste: texto ≥ 4,5:1; texto grande, ícones funcionais e bordas de input ≥ 3:1 — verificado por `ContrastAuditTest`.
- Alvos ≥ 48 dp; tamanhos em `sp`; `ANIMATOR_DURATION_SCALE = 0` desliga transições do seletor.
- Orçamento: quadro p99 ≤ 16,7 ms e máx ≤ 24 ms; troca de tema ≤ 100 ms (medida por `ThemeSwitchTelemetry`, log `ThemeSwitch latency_ms=…`). Se estourar: remover desfoque/gradientes, depois trocar a transição por corte direto — nunca abrir mão de contraste, tokens, persistência ou do preto do AMOLED.
