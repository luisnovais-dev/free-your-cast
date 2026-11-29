# Compatibilidade e limitações de rádio

Este documento explica **por que** o app se comporta como descrito no [`CONTRATO.md`](CONTRATO.md): as limitações do hardware de destino e como contorná-las. Serve também como guia de diagnóstico para o usuário final.

## O problema: um rádio, dois papéis

O hardware-alvo é um SoC white-label com **um único rádio Wi-Fi 1T1R de 2.4 GHz**. A TV precisa, ao mesmo tempo, de duas coisas:

| Papel | O que faz |
|---|---|
| **STA** | Mantém a conexão com o AP da casa (internet, guia, apps) |
| **P2P (GO)** | Sustenta o grupo Wi-Fi Direct que recebe o espelhamento (Miracast de fontes Android, por exemplo) |

Com um rádio só, o chip decide quem transmite e quem escuta por *time-sharing* (concorrência). Cada troca de canal tem custo: sai do canal do AP, varre, volta. Em chips de baixo custo, essa rotina é o ponto frágil.

## Por que SCC resolve

**SCC (Single Channel Concurrency)** = o grupo P2P opera **no mesmo canal do AP**.

- O rádio **nunca sai do canal**: STA e P2P compartilham a mesma frequência, não há troca de canal, não há scan para sincronizar.
- Não há *time-sharing* de canal — o que existe é multiplexação no mesmo canal, que o firmware suporta.
- Resultado medido: a internet da TV fica viva **em repouso e durante o espelhamento**.

É por isso que o Contrato torna o canal automático (= canal do STA) o padrão obrigatório (C-01, C-11).

## Por que o scan ativo derruba tudo neste hardware

O modo errado — usado pelo app de recepção original — é a descoberta ativa: varredura dos **14 canais de 2.4 GHz** (`p2p_find`). Para varrer, o rádio precisa sair do canal do AP. Nesse instante, o firmware do chip de baixo custo **falha silenciosamente**:

1. O supplicant **não percebe**: segue `wpa_state=COMPLETED`.
2. A interface **não cai**: segue `operstate=up`.
3. Mas **o tráfego morre** — sem `deauth`, sem evento de desconexão, sem aviso.
4. A única pista deixada é um reset do domínio regulatório: `country 00`.

Medição comparativa (valores do hardware testado):

| Cenário | Resultado |
|---|---|
| Receptor da pilha de fábrica ativo (SCC, passivo) | rede **100% viva** |
| App de recepção original aberto (scan ativo) | **~62% dos pings falham**, 25+ falhas em 40 s |
| Saída/force-stop do app | reassociado em **~3 s** |

Conclusão: a falha não é do Wi-Fi da casa, é do rádio fora de canal. Por isso o scan multi-canal é proibido fora do modo explícito e temporário (C-04, C-07).

## Sintomas da falha silenciosa

Para reconhecer o problema sem adivinhar:

| Sintoma | Valor esperado na falha |
|---|---|
| `wpa_cli status` | `wpa_state=COMPLETED` (parece saudável) |
| Estado da interface | `operstate=up` (parece saudável) |
| `ping` ao gateway | falha contínua (ex.: ~62% de perda) |
| `dmesg` | sem `deauth`; possível reset `country 00` |
| Causa provável | rádio varrendo fora do canal do AP |

## Diagnóstico pelo usuário final (ADB)

Comandos genéricos, sem dependência de ferramenta proprietária:

```text
# 1. Canal do STA (onde a TV está associada)
adb shell wpa_cli -i wlan0 status | grep -E 'ssid|freq|wpa_state'

# 2. Perda de tráfego (1 ping/s, sair com Ctrl+C)
adb shell ping -c 40 -i 1 <gateway-da-rede>

# 3. Pistas de firmware: scan multi-canal e regdomain
adb shell dmesg | grep -Ei 'start_scan|country|deauth|p2p'

# 4. Estado da interface
adb shell ip link show wlan0

# 5. Canal do grupo P2P (quando existir)
adb shell wpa_cli -i p2p0 status | grep -E 'freq|state'
```

Interpretação rápida:

- `start_scan` com `channels[14]` + ping morto + `wpa_state=COMPLETED` → **scan ativo derrubou a rede**.
- `country 00` logo após abrir um app → **reset de regdomain, mesma causa**.
- Sem scan, sem regdomain e ping morto → problema outro: verificar AP, banda e canal (2.4 GHz vs 5 GHz), fora do escopo deste documento.

## Tabela de compatibilidade por cenário

| Cenário | Modo de rádio | Esperado neste hardware | Requisito |
|---|---|---|---|
| Repouso, receptor always-on | SCC, escuta passiva no canal do STA | Rede viva: ≥95% dos pings em 60 s | C-02, C-04 |
| Sessão de espelhamento ativa | SCC, P2P em tráfego no canal do STA | Rede utilizável: ≥90% dos pings | C-03, C-15 |
| Sessão recebida via AirPlay/Google Cast/DLNA (LAN) | Rádio no canal do STA, sem varredura | Rede viva; mídia via LAN | C-19, C-21 |
| Descoberta ativa (explícita, temporária) | Scan multi-canal de 2.4 GHz | **Risco esperado**: queda de rede enquanto varre; com aviso na UI | C-07, C-08 |
| Fim da descoberta / force-stop do app | Volta ao passivo no canal do STA | Recuperação sozinha em ~3 s | C-05, C-08 |
| Troca de canal do AP (SCC dinâmico) | Grupo P2P acompanha o STA | Sessão pode cair uma vez, depois estabiliza | C-06 (limite a validar) |
| Canal P2P fixo fora do canal do STA | Concorrência com troca de canal | **Não suportado**: comporta-se como o modo errado | C-11, C-02 |

## Limitações conhecidas

- **5 GHz:** este documento trata do rádio 2.4 GHz de baixo custo. Comportamento do grupo P2P em bandas 5 GHz: **a validar**.
- **Múltiplas fontes simultâneas:** **a validar** (depende do firmware aceitar mais de uma sessão).
- **SCC dinâmico:** a troca de canal do AP durante sessão ativa ainda não tem limite medido de interrupção (ver tabela "a validar" do Contrato).

## Ver também

- [`CONTRATO.md`](CONTRATO.md) — requisitos numerados que garantem este comportamento.
