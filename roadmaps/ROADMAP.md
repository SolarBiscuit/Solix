# Solix roadmap

The roadmap lists shipped versions, planned ones, research items and rejected ideas. Version numbers follow the CHANGELOG, and `logs/` holds the key verification results behind each release.

**Version rules**
- **0.3.x** are fixes and internal improvements. Light values, save format and public Starlight API stay as they are.
- **0.4.0** will be the first version allowed to change public `ca.spottedleaf.starlight.*` method signatures that other mods may call.
- **Research items** get a version only once they pass their gate.

## Shipped

| Version | Date | What |
|---|---|---|
| 0.3.9 | 2026-11-20 | **Fixes from the third audit:**<ul><li>a failed chunk light no longer crashes the world or fails chunk saves (H1);</li><li>the light view falls back only on casts of the view;</li><li>pooled engines keep at most 1 MB of light queues;</li><li>`ThreadDeath` removed for Java 20+.</li></ul>[Log](logs/0.3.10-verification.md) |
| 0.3.10 | 2026-11-23 | **From the outside optimisation proposal:**<ul><li>a failed light update is rolled back;</li><li>face-occlusion results are cached (−76 % light CPU, −96 % allocation in a stair/slab area);</li><li>fully lit sky sections share one array (−42 % sky light memory).</li></ul>[Log](logs/0.3.10-verification.md) |
| 0.3.11 | 2026-12-05 | **Hotfix:** Create: Copycats+ crash (`NullPointerException` from the chunk's sky light sources). |
| 0.3.12 | 2026-12-06 | **Copycats+ follow-up:**<ul><li>copycats with glowing materials light on servers;</li><li>the sky light stand-in is never null.</li></ul>**Null-safety guards:** light readers, client hooks, saving, and stand-alone light engines. [Log](logs/0.3.12-copycats.md) |
| 0.3.13 | 2026-12-06 | **Block-entity emitters:** blocks whose light comes from their block entity (Create copycats of a glowing block) are re-checked once a newly lit chunk is FULL (`recheck_block_entity_emitters`).<ul><li>ScalableLux #36 sealed-room reproducer: not reproduced on serial or 4/8 workers;</li><li>checked against RatPack 2.9 (502 jars).</li></ul>[Log](logs/0.3.13-block-entity-emitters.md) |

## Next 0.3.x (fixes, no API change)

- **ScalableLux #36 (wrong sky light in sealed rooms with parallel workers).** The 0.3.13 reproducer (36 rooms straddling chunk corners, holes toggled in the same tick across chunks 2–12 apart, serial and 4/8 workers) matched a fresh relight exactly. Next attempts:
  - rooms against existing terrain;
  - edits while chunks are still being generated;
  - 16 workers.

  Until a world that shows it is reported, `parallelism = 1` stays the documented workaround.
- **Fabric backport of 0.3.11–0.3.13.** The Fabric edition is at 0.3.10 locally (not pushed) and 0.3.7 on GitHub. The block-entity re-check needs a Fabric chunk-load hook (`ServerChunkEvents.CHUNK_LOAD`) in place of Forge's `ChunkEvent.Load`.
- **Create copycats** (upstream report, not a Solix change). Create 6.0.8 does not ask the server to recheck light after a copycat material change. The report, ready to file with Create, is [upstream/create-copycat-server-light.md](upstream/create-copycat-server-light.md).

## 0.4.0 (allowed to change Starlight API signatures)

- **Block-change queue as primitive longs** (0.3.9 audit D1). `ChunkTasks.changedPositions` would become a `LongOpenHashSet`, about 11 B instead of about 30 B per queued change, with `Set<BlockPos>` overloads kept as adapters. It needs a JFR allocation profile of a large `/fill` first.
- **Scheduler allocation and per-pass cost** (0.3.9 audit D2/D3). Lazily allocate `FreeableTaskList`, and keep a "not in flight" candidate set instead of copying every queued key per pass. Profile pre-generation with Spark first.

## Research (no version until the gate passes)

- **SWAR bitplane kernel, for initial chunk lighting only** (`StarLightEngine#light`).
  - **Status:** a corrected kernel is bit-exact with Starlight on 3,000 real sections, block and sky light, including stairs, slabs and other partial-face blocks.
  - **Speed:** per-section solve speed-up of 1.3–1.9× on Java 17, 1.9–2.5× on 21 and 2.2–2.5× on 25.
  - **Gate:**
    1. bit-exact against Starlight end to end, including cross-section orchestration, null/hidden sections and edge checks;
    2. ≥2× faster **on Java 17** for worldgen lighting, end to end.
  - **Never for small block edits:** Starlight's localised queues are faster there.
  - The spike code is kept locally under `docs/research/` and is not published.
- **Column-bitmask skylight.** Only worth revisiting if the SWAR gate passes.

## Rejected (with reason)

| Idea | Why |
|---|---|
| Lock-free 3×3 spatial scheduler replacing FlowSched | Its bounded rings spin forever when full; worker threads die on an exception; reused slots can run the wrong chunk (ABA); no futures for vanilla; the 3×3 radius isn't proven safe while #36 is open. |
| Per-section opacity/emission "shadow grid" | +4 KB per section (twice the light data) and a `setBlockState` hook on several threads. |
| Section-boundary flux solver | Starlight already works in one coordinate space over a 5×5-chunk cache, with no per-block boundary checks. |
| Palette/RLE light storage | Slows down every light read (rendering, mob spawning). The cheap part, sharing all-15 sections, shipped in 0.3.10. |
| Vector API / multi-release jars | Needs incubator flags that break ordinary modpack launches; plain `long` SWAR code is enough. |
| `VarHandle` in place of the light-array monitors | They are uncontended, and they keep save copies consistent. |
| Vanilla save format in 0.3.x | It relights every existing chunk and breaks Starlight-format/C2ME expectations. Reconsider only for a major version. |
| "Two arrays per section" and "fastutil maps never shrink" | Both are false for Solix (verified in its code and in fastutil 8.5.9 bytecode). |
