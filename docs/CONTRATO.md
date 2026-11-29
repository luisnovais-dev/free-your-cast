# Contrato de comportamento

Este documento define **o que** o app deve fazer para substituir a pilha de espelhamento de fábrica sem piorar a rede da TV. Ele é a fonte de comportamento para as Specs e para a verificação final de cada ticket. Não contém código: o *como* fica na implementação.

Todo requisito é numerado (`C-nn`) e testável. Um requisito sem forma de verificação é marcado como **a validar**, e não pode virar critério de aceite antes de ganhar método de verificação.

Termos genéricos usados aqui, no lugar de nomes de produtos:

| Termo | Significado |
|---|---|
| pilha de espelhamento de fábrica | o stack de espelhamento que vem pré-instalado na TV |
| receptor proprietário pré-instalado / app de recepção original | o app que este projeto substitui |
| chip Wi-Fi 2.4 GHz de baixo custo / SoC white-label | o hardware-alvo: rádio único 1T1R 2.4 GHz |
| receptor Wi-Fi Direct / grupo P2P | o grupo Wi-Fi Direct (GO) que anuncia a disponibilidade |
| STA | a interface de cliente Wi-Fi da TV (a conexão com o AP da rede local) |

Referências de interoperabilidade usadas à vontade neste documento (são protocolos e plataformas, não produtos do fabricante da TV): Miracast, Wi-Fi Direct, Wi-Fi Display, AirPlay (Apple), Google Cast, DLNA/UPnP, RAOP, mDNS, SSDP; fontes em Android, iOS, macOS e Windows.

---

## 1. Comportamento de referência (o que a pilha de fábrica faz certo)

Estes fatos foram medidos em hardware real e definem o alvo que o app deve replicar.

**1.1 Disponibilidade em boot.** Ao ligar a TV, a pilha de espelhamento sobe um grupo Wi-Fi Direct (GO) automaticamente e permanece em **escuta passiva**, sem depender de o usuário abrir nenhum app.

**1.2 Canal único (SCC).** O grupo Wi-Fi Direct é criado **no mesmo canal do AP Wi-Fi da TV** — por exemplo, se o STA está em 2412 MHz, o grupo fica no canal 1. Isso é *Single Channel Concurrency* (SCC): STA e P2P dividem o mesmo canal, e o rádio nunca precisa sair dele.

**1.3 Descoberta feita pela fonte.** A TV **não** faz varredura ativa de descoberta (scan de todos os canais). Quem varre é a fonte (celular Android, iOS ou macOS). A TV só escuta no canal, em passivo.

**1.4 Resultado medido.** Com esse comportamento, a internet da TV permanece viva **em repouso e durante o espelhamento**, porque o rádio não sai do canal do AP.

---

## 2. Anti-padrão a evitar (o que o app de recepção original faz de errado)

Estes comportamentos são **proibidos** neste projeto. Não são requisitos: são a causa das falhas que este projeto existe para corrigir.

| # | Comportamento errado | Efeito medido |
|---|---|---|
| 2.1 | O receptor só fica disponível quando o usuário abre o app (não é always-on). | Disponibilidade depende de ação manual. |
| 2.2 | Ao abrir, faz descoberta **ativa**: varredura dos 14 canais de 2.4 GHz (`p2p_find`). | O rádio sai do canal do AP. |
| 2.3 | Fora de canal, o firmware do chip de baixo custo **falha silenciosamente**: o supplicant segue com `wpa_state=COMPLETED`, a interface fica `up`, mas o tráfego morre. Não há `deauth`, não há evento de desconexão. Só um reset do domínio regulatório (`country 00`) como pista. | A rede da TV fica morta enquanto o app está aberto. |
| 2.4 | A rede só volta ao sair ou ao force-stop do app. | Reassociação em ~3 s. |
| 2.5 | Medição comparativa: com o app de recepção original aberto, **~62% dos pings falham**, com **25+ falhas em 40 s**; com a pilha de fábrica ativa, a rede fica **100% viva**. | Queda de rede reproduzível. |

O app deste projeto **nunca** pode reproduzir 2.2–2.5 fora do modo de descoberta ativa explícita (seção 3, linha "Descoberta ativa").

---

## 3. Configurações obrigatórias

O app **deve** expor todas as configurações abaixo na interface, com valor persistido entre reinícios. Nenhuma delas pode ser hardcoded ou escondida.

| Chave | Tipo | Padrão | O que faz |
|---|---|---|---|
| `wifiP2PEnable` | booleano | ligado | Habilita o receptor Wi-Fi Direct always-on. |
| `supportMiracast` | booleano | ligado | Habilita o receptor Miracast (Wi-Fi Display). |
| `miracastDefaultSwitch` | booleano | ligado | Mantém o switch de espelhamento ligado por padrão ao iniciar. |
| Canal P2P (escuta/operação) | automático ou explícito | automático = canal do STA (SCC) | O grupo P2P opera no **mesmo canal do AP**. Se o AP está no canal 1, o grupo é canal 1. |
| Modo de disponibilidade | passivo / ativo | **passivo** | Escuta passiva, sem scan ativo, como modo padrão. |
| Descoberta ativa | ação única, não persistente | desligado | Só sob demanda explícita do usuário, com aviso de que pode derrubar a rede da TV. |

Observações:

- **3.1** O canal automático deve **reagir a mudança de canal do STA**: se o AP mudar de canal, o grupo P2P acompanha (a validar: tempo máximo de acompanhamento aceitável).
- **3.2** "Canal explícito" é permitido só como escolha avançada, com aviso de que operar fora do canal do STA quebra o SCC.
- **3.3** A descoberta ativa é **temporária**: ao terminar, o app volta ao passivo automaticamente. Ela não pode ser gravada como estado inicial no boot.
- **3.4** Toda chave tem UI visível (não só arquivo de preferências) e persistência sob reinício do app **e** da TV (seção 5).

---

## 4. Requisitos testáveis

Formato: `C-nn: enunciado — verificação.` Os limiares numéricos vêm todos de medições reais (seção 1 e 2.5).

### 4.1 Rádio e disponibilidade

- **C-01:** Ao iniciar (boot), o receptor Wi-Fi Direct deve criar grupo em escuta passiva **no mesmo canal do STA**, sem scan ativo.
  *Verificação:* conferir o canal do grupo e o canal do STA após o boot; nenhum `start_scan` de todos os canais nos primeiros 60 s (ver C-04).

- **C-02:** Com o receptor ativo em repouso, **≥95% dos pings** ao gateway devem responder em 60 s.
  *Verificação:* `ping` contínuo ao gateway por 60 s, 1 ping/s, medir taxa de resposta.

- **C-03:** Durante uma sessão de espelhamento ativa, **≥90% dos pings** devem responder.
  *Verificação:* mesmo procedimento do C-02, com sessão Miracast em andamento.

- **C-04:** Nenhuma varredura de todos os canais pode ocorrer em modo de escuta passiva.
  *Verificação:* `dmesg` sem `start_scan` com `channels[14]` enquanto o app está em repouso.

- **C-05:** Toda saída de rede detectada deve ser auto-recuperável **sem reiniciar o app**.
  *Verificação:* provocar a saída (ex.: descoberta ativa, se habilitada) e confirmar que, encerrada a causa, o tráfego volta sozinho; meta de recuperação ≤5 s após o fim da causa (a validar).

- **C-06:** Se o STA trocar de canal, o grupo P2P deve acompanhá-lo sem derrubar a sessão por mais de uma vez. Limite definido na issue #3 (decisão D2): no máximo uma interrupção por troca. Medido em 2026-11-29 na TV de referência: cerca de 12 a 13 s sem Wi-Fi, com reassociação no novo canal (ver [`devices/hq-hqs32nkhm.md`](devices/hq-hqs32nkhm.md)).

- **C-07:** O app não pode iniciar descoberta ativa (varredura multi-canal) sem ação explícita do usuário e sem exibir o aviso de risco de queda de rede.
  *Verificação:* inspeção do fluxo de UI + conferência de logs: nenhum `p2p_find` multi-canal sem ação do usuário.

- **C-08:** Encerrada a descoberta ativa (ou force-stop do app), a rede deve reassociar sozinha em ~3 s.
  *Verificação:* medir tempo entre fim da causa e primeiro ping com sucesso.

### 4.2 Configuração

- **C-09:** `wifiP2PEnable`, `supportMiracast` e `miracastDefaultSwitch` devem ser editáveis pela UI e persistidos após reinício do app e da TV.
  *Verificação:* alternar cada chave, reiniciar, conferir valor e efeito.

- **C-10:** O padrão de todos os três é **ligado** em primeira execução (sem conta, sem onboarding).

- **C-11:** O canal P2P padrão é "automático = canal do STA" e o grupo resultante deve estar no mesmo canal do AP (ex.: STA 2412 MHz → grupo canal 1).
  *Verificação:* ler canal do STA e canal do grupo e comparar.

- **C-12:** A UI deve mostrar, no momento do uso, o canal do STA, o canal do grupo P2P e o modo (passivo/ativo), para diagnóstico.

- **C-13:** Todo valor persistido deve sobreviver a atualização do app (sem perda em upgrade).

### 4.3 Sessão de espelhamento

- **C-14:** O receptor Miracast deve aceitar conexão de fonte sem exigir que o usuário abra tela de configuração (padrão ligado por `miracastDefaultSwitch`).

- **C-15:** Durante a sessão, nenhum scan multi-canal de 2.4 GHz pode ser disparado pelo app (mesma verificação do C-04, com sessão ativa).

- **C-16:** O fim da sessão deve restaurar o modo de escuta passiva no canal do STA.

- **C-17:** Perda da sessão (fonte sai de alcance, timeout) não pode deixar o grupo P2P preso em estado inválido: o receptor volta a ficar disponível sozinho, sem reinício do app (a validar: tempo máximo até ficar de novo disponível).

### 4.4 Protocolos

- **C-18:** O receptor Miracast (Wi-Fi Direct / Wi-Fi Display) responde a descoberta da fonte **por escuta passiva** no canal do STA, conforme 1.3.

- **C-19:** O receptor AirPlay (compatível com fontes Apple em iOS/macOS), o receptor Google Cast e o renderizador DLNA/UPnP devem ser anunciados na LAN via mDNS/SSDP e **não** podem depender de servidor externo.
  *Verificação:* anúncio observável na LAN sem rota de saída à internet.

- **C-20:** O renderizador DLNA/UPnP deve responder a `DESCRIBE`/`SOAP` da LAN e anunciar presença via SSDP, com bibliotecas open-source (ex.: Cling) ou implementação própria.

- **C-21:** Nenhum protocolo pode enviar dados para fora da LAN local (sem telemetria, analytics, OTA ou conta).
  *Verificação:* captura de pacotes em repouso e durante sessão: só tráfego LAN/mDNS/SSDP.

- **C-22:** Falha de um endpoint (ex.: receptor AirPlay não pôde subir) não pode impedir os demais (Google Cast, DLNA/UPnP, Miracast) de subir, nem impedir a disponibilidade Wi-Fi Direct (degradação por endpoint).

### 4.5 Permissões, boot e processo

- **C-23:** O app deve declarar apenas as permissões necessárias aos requisitos acima: `NEARBY_WIFI_DEVICES` (Android 13+), localização fina (`ACCESS_FINE_LOCATION`) em todas as versões, porque a frequência do STA (`WifiInfo`, base do SCC, C-11) só é exposta com ela (verificado na TV, API 34), e notificação de foreground service. Emenda de produto aceita pelo mantenedor na PR #8.

- **C-24:** Um receiver de boot (ou foreground service iniciado no boot) deve subir o receptor em **<60 s após o boot** (a validar: janela exata), sem exigir interação do usuário.

- **C-25:** O serviço de recepção deve rodar como foreground service visível (notificação honesta, sem descrição enganosa), porque a disponibilidade depende do processo vivo.

- **C-26:** Force-stop do app encerra tudo (nenhum processo residual anunciando). Reinício normal recria tudo.

- **C-27:** O app deve funcionar sem login, sem rede externa e sem escrever nada fora do próprio armazenamento e das preferências declaradas.

### 4.6 Diagnóstico

- **C-28:** A tela de diagnóstico deve expor: canal do STA, canal do grupo P2P, estado do supplicant (`wpa_state`), contagem de perda de pacotes recente e último evento de `regdomain`.
  *Verificação:* comparação com `wpa_cli status` / `dmesg` no mesmo instante.

- **C-29:** O app deve registrar em log local (anel, sem saída da LAN) cada transição de modo (passivo → ativo → passivo) com timestamp, para correlação com falhas relatadas.

- **C-30:** Diagnóstico da falha silenciosa deve ser possível pelo app: se os pings caírem com o supplicant `COMPLETED` e a interface `up`, a UI deve sinalizar "rádio fora de canal / possível falha de firmware" e sugerir ação de recuperação (encerrar descoberta ativa, recriar grupo).
  *Verificação:* reproducir a condição (C-07 habilitado) e conferir o aviso.

---

## 5. Invariantes

1. O modo padrão, em qualquer circunstância após o boot, é **escuta passiva no canal do STA** (C-01, C-04, C-11).
2. Scan multi-canal só existe por ação explícita do usuário, com aviso, e é temporário (C-07, seção 3).
3. Nenhuma configuração da seção 3 pode ficar inacessível na UI (C-09).
4. Nenhum dado sai da LAN (C-21, C-27).
5. A disponibilidade não depende de o usuário abrir o app (C-24, C-25).

---

## 6. Pontos marcados "a validar"

Itens que não têm número medido ou decisão fechada ainda; não podem ser usados como critério de aceite até serem definidos:

| Item | O que falta definir |
|---|---|
| C-05 | tempo máximo aceitável de auto-recuperação |
| C-06 | limite de interrupção de sessão na troca de canal do STA |
| C-17 | tempo máximo para o receptor voltar a ficar disponível após perda de sessão |
| C-23 | conjunto exato de permissões por nível de API alvo |
| C-24 | janela máxima de disponibilidade pós-boot |
| 3.1 | atraso máximo de acompanhamento de canal (SCC dinâmico) |

## 7. Rastreabilidade (contrato ↔ implementação)

Cada requisito aponta para o componente que o cobre. Componente **concreto** = implementado no
esqueleto; **stub** = interface + `TODO(docs/CONTRATO.md)`; **hw** = verificação em hardware, sem código.

| Requisito | Componente | Estado |
|---|---|---|
| C-01 grupo em boot, passivo, canal do STA | `boot/BootReceiver` → `receiver/ReceiverService` → `p2p/P2pReceiver.createGroup` | concreto |
| C-02 ≥95% pings em repouso | `p2p/P2pReceiver` (escuta passiva) + verificação | hw |
| C-03 ≥90% pings em sessão | `p2p/P2pReceiver` + verificação | hw |
| C-04 sem `channels[14]` em passivo | `p2p/P2pReceiver` sem `discoverPeers` no start; modo ativo removido da configuração (#2) | concreto |
| C-05 auto-recuperação sem reiniciar | `p2p/P2pReceiver.handleConnectionChanged` (recria grupo) | concreto |
| C-06 acompanhar troca de canal do STA | `p2p/P2pReceiver` (`NetworkCallback` + `reevaluate`) e `p2p/ChannelPolicy.decide` | concreto (medição em aparelho na #4) |
| C-07 sem descoberta ativa sem ação+aviso | modo ativo removido da configuração; varredura temporária com aviso em #6 | parcial |
| C-08 reassociação ~3 s | `p2p/P2pReceiver.handleConnectionChanged` + hw | hw |
| C-09 configs editáveis e persistidas | `config/ConfigRepository` + `MainActivity` + `res/xml/preferences.xml` | concreto |
| C-10 padrão ligado, sem onboarding | `config/ConfigRepository` (defaults `true`) | concreto |
| C-11 canal P2P = canal do STA | `p2p/P2pReceiver.resolveOperatingFrequencyMhz` + `p2p/RadioChannels` | concreto |
| C-12 UI mostra canal STA/grupo/modo | `MainActivity` + `receiver/ReceiverRuntime.P2pState` | concreto |
| C-13 persistência sob upgrade | `config/ConfigRepository` (SharedPreferences) | concreto |
| C-14 Miracast aceita sem tela de config | `miracast/MiracastSink` + `config.miracastDefaultSwitch` | stub |
| C-15 sem scan multi-canal em sessão | `p2p/P2pReceiver` (não chama discoverPeers em PASSIVE) | concreto |
| C-16 fim de sessão → passivo no canal do STA | `p2p/P2pReceiver.handleConnectionChanged` | concreto |
| C-17 perda de sessão → volta sozinho | `p2p/P2pReceiver.handleConnectionChanged` (recria) | concreto |
| C-18 Miracast responde por escuta passiva | `miracast/MiracastSink` | stub |
| C-19 AirPlay/Cast/DLNA via mDNS, sem nuvem | `airplay/`, `cast/`, `dlna/`, `discovery/MdnsAdvertiser` | stub |
| C-20 DLNA SSDP/SOAP | `dlna/DlnaRenderer` | stub |
| C-21 nenhum dado fora da LAN | arquitetura (stubs sem rede externa) + captura | hw |
| C-22 falha de um endpoint não derruba os demais | `protocol/Protocol` + `receiver/ReceiverService` | parcial |
| C-23 só permissões necessárias | `AndroidManifest.xml` + `MainActivity` (localização só em Android 12 ou inferior; na varredura temporária, #6) | concreto |
| C-24 boot → receptor em <60 s | `boot/BootReceiver` | concreto |
| C-25 foreground service visível | `receiver/ReceiverService` | concreto |
| C-26 force-stop limpo | ciclo de vida do serviço | parcial |
| C-27 sem login/rede externa | arquitetura | concreto |
| C-28 tela de diagnóstico | `MainActivity` + `ReceiverRuntime.P2pState` | parcial |
| C-29 log local de transições de modo | `receiver/ReceiverService` + `p2p/P2pReceiver` (Log) | parcial |
| C-30 diagnóstico da falha silenciosa | `MainActivity` (status/erro) | stub |

Legenda: **concreto** implementado · **parcial** cobre parte do requisito · **stub** só a interface ·
**hw** = precisa de verificação em aparelho.

Os pontos **a validar** (seção 6) e os **parciais/stubs** são o backlog de implementação; cada ticket do
processo pega um grupo e o fecha.

## Ver também

- [`COMPATIBILIDADE.md`](COMPATIBILIDADE.md) — limitações de rádio, sintomas da falha silenciosa e roteiro de diagnóstico.
- [`../app/README.md`](../app/README.md) — estrutura do esqueleto que cobre estes requisitos.
