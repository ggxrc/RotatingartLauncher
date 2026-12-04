# Crítica cega — rodada r8

Entrada: `trabalho/r8/critic_input/` (design.md, contrast-report.md, 48 capturas). Saída do crítico:

```
medio | Game list (light_01/02, dark_01/02, amoled_01/02) / todos os temas / Cartão de jogo | Cada cartão da grade de 4 colunas mede ≈272 px ≈ 104 dp (pitch de 316 px), abaixo da largura mínima de 110 dp | design.md §1 ("cartões de capa a partir de 110 dp") e §8.5 ("largura mínima 110 dp")
menor | Game list (light_01, dark_01, amoled_01) / todos os temas / Grade de cartões | Espaço entre colunas de cartões ≈43 px (≈16 dp), maior que o gutter de 12 dp; espaço grade→painel de detalhe ≈33 px (≈12,5 dp); os dois espaçamentos horizontais da mesma tela não batem | design.md §5 ("gutter entre colunas 12 dp")
medio | Settings › Launcher (light_11, dark_11, amoled_11) / todos os temas / Linha ".NET Runtime (10.0.4)" do grupo Asset management | A linha tem ≈117 px (≈44,6 dp), abaixo do mínimo de 48 dp e ≈12 px mais baixa que as linhas vizinhas do mesmo cartão (≈127–129 px) | design.md §1/§5/§8.7 (linha de configuração com altura mínima 48 dp)
menor | Import game (light_05, dark_05, amoled_05) / todos os temas / Colunas de cartões | Topo do cartão "Game file" (coluna direita, y≈148) fica ≈6 px abaixo do topo do cartão "Step 1: Buy the game" (coluna esquerda, y≈142); as colunas não alinham no topo | design.md §5 (grid 4 pt, alinhamento da linha superior a 16 dp)
TOTAL: grave=0 medio=2 menor=2
```

## Tratamento (todos procedentes)

- **Largura do cartão:** o recuo interno de 4 dp foi removido. Agora o cartão é a célula da grade (mínimo 104 dp, 4 colunas de ≈107 dp) e o design.md diz 104 dp e "o cartão ocupa a célula inteira".
- **Gutter:** a grade usa 12 dp entre colunas, nas bordas e até o painel de detalhe.
- **Linha .NET:** cada linha de status tem `heightIn(min = 48.dp)`, como as demais linhas.
- **Import:** o topo da coluna direita passou de 40 para 38 dp (linha de 26 sp do título + 12 dp), alinhado ao cartão "Step 1".
