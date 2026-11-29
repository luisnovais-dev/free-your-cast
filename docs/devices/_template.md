# <Brand> <Model> <size>": Android <version>, <SoC>, <Wi-Fi module>

One unit, <where/when bought>, tested during <scope: one session / several days> on <date>.
<Optional: model number on the rear label, anything the OS does not report.>

<1–2 sentences: what this note records, and what it does not.>

## Hardware

| Field | Value |
|---|---|
| Model | |
| SoC | |
| Wi-Fi module | |
| Android / SDK | |
| Board | |
| RAM / storage | |
| Bluetooth | |

How you read these (ADB, factory menu, rear label):

```text
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
# factory menu, if yours has one: <keys>
```

## Radio behaviour

The one thing that decides whether mirroring keeps the network alive. Fill in what you measured:

| Check | Result |
|---|---|
| STA channel (where the TV associates) | |
| P2P group channel (when a session starts) | |
| Same channel (SCC)? | |
| Idle: pings to gateway over 60 s | |
| During a mirroring session: pings over 60 s | |
| Any full-band scan (`channels[14]` in `dmesg`)? | |

```text
adb shell wpa_cli -i wlan0 status | grep -E 'ssid|freq|wpa_state'
adb shell ping -c 60 -i 1 <gateway>
adb shell dmesg | grep -Ei 'start_scan|country|deauth'
```

## Free Your Cast on this TV

What the app did here. Say how it was installed (debug build, privileged, root), and which
requirements from [`../CONTRATO.md`](../CONTRATO.md) you saw hold or fail (C-nn).

- Installed: <how>
- Miracast: <works / partial / fails — what you saw>
- AirPlay / Google Cast / DLNA: <which, and how you verified>
- Settings that mattered: <anything non-default you had to set>

## Other notes

Anything else a person with this TV should know: ADB quirks, packages that interfere, a settings
screen that crashes, remote keys, an OTA that reverts something.

## Not tested

Be explicit. <what you did not try — the honest list.>
