package studio.hiwire.bettergrass;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.function.IntConsumer;
import javax.annotation.Nonnull;

/**
 * Applies {@link BetterGrassRule} across chunk sections.
 *
 * <p>Three entry points, because the callers write blocks very differently. {@link
 * #applyToFreshSection} runs from the section pre-load hook on a section nobody has been sent yet,
 * so it writes straight into the section holder via {@link BlockOperations#setBlockPreLoad}. {@link
 * #applyToSectionBorders} and {@link #applyAt} run on the world thread over live sections and go
 * through {@link BlockOperations#setBlock} so clients are told about the change.
 *
 * <p>Both walk only the blocks that are actually grass: {@code BlockSection} keeps a palette, so
 * {@code containsAny} rejects a section in one lookup and {@code find} enumerates just the matching
 * indices instead of all 32,768 blocks.
 */
public final class BetterGrassPass {

  /**
   * A Better Grass swap is cosmetic and must not read as breaking and replacing the block: no
   * drops, no particles, no sound, no burn-out, and no filler bookkeeping (grass is a plain cube).
   * Neighbour connection updates are suppressed too -- grass has no connected-block rule set, so
   * they would be pure overhead.
   */
  private static final int SETTINGS =
      SetBlockSettings.NO_SEND_PARTICLES
          | SetBlockSettings.NO_SEND_AUDIO
          | SetBlockSettings.NO_DROP_ITEMS
          | SetBlockSettings.NO_FIRE_ON_BREAK
          | SetBlockSettings.NO_UPDATE_NEIGHBOR_CONNECTIONS
          | SetBlockSettings.NO_SET_FILLER
          | SetBlockSettings.NO_BREAK_FILLER;

  private BetterGrassPass() {}

  /** Receives one grass block found in a section, with both its local and world coordinates. */
  @FunctionalInterface
  private interface GrassBlockVisitor {
    void visit(
        @Nonnull BlockSection section,
        int index,
        int blockId,
        int localX,
        int localY,
        int localZ,
        int worldX,
        int worldY,
        int worldZ);
  }

  /**
   * Converts grass in a section that is still being loaded, writing directly into the section.
   *
   * <p>Only positions whose whole neighbourhood lies inside this section can be decided here; see
   * {@link BlockAccessors#ofSection}. Horizontal edge blocks and the bottom layer ({@code localY ==
   * 0}) are left to {@link #applyToSectionBorders}, which runs once the section is live and its
   * neighbours are readable.
   *
   * @return the number of blocks changed
   */
  public static int applyToFreshSection(
      @Nonnull final ChunkSection chunkSection,
      @Nonnull final BlockSection blockSection,
      @Nonnull final GrassVariants variants,
      @Nonnull final FaceOcclusion occlusion) {
    final int sectionX = chunkSection.getX();
    final int sectionY = chunkSection.getY();
    final int sectionZ = chunkSection.getZ();
    final BlockAccess access = BlockAccessors.ofSection(sectionX, sectionY, sectionZ, blockSection);
    final int[] changed = {0};

    forEachGrassBlock(
        sectionX,
        sectionY,
        sectionZ,
        blockSection,
        variants.allGrassIds(),
        (section, index, blockId, localX, localY, localZ, worldX, worldY, worldZ) -> {
          final int desired =
              BetterGrassRule.desiredBlock(access, variants, occlusion, worldX, worldY, worldZ);
          if (desired == BetterGrassRule.NO_CHANGE) {
            return;
          }
          if (BlockOperations.setBlockPreLoad(
              chunkSection,
              section,
              worldX,
              worldY,
              worldZ,
              desired,
              section.getRotationIndex(index),
              section.getFiller(index))) {
            changed[0]++;
          }
        });

    return changed[0];
  }

  /**
   * Re-evaluates the boundary blocks of a live section that could not be decided during pre-load.
   *
   * <p>When {@code bottomOnly} is {@code false}, this checks the four horizontal edge strips and
   * the bottom slice ({@code localY == 0}). When {@code bottomOnly} is {@code true}, only {@code
   * localY == 0} is checked -- used when a section arrives underneath this one, since only the
   * bottom slice reads {@code y - 1} across the vertical boundary.
   *
   * @return the number of blocks changed
   */
  public static int applyToSectionBorders(
      @Nonnull final ChunkStore chunkStore,
      final int sectionX,
      final int sectionY,
      final int sectionZ,
      final boolean bottomOnly,
      @Nonnull final GrassVariants variants,
      @Nonnull final FaceOcclusion occlusion) {
    final var sectionRef = chunkStore.getChunkSectionReference(sectionX, sectionY, sectionZ);
    if (sectionRef == null || !sectionRef.isValid()) {
      return 0;
    }

    final var blockSection =
        chunkStore.getStore().getComponent(sectionRef, BlockSection.getComponentType());
    if (blockSection == null || blockSection.isSolidAir()) {
      return 0;
    }

    final BlockAccess access = BlockAccessors.ofLoadedChunks(chunkStore);
    final int[] changed = {0};

    forEachGrassBlock(
        sectionX,
        sectionY,
        sectionZ,
        blockSection,
        variants.allGrassIds(),
        (section, index, blockId, localX, localY, localZ, worldX, worldY, worldZ) -> {
          if (bottomOnly) {
            if (localY != 0) {
              return;
            }
          } else if (localY != 0
              && localX != 0
              && localX != ChunkUtil.SIZE_MINUS_1
              && localZ != 0
              && localZ != ChunkUtil.SIZE_MINUS_1) {
            return;
          }

          final int desired =
              BetterGrassRule.desiredBlock(access, variants, occlusion, worldX, worldY, worldZ);
          if (desired == BetterGrassRule.NO_CHANGE) {
            return;
          }
          if (setLiveBlock(chunkStore, sectionRef, worldX, worldY, worldZ, desired)) {
            changed[0]++;
          }
        });

    return changed[0];
  }

  /**
   * Re-evaluates a single position in a loaded world.
   *
   * <p>Used for the handful of positions a block placement or break can affect. Resolves the
   * section itself and does nothing if it is not loaded, so this is safe to call from a deferred
   * task.
   *
   * @return {@code true} if the block was changed
   */
  public static boolean applyAt(
      @Nonnull final ChunkStore chunkStore,
      @Nonnull final BlockAccess access,
      @Nonnull final GrassVariants variants,
      @Nonnull final FaceOcclusion occlusion,
      final int x,
      final int y,
      final int z) {
    final int desired = BetterGrassRule.desiredBlock(access, variants, occlusion, x, y, z);
    if (desired == BetterGrassRule.NO_CHANGE) {
      return false;
    }

    final var sectionRef = chunkStore.getChunkSectionReferenceAtBlock(x, y, z);
    if (sectionRef == null || !sectionRef.isValid()) {
      return false;
    }

    return setLiveBlock(chunkStore, sectionRef, x, y, z, desired);
  }

  /**
   * Writes one block into a live section, unrotated and without filler, the same way the engine's
   * own one-off block changes do.
   */
  private static boolean setLiveBlock(
      @Nonnull final ChunkStore chunkStore,
      @Nonnull final Ref<ChunkStore> sectionRef,
      final int x,
      final int y,
      final int z,
      final int blockId) {
    final BlockType blockType = BlockType.getAssetMap().getAsset(blockId);
    if (blockType == null) {
      return false;
    }

    return BlockOperations.setBlock(
        chunkStore,
        sectionRef,
        x,
        y,
        z,
        blockId,
        blockType,
        RotationTuple.NONE_INDEX,
        FillerBlockUtil.NO_FILLER,
        SETTINGS);
  }

  /**
   * Visits every block in the section whose id is in {@code grassIds}.
   *
   * <p>Indices are collected before being visited, so the visitor is free to write blocks without
   * mutating the palette that is being enumerated.
   */
  private static void forEachGrassBlock(
      final int sectionX,
      final int sectionY,
      final int sectionZ,
      @Nonnull final BlockSection section,
      @Nonnull final IntList grassIds,
      @Nonnull final GrassBlockVisitor visitor) {
    if (grassIds.isEmpty() || section.isSolidAir() || !section.containsAny(grassIds)) {
      return;
    }

    final var indices = new IntArrayList();
    // Explicitly typed: BlockSection.find is overloaded on IntConsumer and BiIntConsumer, and a
    // bare lambda matches both.
    final IntConsumer collect = indices::add;
    section.find(grassIds, collect);

    final int baseX = sectionX << ChunkUtil.BITS;
    final int baseY = sectionY << ChunkUtil.BITS;
    final int baseZ = sectionZ << ChunkUtil.BITS;

    for (int i = 0; i < indices.size(); i++) {
      final int index = indices.getInt(i);
      final int localX = ChunkUtil.xFromIndex(index);
      final int localY = ChunkUtil.yFromIndex(index);
      final int localZ = ChunkUtil.zFromIndex(index);

      visitor.visit(
          section,
          index,
          section.get(index),
          localX,
          localY,
          localZ,
          baseX | localX,
          baseY | localY,
          baseZ | localZ);
    }
  }
}
