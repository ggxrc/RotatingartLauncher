# Crítica cega — rodada 1
Entrada: critic_input/ (design.md, contrast-report.md, 48 screenshots). Subagente isolado, sem código-fonte.

grave | amoled_06_announcements / AMOLED / fundo da página (painéis esquerdo e direito) | O fundo é um grafite quase preto (aparenta ser bg.surface #0A0A0C), e não #000000. Em amoled_01/03/07 o canvas é preto puro | Fundo AMOLED diferente de preto puro (design.md §6.1)
medio | light_06 e dark_06_announcements / Claro e Escuro / fundo da página | A página usa o tom de superfície em vez de bg.canvas das outras telas | Inconsistência de superfícies entre telas (§5 nível 0)
grave | dark_04_download e amoled_04_download / Escuro e AMOLED / área de conteúdo (WebView) | Painel branco puro com texto preto ocupa quase toda a tela nos temas escuros | Cor fixa que não acompanha o tema
grave | light/dark/amoled_04_download / todos / banner "Login error" | O banner cobre o título da página e corta o ícone do robô no topo | Elemento sobreposto ou cortado
grave | light/dark/amoled_04_download / todos / texto da URL "client_id=…origin%" | A linha passa da borda direita e é cortada | Texto cortado
medio | light/dark/amoled_04_download / todos / abas GOG e Steam | Aba selecionada só com fundo bg.sunken, sem acento; a outra é um retângulo com contorno; raio não é pílula | Estado selecionado (§8) e raios
grave | light/dark/amoled_05_import / todos / cartão "Game File" | Subtítulo termina em "or LÖVE .l…" | Texto cortado
medio | light_05_import / Claro / cartões Step 1/Step 2 e direita | Cartões cinza (bg.sunken) em vez de bg.surface com sombra | Cartão (§8.4, §5 nível 1)
medio | dark_05_import e amoled_05_import / cartões | Sem hairline border.subtle; no AMOLED quase invisíveis | Regra AMOLED 2
medio | todos_05_import / botão "Start Import" desabilitado | Fundo cinza sólido; raio não é pílula | Desabilitado (§8) e botão primário pílula
medio | todos_02_main_selected / botão "Launch Game" | Retângulo ~10 dp, não pílula | Botão primário pílula (§8.1)
menor | amoled_02_main_selected / botão overflow | Sem hairline, quase some | Regra AMOLED 2
medio | todos_03_control_layouts / estado vazio | "New Layout" tonal neutro, não primário; contornados com texto em acento; ícone > 40 dp | Estado vazio (§8.12), secundário (§8.2)
medio | todos_03/_05/_06 / trilho | Rótulos longos extravasam a pílula indicadora | Texto extravasando contêiner
medio | todos_06_announcements / estado de erro | Erro sem título status.error; "Retry" ghost; "No announcements" ao lado | Componente Erro (§8.13)
medio | todas / rótulos e títulos | Title Case em vários rótulos | Princípio sentence case (§1)
grave | _07 a _13 e flow_* / item "Launcher" | Subtítulo cortado "Patch management and advanced …" | Texto cortado
medio | _07 e flow_* / cartões do seletor | Descrições quebram em duas linhas | Seletor: descrição de uma linha (§8.10)
menor | light_07, flow_01 / miniatura "Light" | Miniatura clara sem borda sobre cartão branco | Ajuste fino
medio | flow_04 / tags "By day"/"At night" | Tags sobrepostas às miniaturas | Elemento sobreposto; seletor confuso
medio | flow_04 / cartão Dark | Só AMOLED tem "At night"; nada indica o que está na tela | Seletor (§8.10); confuso
grave | _10_settings_game / slider "Audio Buffer Size" | Trilha inativa ~1,1–1,3:1 | Componente funcional < 3:1
menor | _10_settings_game / valor "Auto" | Negrito e text.primary, não text.secondary | §8.7
menor | _11_settings_launcher / caixa ".NET Runtime" | Monoespaçada fora da escala; ✓ neutro; texto no topo | Tipografia (§4)
grave | _12_settings_advanced / "Verbose Logging" | Subtítulo encosta no interruptor | Encostado/sobreposto
medio | _13_settings_about / item About | Fundo de seleção cortado pela borda inferior | Cortado / safe area
grave | _14_theme_color_dialog / diálogo | Colado no topo e passa da borda inferior | Modal fora da área segura
grave | _14_theme_color_dialog / cursor de saturação | Círculo cortado na borda direita | Elemento cortado
medio | _14_theme_color_dialog / Presets | Última fileira cortada sem indicação de rolagem | Cortado
medio | dark_14, amoled_14 / scrim | Sem escurecimento perceptível | Scrim (§3; §6.5)
medio | amoled_14 / contêiner do diálogo | Sem hairline | Regra AMOLED 2; Modal (§8.9)
TOTAL: grave=11 medio=18 menor=4
