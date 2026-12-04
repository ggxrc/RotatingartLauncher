# Crítica cega — rodada r7 (passe de densidade compacta)

Entrada: `trabalho/r7/critic_input/` (design.md, contrast-report.md, 48 capturas). Saída do crítico, sem edição:

```
grave | light_06_announcements / dark_06_announcements / amoled_06_announcements – trilho de navegação, item ativo "Announcements" | O rótulo "Announcements" ocupa toda a largura da pílula ativa (x≈18→226 px numa pílula de 12→231 px) e encosta/passa por cima da borda 2 dp accent.primary nas duas laterais; o "A" inicial e o "s" final ficam colados ao contorno nos três temas. | §8.8b ("a pílula cobre o rótulo mais longo ('Announcements') sem cortá-lo"); texto sobreposto
medio | light_04_download / dark_04_download / amoled_04_download e light_06 / dark_06 / amoled_06 – componente Erro, títulos "Couldn't open GOG sign-in" / "Couldn't load announcements" | O título de erro é renderizado em família condensada estreita (igual aos cabeçalhos de página Title/headline), contrastando visivelmente com a sans larga dos títulos de seção (ex.: "Step 1: Buy the game" em *_05_import); o design.md pede Section (titleLarge/Medium, sans). | §8.13 (título Section `status.error`) e §4 (Section = família Sans)
menor | light_01 / light_02 / dark_01 / dark_02 / amoled_01 / amoled_02 – cartão de jogo, títulos "Terraria", "Celeste", "Stardew Valley", "Tiny Pixel Qu…" | O título do cartão está visivelmente maior que Label Medium: altura de maiúscula ≈28 px (≈15 sp), contra ≈22 px dos rótulos Label Small do trilho; o esperado para 13 sp seria ≈24 px. | §8.5 (título em Label Medium) e §4 (13/16 sp)
menor | light_01 / dark_01 / amoled_01 (e *_02) – painel de detalhe da Game list | A borda inferior do painel fica a ≈43 px (16 dp) da base da tela, enquanto a margem direita é ≈65 px (24 dp); a margem de base de 24 dp não é respeitada. | §5 (margem de página 24 dp nas laterais e na base)
menor | light_05_import / dark_05_import / amoled_05_import – coluna direita (cartões "Game file" / "ModLoader file") | O topo do cartão "Game file" está em y≈148 px, enquanto o cartão "Step 1" da coluna esquerda está em y≈142 px; as duas colunas ficam desalinhadas em ≈2 dp na mesma linha de topo. | §5 (grid 4 pt; alinhamento de topo dos painéis)
TOTAL: grave=1 medio=1 menor=3
```

## Tratamento

- **grave (pílula do trilho):** procede. Trilho 92 → 100 dp, pílula 84 → 96 dp; design.md §8.8b atualizado. Verificado em `r8/screens/*_06_announcements.png`.
- **medio (fonte do título de erro):** não procede no código. `ErrorState` usa `titleMedium`, definido como `TextFamily = FontFamily.SansSerif` 16 sp 600 (Section), a mesma família dos títulos de passo do Import. Nada foi alterado para atender a este item; ele segue registrado para a próxima crítica.
- **menor (margem de base do painel de detalhe):** corrigido, `bottom = 24.dp`.
- **menores (tamanho do título do cartão, ≈2 dp no Import):** não alterados. O cartão usa `labelMedium` 13 sp, como pede o §8.5.

Uma primeira captura r7 com grade de 120 dp (3 colunas) foi arquivada em `trabalho/scratch/r7_screens_3col/` antes da crítica, porque não atingia as 4 colunas pretendidas; a grade passou a 110 dp. Uma primeira captura r8 com pílula de 92 dp ficou em `trabalho/scratch/r8_screens_pill92/`, porque a folga ainda era de ≈3 dp.
