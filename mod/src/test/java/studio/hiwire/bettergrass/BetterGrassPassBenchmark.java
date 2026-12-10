package studio.hiwire.bettergrass;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Measures {@link BetterGrassPass#applyToFreshSection} over a synthetic but realistically shaped
 * chunk section, using the engine's own {@link ChunkSection} and {@link BlockSection}.
 *
 * <p>Off by default so it does not slow the normal build. Run with:
 *
 * <pre>./gradlew :mod:test --tests '*BetterGrassPassBenchmark' -Dbettergrass.bench=true -i</pre>
 */
@EnabledIfSystemProperty(named = "bettergrass.bench", matches = "true")
class BetterGrassPassBenchmark {

  private static final int SECTION_Y = 2;
  private static final int SECTION_BASE_Y = SECTION_Y << ChunkUtil.BITS;

  private static final int GRASS_ID = 100;
  private static final int GRASS_FULL_ID = 101;
  private static final int DIRT_ID = 500;

  private static final Map<String, Integer> BLOCK_IDS =
      Map.of("Soil_Grass", GRASS_ID, "Soil_Grass_Full", GRASS_FULL_ID);

  private final FaceOcclusion occlusion =
      blockId -> blockId == DIRT_ID || blockId == GRASS_ID || blockId == GRASS_FULL_ID;

  private final GrassVariants variants =
      GrassVariants.resolve(
          key -> BLOCK_IDS.getOrDefault(key, GrassVariants.NOT_FOUND), (base, full) -> true);

  /** One chunk section as the pre-load hook sees it. */
  private record TerrainSection(ChunkSection chunkSection, BlockSection blockSection) {

    int convert(final GrassVariants variants, final FaceOcclusion occlusion) {
      return BetterGrassPass.applyToFreshSection(chunkSection, blockSection, variants, occlusion);
    }

    BlockAccess access() {
      return BlockAccessors.ofSection(
          chunkSection.getX(), chunkSection.getY(), chunkSection.getZ(), blockSection);
    }
  }

  /**
   * Builds a section with a rolling grass surface: one grass block per column at a height that
   * varies by a few blocks around the middle of the section, dirt beneath it. That is the shape the
   * rule actually costs money on -- every column holds exactly one grass block and slopes give it
   * real work to do.
   */
  private TerrainSection buildTerrainSection() {
    final var chunkSection = new ChunkSection(null, 0, SECTION_Y, 0, false);
    final var section = new BlockSection();

    for (int x = 0; x < ChunkUtil.SIZE; x++) {
      for (int z = 0; z < ChunkUtil.SIZE; z++) {
        // A few interacting periods so the surface has slopes, flats, ridges and hollows.
        final int surfaceY =
            SECTION_BASE_Y
                + 16
                + (int) (3 * Math.sin(x * 0.35))
                + (int) (3 * Math.cos(z * 0.28))
                + (int) (2 * Math.sin((x + z) * 0.16));

        section.set(x, surfaceY, z, GRASS_ID, 0, 0);
        for (int y = surfaceY - 4; y < surfaceY; y++) {
          section.set(x, y, z, DIRT_ID, 0, 0);
        }
      }
    }

    return new TerrainSection(chunkSection, section);
  }

  @Test
  @DisplayName("benchmark: applyToFreshSection over a rolling-terrain section")
  void benchmarkFreshSection() {
    final int warmup = 200;
    final int measured = 500;

    for (int i = 0; i < warmup; i++) {
      buildTerrainSection().convert(variants, occlusion);
    }

    long totalNanos = 0;
    int changed = 0;
    for (int i = 0; i < measured; i++) {
      final var section = buildTerrainSection();
      final long start = System.nanoTime();
      changed = section.convert(variants, occlusion);
      totalNanos += System.nanoTime() - start;
    }

    final double microsPerSection = totalNanos / (double) measured / 1_000.0;
    final int grassPerSection = ChunkUtil.SIZE * ChunkUtil.SIZE;

    System.out.printf(
        "%nBetter Grass pre-load pass over one section (%d grass blocks):%n"
            + "  %.1f us/section   %.0f ns per grass block   %d blocks converted (%.0f%%)%n"
            + "  extrapolated: %.1f ms for a 21x21 chunk area (radius 10)%n%n",
        grassPerSection,
        microsPerSection,
        totalNanos / (double) measured / grassPerSection,
        changed,
        100.0 * changed / grassPerSection,
        microsPerSection * 21 * 21 / 1000.0);
  }

  @Test
  @DisplayName("benchmark: the rule alone, no section walking")
  void benchmarkRuleOnly() {
    final var section = buildTerrainSection();
    final BlockAccess access = section.access();

    // Every position the pass would evaluate, resolved once so the loop measures only the rule.
    final int surfaceSamples = ChunkUtil.SIZE * ChunkUtil.SIZE;
    final int[] xs = new int[surfaceSamples];
    final int[] ys = new int[surfaceSamples];
    final int[] zs = new int[surfaceSamples];
    int found = 0;

    for (int x = 0; x < ChunkUtil.SIZE && found < surfaceSamples; x++) {
      for (int z = 0; z < ChunkUtil.SIZE && found < surfaceSamples; z++) {
        for (int localY = 0; localY < ChunkUtil.SIZE; localY++) {
          final int y = SECTION_BASE_Y + localY;
          if (access.getBlock(x, y, z) == GRASS_ID) {
            xs[found] = x;
            ys[found] = y;
            zs[found] = z;
            found++;
            break;
          }
        }
      }
    }

    final int iterations = 2_000;
    long sink = 0;

    for (int i = 0; i < 200; i++) {
      for (int j = 0; j < found; j++) {
        sink += BetterGrassRule.desiredBlock(access, variants, occlusion, xs[j], ys[j], zs[j]);
      }
    }

    final long start = System.nanoTime();
    for (int i = 0; i < iterations; i++) {
      for (int j = 0; j < found; j++) {
        sink += BetterGrassRule.desiredBlock(access, variants, occlusion, xs[j], ys[j], zs[j]);
      }
    }
    final long elapsed = System.nanoTime() - start;

    System.out.printf(
        "%nBetterGrassRule alone: %.0f ns per block over %d blocks (sink=%d)%n%n",
        elapsed / (double) iterations / found, found, sink);
  }

  @Test
  @DisplayName("benchmark: cost of a section-ref lookup per read vs a direct section read")
  void benchmarkAccessorShape() {
    final var section = buildTerrainSection();
    final BlockAccess direct = section.access();

    final int iterations = 500_000;
    long sink = 0;

    for (int i = 0; i < 50_000; i++) {
      sink += direct.getBlock(i & 31, SECTION_BASE_Y + 16, (i >> 5) & 31);
    }

    final long start = System.nanoTime();
    for (int i = 0; i < iterations; i++) {
      sink += direct.getBlock(i & 31, SECTION_BASE_Y + 16, (i >> 5) & 31);
    }
    final long elapsed = System.nanoTime() - start;

    System.out.printf(
        "%nofSection read: %.1f ns/read (sink=%d)%n"
            + "  the command path adds a chunk-section reference lookup plus a component fetch"
            + " to every one of these.%n%n",
        elapsed / (double) iterations, sink);
  }

  @Test
  @DisplayName("sanity: the terrain actually produces conversions")
  void terrainProducesConversions() {
    final int changed = buildTerrainSection().convert(variants, occlusion);
    if (changed <= 0) {
      throw new AssertionError("benchmark terrain converted nothing; the numbers would be junk");
    }
    System.out.println("Benchmark terrain converts " + changed + " blocks per section.");
  }

  @Test
  @DisplayName("benchmark: cost of re-scanning a section that was already converted")
  void benchmarkReloadCost() {
    final var fresh = buildTerrainSection();
    fresh.convert(variants, occlusion); // convert once

    for (int i = 0; i < 200; i++) {
      fresh.convert(variants, occlusion);
    }
    final int measured = 500;
    long nanos = 0;
    for (int i = 0; i < measured; i++) {
      final long t = System.nanoTime();
      fresh.convert(variants, occlusion);
      nanos += System.nanoTime() - t;
    }

    int total = 0, border = 0;
    for (int x = 0; x < ChunkUtil.SIZE; x++) {
      for (int z = 0; z < ChunkUtil.SIZE; z++) {
        total++;
        if (x == 0 || x == ChunkUtil.SIZE_MINUS_1 || z == 0 || z == ChunkUtil.SIZE_MINUS_1) {
          border++;
        }
      }
    }
    System.out.printf(
        "%nRe-scan of an ALREADY CONVERTED section: %.1f us%n"
            + "  border columns %d of %d (%.0f%%)%n%n",
        nanos / (double) measured / 1000.0, border, total, 100.0 * border / total);
  }
}
