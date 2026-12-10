package studio.hiwire.bettergrass;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Exercises {@link BetterGrassPass#applyToFreshSection} over real engine sections. */
class BetterGrassSectionPassTest {

  private static final int GRASS_ID = 100;
  private static final int GRASS_FULL_ID = 101;
  private static final int DIRT_ID = 500;

  private static final Map<String, Integer> BLOCK_IDS =
      Map.of("Soil_Grass", GRASS_ID, "Soil_Grass_Full", GRASS_FULL_ID);

  private final GrassVariants variants =
      GrassVariants.resolve(
          key -> BLOCK_IDS.getOrDefault(key, GrassVariants.NOT_FOUND), (base, full) -> true);

  private final FaceOcclusion occlusion =
      blockId -> blockId == DIRT_ID || variants.isGrass(blockId);

  @Test
  @DisplayName("converts interior hillside blocks in negative section coordinates")
  void convertsInteriorInNegativeSection() {
    final int sx = -2;
    final int sy = -1;
    final int sz = -3;
    final var chunkSection = new ChunkSection(null, sx, sy, sz, false);
    final var blockSection = new BlockSection();

    final int wx = (sx << ChunkUtil.BITS) + 10;
    final int wy = (sy << ChunkUtil.BITS) + 10;
    final int wz = (sz << ChunkUtil.BITS) + 10;

    // Buried on three sides, exposed east with grass diagonally below.
    blockSection.set(wx, wy, wz, GRASS_ID, 0, 0);
    blockSection.set(wx - 1, wy, wz, GRASS_ID, 0, 0);
    blockSection.set(wx, wy, wz + 1, GRASS_ID, 0, 0);
    blockSection.set(wx, wy, wz - 1, GRASS_ID, 0, 0);
    blockSection.set(wx + 1, wy - 1, wz, GRASS_ID, 0, 0);

    final int changed =
        BetterGrassPass.applyToFreshSection(chunkSection, blockSection, variants, occlusion);

    assertEquals(1, changed);
    assertEquals(GRASS_FULL_ID, blockSection.get(wx, wy, wz));
  }

  @Test
  @DisplayName("leaves horizontal section borders and localY == 0 untouched during pre-load")
  void defersSectionBordersAndBottomSlice() {
    final int sx = 1;
    final int sy = 2;
    final int sz = 1;
    final var chunkSection = new ChunkSection(null, sx, sy, sz, false);
    final var blockSection = new BlockSection();

    final int baseX = sx << ChunkUtil.BITS;
    final int baseY = sy << ChunkUtil.BITS;
    final int baseZ = sz << ChunkUtil.BITS;

    // A grass block at localX == 0 (reads x - 1 in sx - 1).
    blockSection.set(baseX, baseY + 5, baseZ + 5, GRASS_ID, 0, 0);
    blockSection.set(baseX + 1, baseY + 4, baseZ + 5, GRASS_ID, 0, 0);

    // A grass block at localY == 0 (reads y - 1 in sy - 1).
    blockSection.set(baseX + 10, baseY, baseZ + 10, GRASS_ID, 0, 0);
    blockSection.set(baseX + 9, baseY, baseZ + 10, GRASS_ID, 0, 0);
    blockSection.set(baseX + 10, baseY, baseZ + 9, GRASS_ID, 0, 0);
    blockSection.set(baseX + 10, baseY, baseZ + 11, GRASS_ID, 0, 0);

    final int changed =
        BetterGrassPass.applyToFreshSection(chunkSection, blockSection, variants, occlusion);

    assertEquals(0, changed);
    assertEquals(GRASS_ID, blockSection.get(baseX, baseY + 5, baseZ + 5));
    assertEquals(GRASS_ID, blockSection.get(baseX + 10, baseY, baseZ + 10));
  }
}
