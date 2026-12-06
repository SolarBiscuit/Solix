# Upstream report draft: Create (Creators-of-Create/Create)

Ready to paste into https://github.com/Creators-of-Create/Create/issues (bug report template).

---

**Title:** Copycat material change never rechecks light on the server: glowing materials stay dark in the server's light

**Versions**
- Minecraft 1.20.1
- Forge 47.4.16
- Create 6.0.8 (`create-1.20.1-6.0.8.jar`, the latest 1.20.1 release on Modrinth)
- Reproduced on a dedicated server with Create 6.0.8, Create: Copycats+ 3.0.10 and the Solix light engine (Starlight-based). Create's own copycats (copycat step/panel) are affected. The cause is in Create's code alone; see below.

**Describe the bug**

When a copycat's material is set or changed (wrench, applying a block to a copycat step or panel), the server never asks its light engine to recheck the block, so the server's light stays as it was before the change. (`redraw()`, which does ask, runs on the client only.)

**Observed** (dedicated server, light read on the server): after applying glowstone to a copycat step or panel, the server's block light at and next to the copycat stays 0. After an explicit `checkBlock` at that position it becomes 15 at the copycat and 14 next to it.

**Expected consequences** (from the code; the client was not tested):
- Players first see the right light, from the client's own recheck.
- Once the server sends light for that chunk again (relog, chunk reload, a nearby light update), the copycat turns dark for them.
- Anything the server computes from light (mob spawning, crop growth) ignores the material.
- Changing a glowing material to a plain one leaves the old light in the server's data, until something else rechecks that block (a nearby block update, relighting the chunk).

**Steps to reproduce**
1. Start a dedicated server with Create 6.0.8 (no other mods needed).
2. Build a dark room, or work under a roof.
3. Place a copycat step (or panel) and apply glowstone to it as the material.
4. Read the server's block light at the copycat. F3 shows the client's light, so use a server-side light check (for example a mod or command that reads the server level's light). It is 0, where a placed glowstone block gives 15.

**Expected behavior:** The server's light reflects the material: 15 at a glowstone copycat, falling off around it, the same as a placed glowstone block.

**Actual behavior:** The server's block light at and around the copycat stays 0 (or keeps the previous material's light).

**Root cause** (from the 6.0.8 bytecode of `com.simibubi.create.content.decoration.copycat.CopycatBlockEntity`):
- `setMaterial(BlockState)` stores the material, then:
  ```java
  if (!level.isClientSide) {   // bytecode 143-146
      notifyUpdate();          // 150
      return;                  // 153
  }
  redraw();                    // 155
  ```
- `redraw()` is the only place that requests a light recheck. It calls `level.sendBlockUpdated(...)` and then `level.getChunkSource().getLightEngine().checkBlock(worldPosition)` (bytecode 36 and 53). It is called from the client branch of `setMaterial` and from `read(tag, clientPacket)`, never on the server.
- The block state does not change when the material changes, so vanilla's `LevelChunk#setBlockState` path, which normally triggers `checkBlock`, never runs either.
- `CopycatBlock#getLightEmission(state, level, pos)` reads the material from the block entity correctly. Asking the server's light engine to recheck the position (`checkBlock`) immediately gives the right light: 15 at the copycat, 14 next to it. Only the request is missing.

**Not light-engine specific:**
- Tested with three Solix versions (0.3.10, 0.3.11 and 0.3.12): the result is identical.
- Not tested with the vanilla light engine. It is affected by code reading: without a `checkBlock` request, no engine relights a block whose block state did not change.

**Suggested fix:** also request the light check on the server, for example:
```java
if (!level.isClientSide) {
    notifyUpdate();
    level.getChunkSource().getLightEngine().checkBlock(worldPosition);
    return;
}
```
A narrower option is to do this only when the old and new materials differ in light emission or light blocking. The addon Create: Copycats+ already does the equivalent for its own copycats on both sides (`BlockEntityUtils.updateLight`: `checkBlock(pos)` after a material change). `transform(...)` also only calls `notifyUpdate()`, so contraption assembly/disassembly may need the same check.

---

**Internal notes (Solix, not for the issue)**
- The test commands that drove `setMaterial` lived only in a test-only copy of Solix; see `../logs/0.3.12-copycats.md`.
- Solix does not work around this. Hooking block-entity material changes of another mod is out of scope, and the behaviour is identical with every light engine.
