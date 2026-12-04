# Crítica cega — rodada r9 (final do passe de densidade)

Entrada: `trabalho/r9/critic_input/` (design.md, contrast-report.md, 48 capturas). Saída do crítico:

```
menor | light_01_main_noselection.png, light_02_main_selected.png, light_05_import.png, light_07_settings_appearance.png / Claro / cartões de nível 1 (cartões de jogo, painel de detalhe, cartões de passo, grupos de configuração) | Não se percebe sombra em nenhum desses cartões; o cartão branco #FFFFFF sobre canvas #F7F8FA quase desaparece, e a borda dos cartões de jogo e do painel de detalhe é quase invisível | §2 Claro "uma sombra suave por nível" e §5 tabela de elevação, nível 1 = bg.surface + sombra 1 dp
menor | light_07/dark_07/amoled_07_settings_appearance.png / todos os temas / seletor de temas | Os três cartões Light/Dark/AMOLED ficam aninhados no grupo com ≈16 dp de padding, mas usam praticamente o mesmo raio do grupo externo (≈16 dp, lg); o raio interno não diminui | §5 "elementos aninhados usam o raio externo menos o padding"
menor | light_13/dark_13/amoled_13_settings_about.png / todos os temas / bloco de ícone "Rotating Art Launcher" | O bloco do ícone tem ≈48 dp (≈125 px), enquanto os blocos equivalentes do Import ("Game file"/"ModLoader file") têm ≈40 dp e cantos com arredondamento diferente | §1 "ícones de bloco 40 dp" e consistência de raio entre telas
menor | light_10_settings_game.png, light_12_settings_advanced.png (e dark_/amoled_) / todos os temas / linha "Thread affinity - Big Core" | Rótulo com iniciais maiúsculas no meio da frase ("Big Core"), quebrando o sentence case das demais linhas | §1 Texto: sentence case
menor | light_01 vs light_03 / light_06 (idem dark_/amoled_) / placeholder da área de detalhe | Na Game list o "Please select a game" fica num cartão de raio lg com margens 16/24 dp (e hairline no Escuro/AMOLED); em Control layout e Announcements o placeholder equivalente fica direto no canvas, em altura total, sem cartão nem raio | Consistência de bordas e raios entre telas (§5 e §8.4)
TOTAL: grave=0 medio=0 menor=5
```

**Critério de pronto atingido:** zero `grave` e zero `medio`. Os 5 itens `menor` ficam registrados como pendências finas.
