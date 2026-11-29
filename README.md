<div align="center">

# Free Your Cast

**Screen mirroring on your TV — without the bloatware.**

Miracast, AirPlay, Google Cast and DLNA as a fully local, open-source receiver.<br>
No telemetry. No cloud. No account. Every setting out in the open.

[**Protocols**](#protocols) · [**Why**](#why-this-exists) · [**Install**](#install) · [**Compatibility**](#compatibility) · [**Docs**](#documentation)

<br>

[![Android TV](https://img.shields.io/badge/Android-10%2B%20TV-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#install)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-8B7CF6?style=flat-square&logo=opensourceinitiative&logoColor=white)](LICENSE)
[![Status: alpha](https://img.shields.io/badge/status-alpha-orange?style=flat-square)](#project-status)

</div>

---

## Why this exists

Most Android TVs ship with a mirroring receiver that works against you:

- **You have to open it first.** The receiver isn't available until you launch an app — so a phone can't find the TV until you walk over and open it.
- **It phones home.** The receiver keeps connections to the vendor's cloud — telemetry, analytics, crash reporting, over-the-air updates — even though screen mirroring is a purely local feature.
- **The settings that matter are hidden.** Whether the radio stays on your Wi-Fi channel, whether discovery scans every channel, whether the protocols are even enabled — none of it is yours to see or change.

That last one is not cosmetic. On the low-cost Wi-Fi chips in these TVs, the wrong setting makes the TV's internet **die silently** the moment you start mirroring. Free Your Cast exposes those settings and defaults them to the values that work.

## What you get

- **Miracast that's always available.** The Wi-Fi Direct group comes up at boot in passive listen — a phone finds the TV any time, no app to open first.
- **Your network stays up.** The P2P group runs on the *same channel as your router*, so the single radio never has to leave your Wi-Fi. Internet works during mirroring, not just before and after.
- **AirPlay, Google Cast and DLNA (planned).** One receiver for iOS, macOS, Android and anything that casts or pushes media over UPnP. These protocols are not implemented yet.
- **Settings are visible.** The radio channel and each protocol on/off are in a plain settings screen, and persisted. The active discovery mode is not a setting: it is planned as a temporary action, off by default.
- **Nothing leaves your network.** No telemetry, no analytics, no crash reporting, no cloud, no account, no ads. The protocols are local; so is everything else.
- **Open source and auditable.** Read the code that runs on your TV. Fork it, verify it, build it yourself.

## How it keeps your network alive

A TV's Wi-Fi chip is a single radio. It has to serve your router connection (STA) *and* the mirroring group (P2P) at the same time. If the two run on different channels, the radio bounces between them — and on cheap chips that bounce can wedge the firmware: the connection looks fine (`associated`, interface `up`) but no traffic flows, with no error anywhere.

Free Your Cast avoids the bounce entirely by putting the mirroring group **on your router's channel** (Single Channel Concurrency). The radio never leaves your Wi-Fi, so nothing breaks. It also defaults to **passive listen** — the phone does the scanning, the TV just answers — instead of sweeping every channel itself.

The full reasoning, the symptoms of the silent failure, and the ADB commands to diagnose it are in [`docs/COMPATIBILIDADE.md`](docs/COMPATIBILIDADE.md).

## Built on one TV's real limits

This project is not designed in the abstract. It was developed against a **specific reference device** — a
32" Android 14 TV whose Wi-Fi is a **single 1T1R 2.4 GHz radio** (ATBM6032-X). That one radio is the whole
problem: it has to hold your router connection and the mirroring group at the same time, and on this chip
the wrong radio behaviour makes the TV's internet die silently mid-mirroring.

Every design choice here — same-channel group, passive listen, exposed flags — comes from measuring that
hardware, not from a spec sheet. The full report is in
[`docs/devices/hq-hqs32nkhm.md`](docs/devices/hq-hqs32nkhm.md).

**Have the same or a similar TV?** Add your own report to [`docs/devices/`](docs/devices/) — one file per
model, recording how the receiver behaves on it. The more chips are documented, the clearer the
compatibility picture gets for everyone.

## Protocols

| Protocol | Direction | Status |
|---|---|---|
| **Miracast** (Wi-Fi Direct / Wi-Fi Display) | phone/laptop → TV | in development |
| **AirPlay** (mirroring + audio) | iOS / macOS → TV | planned |
| **Google Cast** (receiver) | Chrome / Android → TV | planned |
| **DLNA / UPnP** (renderer) | any renderer app → TV | planned |

## Install

> **Status:** alpha. The receiver is under active development — see [Project status](#project-status). Build from source for now; releases will land here when the protocols are verified end-to-end.

### Requirements

- An Android TV or TV box (Android 10 or newer) with **ADB debugging** enabled
- A computer on the same Wi-Fi, with `adb`, a JDK (17+) and the Android SDK

Enable ADB on the TV: *Settings → System → About* → tap **Build number** 7 times, then *Settings → System → Developer options* → **USB debugging** (or **Wireless debugging**). Note the TV's IP from *Settings → Network*.

### Build and install

```bash
git clone https://github.com/luisnovais-dev/free-your-cast
cd free-your-cast
./gradlew assembleDebug
adb connect <TV-IP>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### With an AI assistant

Open an AI coding assistant (Claude Code, Codex, or similar) and say:

> Install free-your-cast (github.com/luisnovais-dev/free-your-cast) on my TV at 192.168.1.50

It clones the repo, builds the APK and pushes it over ADB, asking before anything that changes the TV.

> [!NOTE]
> **Miracast needs a privileged install.** The Wi-Fi Display permission is `signature|privileged`, so the full Miracast sink runs as a privileged app (or with root). The build and install steps for that are documented as the receiver matures — see [`docs/CONTRATO.md`](docs/CONTRATO.md).

## Compatibility

Screen mirroring here depends on the TV's single-radio Wi-Fi chip behaving. Before installing, check [`docs/COMPATIBILIDADE.md`](docs/COMPATIBILIDADE.md) for:

- what works in idle vs. during an active session,
- why discovery mode matters,
- how to diagnose the silent-failure symptom with ADB.

Then look at [`docs/devices/`](docs/devices/) to see whether anyone has reported your exact model — and add yours if not.

## Project status

Honest state of the build:

| Area | State |
|---|---|
| Project scaffold, process, CI | done — `lint` + `test` + `build` pass in CI |
| Behaviour contract ([`docs/CONTRATO.md`](docs/CONTRATO.md)) | written — 30 requirements, traceability to code |
| App skeleton: boot receiver, foreground service, settings UI | **builds** — APK produced |
| Wi-Fi Direct group on STA channel (passive listen) | implemented (`P2pReceiver`); not yet validated on the reference TV, and no unit tests for the P2P code yet |
| Miracast sink | stub |
| AirPlay / Cast / DLNA | stubs |

The behaviour that must be replicated — boot-time group, same-channel, passive listen, exposed flags — is specified in [`docs/CONTRATO.md`](docs/CONTRATO.md).

## Documentation

| What | Where |
|---|---|
| Behaviour contract to replicate | [`docs/CONTRATO.md`](docs/CONTRATO.md) |
| Radio limits and how to work around them | [`docs/COMPATIBILIDADE.md`](docs/COMPATIBILIDADE.md) |
| Device reports — how it behaves per TV model | [`docs/devices/`](docs/devices/) |
| Development process (issue → PR → merge) | [`docs/PROCESSO.md`](docs/PROCESSO.md) |
| Rules for AI agents | [`AGENTS.md`](AGENTS.md) |

## License

Released under the [GNU GPL v3.0](LICENSE).

This project is not affiliated with, endorsed by, or connected to any TV manufacturer or vendor. Any trademarks belong to their respective owners; they are mentioned here only to describe interoperability.
