# Verified cheat programs and the evidence behind them

## Engine input format

The engine (`native/cheatmenu.c`) implements the subset of the Atmosphere cheat VM that the
verified programs use, with semantics cross-checked against the official Atmosphere cheat
format documentation:

| Opcode | Meaning (as used here) |
|---|---|
| `5TMR00AA` (e.g. `580F0000 imm`) | `R[T] = *(u64*)(main + imm)` — load from the guest module base |
| `5TMR10AA` (e.g. `580F1000 imm`) | `R[T] = *(u64*)(R[T] + imm)` — pointer-chain dereference |
| `7T0RC000` (e.g. `780F0000 imm`) | `R[T] += imm` |
| `6T0RIor0` (e.g. `640F0000 0 imm`) | 1/2/4/8-byte store of `imm` at `[R[T]+off]` |
| `0TMR00AA` | static store (only the Main-NSO region is supported here; the host's heap layout differs from Switch, so heap-based codes are rejected) |

Programs are applied at ~15 Hz by a worker thread with guarded accesses: every load checks
the resolved address (plausibility + alignment), so a not-yet-initialized game object results
in a counted failure, never a crash.

## Built-in programs (shipped, verified)

Original Atmosphere programs for **Title 010044700DEB0000, build `85F5D5AB6187F602`** by
their original authors (Patjenova, Retroboy et al.; collected publicly, e.g. on the
Ethereal Games cheat index). Offsets were re-verified statically against the shipped
`main.patched.bin` image (the anchor globals exist at the stated data offsets; they are
runtime-initialized, so the chains are walked at runtime, never assumed).

| Cheat | Program (Atmosphere format) |
|---|---|
| Unlimited health | `580F0000 059BBA60` · `580F1000 78` · `+140` · `+30` · `+D8` · `+40` · `780F0000 A8` · `640F0000 0 00C80000` |
| Max health bar | same chain · store `0x00FF00FF` at `+0x100` — the published 64-bit store's upper word is absent from the public listing, so only the verified 32-bit part is applied |
| Underwater breath | same chain · `780F0000 E0` · `640F0000 0 3F800000` (1.0f) |
| Jackdaw invincibility | `580F0000 05494F28` · `+10` · `+08` · `+30` · `+2D0` · `780F0000 158` · `640F0000 0 46FA0000` (32768.0f) |
| Unlimited Reales | `580F0000 05A800D0` · `+80` · `+30` · `+C8` · `+68` · `+08` · `780F0000 60` · `640F0000 0 3B9AC9FF` (value configurable) |
| Speed up | `580F0000 05A13418` · `+18` · `+08` · `+00` · `+40` · `+1E8` · `+170` · `+28` · `780F0000 8` · `640F0000 0 40800000` (4.0f; value configurable) |

## What is NOT shipped, and why

* **Item/resource/ammo/crew offsets.** No verified programs exist publicly for this exact
  build (the widely circulated item codes target the sibling *Rogue* build
  `010044700DEB0001`). Extrapolating those offsets to Black Flag would be guessing, which
  this project explicitly refuses to do. The menu marks these rows as *pending device probe*.
  Once verified (e.g. by on-device pointer scanning), drop them into a plain Atmosphere-format
  text file and set `AC4_CHEATS_FILE` to its path — the engine parses and registers them at
  runtime, no rebuild required.
* **Code-hook cheats** (instant reload, no fall damage, one-hit kills, invisibility,
  wanted-level control, unlock-all). These require runtime instruction hooks rather than
  data writes; the current engine deliberately does not patch guest code.
* **Heap-based programs** (e.g. `04100000 800D94F8 …`). The Switch heap layout does not apply
  to the Android port, so the engine rejects that region rather than writing to a wrong
  address.

## Uplay reward unlock (launch parameter, verified)

The port starts the game with a command line that includes `/gamerewardsPurchased:0`. The engine's
own format strings show the parameter is a **16-bit mask** (`/gamerewardsPurchased:%hu`, strings at
`0x374D5E3`, `0x374D637`, `0x374D61E` in `main.patched.bin`), so `65535` means "all Uplay rewards
purchased".

The **Unlock Uplay rewards** toggle rewrites that parameter in the launch file the port already
generates (`black-flag-launch-<lang>-en.bin`). No game code is modified and no save is touched;
turning the toggle off restores `/gamerewardsPurchased:0` on the next start.

## File format for `AC4_CHEATS_FILE`

Standard Atmosphere-style lines; every cheat becomes one row with the `[name]` text:

```
[Infinite Pistol Ammo]
580F0000 05A800D0
580F1000 00000080
...
640F0000 00000000 0000270F
```

Loaded once at engine init (`AC4_CHEATS_FILE` env). Rows loaded from the file are marked
`•` in the menu (built-in verified rows show `✓`).
