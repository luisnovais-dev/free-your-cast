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

Factory menu also reports `WIFI: ATBM6032X`, `FLASH 8G`, `MEMORY ddr3_512X2MB`, Ethernet MAC
`84:93:ec:6d:8d:10`, `BOOT TIMES 21`, CPU temp ~77 °C.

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

Not installed yet — the receiver is alpha. When it is, fill in:

- Installed: _(debug build / privileged / root — TBD)_
- Miracast: _(works / partial / fails — TBD)_
- AirPlay / Google Cast / DLNA: _(TBD)_
- Settings that mattered: _(TBD — expected: channel = STA, passive discovery)_

Requirements from [`../CONTRATO.md`](../CONTRATO.md) to verify here first: **C-01** (boot group on STA
channel, passive), **C-02** (≥95% idle pings), **C-04** (no `channels[14]` in passive mode),
**C-11** (group channel == STA channel).

## Not tested

A Free Your Cast install on this unit; several days of continuous use; a cold power cut; 5 GHz behaviour
(the module is 2.4 GHz only); multiple simultaneous mirroring sources; HDMI/tuner picture; CEC; and any
behaviour after a factory reset.
