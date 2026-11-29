# Design system de referência

Fonte visual do Free Your Cast. Extraído do mock aprovado (telas Início, Configurações, Log, Sobre, Tema, Idioma e Nome de descoberta), publicado no artefato `c60af688`. Os valores exatos ficam em [`tokens.json`](tokens.json).

Toda implementação que mexe em interface segue este documento e o mock aprovado. Quando um valor não estiver aqui nem no mock, a mudança precisa de decisão do mantenedor, não de palpite.

## Superfície

Produto de TV (superfície `tv`, ver adendo em `docs/PROCESSO.md`). Referência de 1920 × 1080; o aparelho de referência tem painel de 1366 × 768. Navegação só por controle remoto: setas, OK e voltar. Sem toque, mouse ou teclado físico.

## Temas

- **Escuro**: fundo `#0b0f14`, painel `#121922`, cartão `#18212c`, texto `#e6edf3`, destaque `#3ddc84`.
- **Claro**: fundo `#f3f7f4`, painel `#ffffff`, cartão `#e4ece6`, texto `#111a14`, destaque `#17703f`.
- **Automático** (padrão): escuro das 18h às 6h, claro no restante do dia. Para não incomodar com tela clara à noite.

O destaque escuro (`#3ddc84`) não serve como texto sobre fundo claro. Sobre o destaque, o texto usa `onAccent`.

## Componentes

- **Botão voltar e botões redondos**: círculo de 88 px no fundo do cartão, com ícone de 44 px. Usado para voltar, engrenagem (configurações) e GitHub (Sobre e repositório).
- **Linha**: cartão com raio 20, padding `22px 40px`, rótulo à esquerda e valor atual à direita com `›` (ex.: "Tema — Automático ›"). Abre uma tela de seleção ou outra tela.
- **Seletor ligado/desligado**: trilho de 104 × 56 com knob de 40. Ligado: trilho em destaque. Desligado: cartão com borda de 3 px em cinza. Protocolos ainda não implementados aparecem desligados, em cinza, com "Em breve".
- **Lista de seleção**: uma opção por linha, com marca circular de 52 px à direita. A opção escolhida tem borda em destaque e ✓. Toque ou OK seleciona. Listas com mais itens rolam com o controle e a área é focável.
- **Pílula de estado**: rótulo de 22 px em cápsula, fundo cartão, texto cinza.
- **Lista de protocolos (Início)**: linhas separadas por divisória de 2 px. Não há recuo em cascata; todas começam na mesma margem.
- **Bloco de QR**: tile em destaque com raio 24, placa branca com raio 14 e módulos `#0b0f14`. Abre a tela Sobre. O código fica sobre placa branca para leitura por câmera.
- **Terminal de log**: fundo do tema `term`, texto mono de 22 px, linha com carimbo cinza, nível colorido (I, W) e mensagem no texto principal. Rola com o controle, com área focável.
- **Indicador de log ao vivo**: círculo de 88 px com ponto em destaque. Cinza quando o usuário rola para cima (estado pausado, só no receptor em execução).

## Tipografia

Inter, com fallback para `system-ui`. Títulos de tela em 56 px negrito; rótulos de seção em 26 px maiúsculos com espaçamento de 3 px; rótulos e valores de linha em 42 px nas telas de configuração.

## Foco

Todo elemento interativo mostra contorno de 6 px em destaque, com deslocamento de 6 px. Foco invisível é defeito.

## Regras

- Nenhum texto de interface pode quebrar a linha de forma que o item de lista perca a altura de 22 px de respiro.
- Texto e controles precisam de contraste suficiente nos dois temas. Ao escurecer o destaque no tema claro, o texto sobre ele passa a ser `onAccent` (branco).
- Ícones são SVG inline, sem emoji.
- Textos que o usuário digita usam o teclado virtual da TV.
- Protocolos e recursos não implementados aparecem como "Em breve" ou "Planejado", nunca como ligados.

## Referência de implementação

Quando uma Task implementa interface, ela cita os tokens e componentes deste documento e o trecho do mock que segue. Um desvio é emenda da Spec, registrada na PR.
