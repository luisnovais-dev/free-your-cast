# Device reports

One note per TV model, recording how Free Your Cast actually behaves on that hardware — what works,
what doesn't, and anything a next person should know before installing.

## Why these exist

Free Your Cast was developed against a **reference device** whose Wi-Fi has a limitation that shapes the
entire design: a single 1T1R 2.4 GHz radio that must serve your router connection (STA) and the mirroring
group (P2P) at once. Get the radio-channel behaviour wrong on that chip and the TV's internet dies
*silently* mid-mirroring (see [`../COMPATIBILIDADE.md`](../COMPATIBILIDADE.md)).

Other TVs use different SoCs, boards and Wi-Fi modules, so behaviour differs. These notes are where that
gets recorded — one file per model, written by whoever tested it. Nothing here is a guarantee; it is a
field report.

## Adding your TV

1. Copy [`_template.md`](_template.md) to `docs/devices/<brand>-<model>.md`
   (lowercase, hyphens: `sony-kd-55x9000h.md`).
2. Fill in what you observed. Say plainly what you did **not** test — that matters as much as what worked.
3. Add a row to the index table below.
4. Open a PR. A device note needs no working build; observations are enough.

Keep it factual: model, chip, what the app did, what you ran to check it. No need for prose polish.

## Index

| Device | Wi-Fi module | Android | Report |
|---|---|---|---|
| HQ HQS32NKHM 32" (reference device) | ATBM6032-X (2.4 GHz, single radio) | 14 | [`hq-hqs32nkhm.md`](hq-hqs32nkhm.md) |

<!-- New rows go here. Keep the table sorted by brand. -->
