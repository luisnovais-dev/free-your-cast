# HQ HQS32NKHM 32": Android 14, HiSilicon Hi3751V352E, ATBM6032-X Wi-Fi

One unit, sold in Brazil, used as the **reference device** for Free Your Cast: every radio number in
[`../COMPATIBILIDADE.md`](../COMPATIBILIDADE.md) and every requirement in [`../CONTRATO.md`](../CONTRATO.md)
was measured on this TV. The rear label reads `Modelo: HQS32NKHM`, "Smart TV 32"", made by Belmicro
Industrial Ltda (Manaus/AM), Anatel 08584-25-13655. Android reports `ro.product.model=SMART_TV`
(overridden to `SmartTV` during testing), Android 14 / SDK 34, build `userdebug/eng` — so `adb root`
works. Wi-Fi only, 2.4 GHz, no Bluetooth. Connected over Wi-Fi.

This note records the **radio behaviour** that shaped the project, plus how the stock stack behaves.
It does not record a Free Your Cast install on this unit yet (the receiver is alpha) — see
[Free Your Cast on this TV](#free-your-cast-on-this-tv).

## Hardware

| Field | Value |
|---|---|
| Model | HQS32NKHM (label `Modelo: HQS32NKHM`) |
| SoC | HiSilicon Hi3751V352E (HiDPT) |
| Wi-Fi module | **ATBM6032-X** — 1T1R, 2.4 GHz only, single radio |
| Android / SDK | 14 / 34, `userdebug/eng` (adb root) |
| Board | `TP.SKS529ST.PB852A` |
| Panel | `HV320WHB`, 1366×768 |
| RAM / storage | 1 GB (ddr3 512×2) / 8 GB |
| Bluetooth | none (`BT VERSION: NULL`) |
| Tuner | ATBM253, ISDB-T |
| Stock home | `com.cvte.tv.launcher.brhq` |

Read via ADB and the factory menu (`MENU` + `1147` → System Info over a USB keyboard):

```text
adb shell getprop ro.product.model        # SMART_TV (label says HQS32NKHM)
adb shell getprop ro.build.version.release # 14
adb shell getprop ro.build.version.sdk     # 34
```

Factory menu also reports `WIFI: ATBM6032X`, `FLASH 8G`, `MEMORY ddr3_512X2MB`, `BOOT TIMES 21`, CPU temp ~77 °C.

## Radio behaviour

This is the section the project exists for. The Wi-Fi is a **single 1T1R 2.4 GHz radio** that must carry
both the router link (STA) and the mirroring group (P2P). On this chip, whether they share one channel
decides if the network survives.

Measured on this unit:

| Check | Result |
|---|---|
| STA channel (router association) | **2412 MHz (channel 1)** |
| P2P group channel when the stock receiver is up | **2412 MHz — same as STA (SCC)** |
| Same channel (SCC)? | **yes** |
| Idle: pings to gateway over 60 s | **100% reply** |
| During a mirroring session (stock receiver, SCC): pings | **100% reply** |
| Full-band scan (`channels[14]` in `dmesg`) in passive mode | **none** |

The failure this project avoids, reproduced on this unit: when the **pre-installed mirroring receiver is
opened manually** (it is not always-on), it starts an **active discovery** that sweeps all 14 channels of
2.4 GHz. Leaving the AP channel wedges the firmware **silently**:

| Symptom | Value during the failure |
|---|---|
| `wpa_cli status` | `wpa_state=COMPLETED` (looks healthy) |
| Interface | `operstate=up` (looks healthy) |
| `ping` to gateway | **~62% loss**, 25+ failures in 40 s |
| `dmesg` | no `deauth`; regulatory reset to `country 00` |
| Recovery | closes only after the app is closed / force-stopped; re-associates in **~3 s** |

With the stock receiver left in its boot state (group up, passive, same channel), the network stayed
**100% alive** in repouso and during a session. That contrast — active discovery kills the radio,
passive same-channel listening does not — is the basis of [`../CONTRATO.md`](../CONTRATO.md).

```text
adb shell wpa_cli -i wlan0 status | grep -E 'ssid|freq|wpa_state'
adb shell ping -c 60 -i 1 <gateway>
adb shell dmesg | grep -Ei 'start_scan|country|deauth'
```

## ADB

Network ADB on port 5555 works with debugging enabled in Developer options. The build is
`userdebug/eng`, so `adb root` is available (adbd drops root after a reboot — run `adb root` again).
The Wi-Fi IP changes across restarts; find it before reconnecting. `adb remount` works (warns about a
vbmeta footer; harmless) and `/` plus `/vendor` become writable.

## Stock mirroring receiver

The TV ships a mirroring receiver as a system app (package `com.hisilicon.miracast`, label "Kindlink")
plus a screen-share platform (`com.maxhub.screenshare.server.tv` + `com.screenshare.platform`) that
advertises Cast/AirPlay/mDNS. The platform's config log shows Miracast and Wi-Fi Direct support
**disabled by default** (`supportMiracast:false, wifiP2PEnable:false`) while AirPlay and Cast are on —
so Miracast only works when the manual receiver app is opened, which triggers the active-discovery
failure above.

This is recorded as observed behaviour of the pre-installed stack, for reference when comparing against
Free Your Cast. Nothing here is a recommendation about the vendor's choices.

## Free Your Cast on this TV

Installed as a **privileged system app** since 2026-12-01 (see
[System alterations for the receiver](#system-alterations-for-the-receiver-2026-12-0102)):

- Installed: **priv-app** — `/system/priv-app/FreeYourCast/FreeYourCast.apk` (+ allowlist
  `/system/etc/permissions/privapp-permissions-freeyourcast.xml`), debug build.
- Miracast: **works end-to-end from the receiver** (Galaxy → TV, discovery, ~1.7 s connect)
  **when the app is in the foreground**; `createGroup ok: canal=1 freq=2412MHz`, SCC.
- AirPlay / Google Cast / DLNA: not implemented yet (stubs in the app).
- Settings that mattered: channel = STA (channel 1 / 2412 MHz), passive discovery.
- **Not auto-starting at boot yet** — see
  [Limitação conhecida: boot](#limitação-conhecida-boot-sem-grupo-issue-3-e2e-1-1-diz-causa-identificada-2-diz).

Requirements from [`../CONTRATO.md`](../CONTRATO.md) to verify here first: **C-01** (boot group on STA
channel, passive), **C-02** (≥95% idle pings), **C-04** (no `channels[14]` in passive mode),
**C-11** (group channel == STA channel). C-02/C-04/C-11 measured green with the receiver up;
C-01 blocked by the boot issue below.

## Not tested

Several days of continuous use; a cold power cut; 5 GHz behaviour
(the module is 2.4 GHz only); multiple simultaneous mirroring sources; HDMI/tuner picture; CEC; and any
behaviour after a factory reset. Free Your Cast install itself is covered above (foreground works;
auto-start at boot blocked).

## Alteração de sistema feita para o receptor (2026-11-29)

Ajuste no firmware do aparelho de referência, feito para o receptor não ser morto pelo gerenciador de
recursos do fabricante no boot. **Não faz parte do app**: é configuração do aparelho, reversível.

- Arquivo: `/vendor/etc/hi_lowram_config.xml` (lista `KillWhiteList`).
- Mudança: entrada `<KillWhiteList name="dev.freeyourcast"/>` acima de `com.hisilicon.launcher`.
- Causa observada: `com.hisilicon.rmservice` (`HiRMService`) forçou a parada do app logo após
  `BOOT_COMPLETED`, e o receptor não voltou sozinho. Mecanismo: `FeatureClearapp.killApk()` respeita
  `KillWhiteList`. Ver também o diagnóstico do FMTV neste mesmo aparelho.
- Backup do original: `/data/local/tmp/hi_lowram_config.orig.xml` (md5 `5bc27d5c…`). mtime preservado
  (`2026-11-29 01:42:59`). Versão alterada: md5 `08446831…`.
- Pré-requisito para aplicar: `adb root` e `adb remount` (partição `/vendor` fica `ro` por padrão).
- Reversão: `cat /data/local/tmp/hi_lowram_config.orig.xml > /vendor/etc/hi_lowram_config.xml` com
  `remount`, depois `touch -r /data/local/tmp/hi_lowram_config.orig.xml /vendor/etc/hi_lowram_config.xml` (mtime original), e reboot.
- Validação: após reboot, o processo do app estava ativo e o grupo tinha subido, sem `force-stop`
  no log do boot.

Sem essa entrada, o receptor não sobe sozinho após reinício neste aparelho. Os apps concorrentes
(MaxShare e Kindlink) não foram alterados: o tratamento deles está no ticket #18, opt-in.

## System alterations for the receiver (2026-12-01/02)

Device-level changes made to get the receiver running as a privileged app with background
location. **Not part of the APK** — device configuration, each one reversible.

### 1. Priv-app install

- APK: `/system/priv-app/FreeYourCast/FreeYourCast.apk` (root:root, 0644).
- Allowlist: `/system/etc/permissions/privapp-permissions-freeyourcast.xml` — grants
  `CONFIGURE_WIFI_DISPLAY`. **Inert on this build**: `ro.control_privapp_permissions` is
  empty, so the allowlist mechanism never runs and the permission stays `granted=false`
  (the stock receiver has it because it is platform-signed).
- Default-permissions: `/system/etc/default-permissions/freeyourcast-defaults.xml` — tried
  as a grant path for `ACCESS_BACKGROUND_LOCATION`; had no effect (kept for reference,
  removable).
- Pitfall: same `versionCode` in `/data` and `/system` makes Android drop the system copy
  (`Expecting better updated system app`). Fix: `pm uninstall` (removes only the `/data`
  update). `adb remount` does not persist across reboots — redo on every APK change.

### 2. Background location grant (`ACCESS_BACKGROUND_LOCATION`)

Why: without it Android 12+ denies location to an FGS started at boot and `createGroup`
fails (issue #23 root cause). On this build the UI has no "Allow all the time" option,
`pm grant`/`appops`/`default-permissions` are all blocked by the `APPLY_RESTRICTION` flag,
which is re-applied on every boot.

- File edited: `/data/misc_de/0/apexdata/com.android.permission/runtime-permissions.xml` —
  in our `<package>` entry: `ACCESS_BACKGROUND_LOCATION granted="false" flags="4301"` →
  `granted="true" flags="2100"` (0x2100 = `RESTRICTION_UPGRADE_EXEMPT`, the same hex the
  stock receiver carries). After reboot the system normalised flags to `2300`, keeping the
  exemption.
- Result: appop leaves `foreground` mode; `createGroup ok: canal=1 freq=2412MHz` from a
  background FGS, no UI opened; grant survived 2 reboots.
- **Backups**: `/data/local/tmp/bkp/runtime-permissions.xml.bak` (original) and `.bak2`
  (post-edit); copies on the Mac at `/private/tmp/mirtest/`.
- **Reversal**: restore `.bak` over the file (`adb root`) + reboot. The original content is
  this build's default; the system re-applies the restriction by itself.

### 3. Not changed

- Stock receivers (MaxShare, `com.screenshare.platform`, Kindlink) — opt-in via issue #18.
- The `hi_lowram_config.xml` KillWhiteList entry above (2026-11-29) remains in place.

## Medições do receptor (2026-11-29, issue #3)

Medidas feitas com o receptor deste app instalado e o app de fábrica ativo. Sem BSSID, SSID do roteador
nem MAC neste documento.

**Boot, STA sem frequência.** Após `adb reboot`, o receptor leu o STA antes da associação: `frequência do
STA desconhecida` cerca de 49 s após o boot do kernel. O `wpa_supplicant` ainda configurava o canal 1 nesse
instante. Não medido em outros boots.

**Grupo do fabricante no boot.** O app de fábrica (`com.screenshare.platform`) criou grupo
`DIRECT-…[TV] HQS32NKHM` em 2412 MHz, antes do `createGroup` do receptor, que falhou com `reason=0`. O
grupo no ar, nesse boot, não era do receptor deste app. A coincidência de canal com o STA foi por acaso.

**Troca de canal do roteador, com a TV ligada.**
- Canal 1 para canal 6 (2412 para 2437 MHz): `CTRL-EVENT-DISCONNECTED` às 17:05:10, STA em 2437 com
  `wpa_state=COMPLETED` até 17:05:22. Perda de Wi-Fi de cerca de 12 a 13 s, medida pelos logs, não cronometrada.
  O grupo do fabricante foi recriado em 2437 às 17:05:23.
- Canal 6 para canal 1: STA em 2412 com `wpa_state=COMPLETED` às 17:11:18. A queda não foi capturada (logs
  limpos antes da troca, leitura começou depois). Grupo do fabricante recriado em 2412 às 17:11:22.
- Nas duas trocas, o receptor deste app leu `frequência do STA desconhecida` na reconexão.

**Desativação do MaxShare e do Kindlink (`pm disable-user --user 0`).** Teste de reversibilidade, sem
mudança permanente. Após `reboot`, os dois voltaram a ativos (`pm list packages -e`). Remediação manual por
desativação não persiste neste aparelho, então o tratamento depende do ticket #18.

## Receptores concorrentes: modo "Receptor deste app" (issue #18)

Na tela de Configurações, a categoria **Receptores concorrentes** escolhe o modo:

- **Fabricante** (padrão): o app não altera nenhum pacote do fabricante.
- **Receptor deste app**: ao confirmar a troca, o app desativa os pacotes da lista (MaxShare,
  `com.screenshare.platform` e Kindlink) e reaplica a desativação sempre que os encontrar ativos,
  no boot e a cada 60 s, com backoff em caso de falha.

Pré-requisito: a chave do app precisa estar autorizada no adbd da TV. Na primeira vez, aceite o
prompt de depuração na TV com o modo de depuração de rede ativo (porta 5555, em 127.0.0.1). A
chave privada fica no armazenamento privado do app e nunca aparece em log.

Medido em 2026-11-29 (branch `feat/18-receptores-concorrentes`):

- Com a chave autorizada e os pacotes reativados à mão, ao abrir o app o reaplicador desativou
  os três pacotes e gravou uma linha de auditoria por pacote.
- Depois de `reboot`, o sistema reativou os pacotes e o app os desativou de novo, com nova
  linha de auditoria por pacote.
- A autorização da chave foi feita pelo mantenedor, copiando a chave pública do app para
  `/data/misc/adb/adb_keys`, equivalente ao aceite do prompt. O aceite pela tela da TV não foi
  testado nesta medição.


## Limitação conhecida: boot sem grupo (issue #3, E2E-1, 1 dez; causa identificada 2 dez)

**Causa raiz do `createGroup` falhando (identificada em 2 dez):** o `createGroup` exige
acesso efetivo a localização e o Android 12+ **nega localização a um foreground service
iniciado em background** (appop de localização em modo `foreground`). Medido em A/B no mesmo
minuto: foreground → `createGroup ok: canal=1 freq=2412MHz`; background →
`SecurityException: UID … has no location permission` no `getScanResults` + `createGroup
reason=0`. O receptor de fábrica não sofre disso porque tem `ACCESS_BACKGROUND_LOCATION`
`granted=true` com a flag `RESTRICTION_UPGRADE_EXEMPT` (mesmo mecanismo replicado no app —
ver [System alterations](#system-alterations-for-the-receiver-2026-12-0102)). Com a permissão
concedida, **`createGroup` em background funciona** (grupo `DIRECT-…-FreeYourCast`, canal 1,
SCC) e o grant sobrevive a reboot.

**Bloqueio remanescente (2 dez):** o app ainda não inicia sozinho no boot porque o
`BOOT_COMPLETED` **não é entregue** ao `BootReceiver` — o broadcast é enfileirado e
finalizado sem dispatch (`receiversSize:0`, `terminalCount=0`). Outras actions
(`LOCKED_BOOT_COMPLETED`, `TEST`) chegam ao mesmo receiver, e `BOOT_COMPLETED` chega a
outros pacotes (Netflix, stremio, zeasn, `screenshare.platform`); o nosso pacote está
`stopped=false`, `exported=true`, `RECEIVE_BOOT_COMPLETED` granted. Eliminados: stopped,
exported, permissão, visibilidade de pacote, uid do remetente, flags, codePath. Fio aberto:
`broadcastAllowList` em `collectReceiverComponents` (AMS). Efeito em cadeia: sem boot-start o
enforcer da issue #18 não roda → os pacotes do fabricante reativam no boot.

Histórico do diagnóstico (1 dez, antes da causa raiz):

- Após `reboot`, o `createGroup` do receptor responde ERROR (reason=0) por vários minutos, com o framework em `InactiveState` e sem grupo no sistema. A remoção do grupo do fabricante volta reason=2 nesse estado.
- O grupo do fabricante (`DIRECT-C0-…`, MaxShare, uid 10026) aparece cerca de 1 s após o primeiro `createGroup`. Nem `requestGroupInfo` nem o broadcast o mostram em todos os boots. Com o modo "Receptor deste app", a remoção é tentada mesmo com leitura vazia.
- Renovar o canal Wi-Fi Direct depois da falha não resolveu (testado e revertido).
- Reabrir o app (force-stop e abrir) cria o grupo de primeira: `canal=1`, 2412 MHz, SCC, ping ao roteador 20/20.
- Efeito para o usuário: depois de ligar a TV, o espelhamento só funciona depois que o app é aberto. O boot automático sozinho não cumpre o C-01.
