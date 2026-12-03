# app

Esqueleto Android (Kotlin + Gradle Kotlin DSL) do receptor. Package `dev.freeyourcast`.

## Estrutura

```
app/
├── build.gradle.kts              módulo Android (AGP 8.13.2, Kotlin 2.2.21, JDK 17)
├── proguard-rules.pro            keep rules (minify desativado: APK auditável)
└── src/
    ├── main/
    │   ├── AndroidManifest.xml   permissões, boot receiver, foreground service, TV/Leanback
    │   ├── java/dev/freeyourcast/
    │   │   ├── MainActivity.kt       tela Leanback de configuração + status + permissões
    │   │   ├── boot/BootReceiver.kt        sobe o receptor no boot          [concreto]
    │   │   ├── receiver/
    │   │   │   ├── ReceiverService.kt      foreground service do receptor  [concreto]
    │   │   │   └── ReceiverRuntime.kt      estado compartilhado P2P/UI     [concreto]
    │   │   ├── p2p/
    │   │   │   ├── P2pReceiver.kt          grupo Wi-Fi Direct no canal do STA [concreto]
    │   │   │   ├── ChannelPolicy.kt       regras puras de canal e decisão    [concreto]
    │   │   │   ├── GroupStateMachine.kt  criar/manter/recriar/esperar     [concreto]
    │   │   │   └── RadioChannels.kt       canal ↔ frequência               [concreto]
    │   │   ├── config/ConfigRepository.kt  todas as chaves do contrato      [concreto]
    │   │   ├── protocol/Protocol.kt        interface comum dos protocolos
    │   │   ├── miracast/MiracastSink.kt    [stub]
    │   │   ├── airplay/AirplayReceiver.kt  [stub]
    │   │   ├── cast/CastReceiver.kt        [stub]
    │   │   ├── dlna/DlnaRenderer.kt        [stub]
    │   │   └── discovery/MdnsAdvertiser.kt [stub]
    │   └── res/                    strings (pt-BR), tema, preferences.xml, vetores
    └── test/java/dev/freeyourcast/p2p/  RadioChannelsTest, ChannelPolicyTest, GroupStateMachineTest,
                                        ForeignGroupRemovalTest, NoGroupBroadcastTest,
                                        SettleBurstTest, SettleTimerTest, GroupCredentialsTest,
                                        WifiP2pGroupConfigTest  [concreto]
```

## Concreto vs stub

**Concreto (funciona hoje):** boot → serviço → criação do grupo Wi-Fi Direct no
**mesmo canal do STA (SCC)** em escuta passiva, sem scan ativo; persistência e
exposição de todas as chaves do contrato na UI; estado do receptor (grupo,
canal, IP) em tempo real; notificação foreground.

**Stub (interface + "não implementado"):** os quatro protocolos e o anúncio
mDNS. Cada um tem `TODO(docs/CONTRATO.md)` apontando o que falta.

## O coração: P2pReceiver

1. Lê a frequência do STA (`WifiInfo.frequency`) **sem disparar scan**.
2. Converte frequência → canal (`RadioChannels`).
3. Cria o grupo com `WifiP2pConfig.Builder().setGroupOperatingFrequency(...)`
   (minSdk 29; abaixo disso o receptor não suporta o caminho SCC).
4. Permanece em escuta passiva. Não há `discoverPeers` no caminho de start; a descoberta ativa é ticket próprio (#6).

Sem isso, num SoC de rádio único o grupo P2P opera num canal diferente do STA,
o driver salta entre canais (MCC) e a conexão cai durante o espelhamento.

## Buildar

O `gradle-wrapper.jar` está versionado no repositório, junto com o `.properties`.
Para usar o wrapper, basta rodar `./gradlew` a partir da raiz:

```sh
./gradlew :app:assembleDebug
```

Se o wrapper precisar ser recriado (por exemplo, para trocar a versão do Gradle):

```sh
gradle wrapper --gradle-distribution-url=https://services.gradle.org/distributions/gradle-8.14-bin.zip
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Requisitos: JDK 17, Android SDK 34 (compileSdk 34 / targetSdk 34 / minSdk 29).

## Permissões que não vêm do Play Store

`CONFIGURE_WIFI_DISPLAY` é `signature|privileged` — só funciona em priv-app ou
com a chave do sistema (`/system/priv-app` + allowlist). Em aparelho travado,
esse caminho não existe: ver `docs/COMPATIBILIDADE.md`.
`WRITE_SETTINGS` é acesso especial e é concedido pela tela do próprio sistema.

## Documentação do comportamento

O que cada protocolo deve fazer está em [`docs/CONTRATO.md`](../docs/CONTRATO.md);
as limitações de rádio, em [`docs/COMPATIBILIDADE.md`](../docs/COMPATIBILIDADE.md).

## Receptores concorrentes (issue #18)

- `concurrent/ConcurrentDomain.kt`: lista versionada dos pacotes do fabricante, comandos ADB
  validados contra a lista, estado dos pacotes, modos e política de reaplicação.
- `concurrent/ConcurrentEnforcer.kt`: reaplica o modo em executor de fundo, com backoff.
- `concurrent/LocalAdb.kt`: cliente dadb 1.2.10 ao adbd local (`127.0.0.1:5555`).
- Testes: `ConcurrentDomainTest` e `ConcurrentEnforcerTest`.

