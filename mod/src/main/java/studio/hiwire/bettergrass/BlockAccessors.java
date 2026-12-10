package studio.hiwire.bettergrass;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import javax.annotation.Nonnull;

/** {@link BlockAccess} implementations over the two places Better Grass reads blocks from. */
public final class BlockAccessors {

  private BlockAccessors() {}

  /**
   * Reads only within a single 32&times;32&times;32 chunk section.
   *
   * <p>Used from the section pre-load hook, which runs while the section is still being loaded.
   * Reading a neighbouring section's components at that point would mean touching state owned by
   * another load, so anything outside this section is reported as {@link BlockType#UNKNOWN_ID} and
   * the rule declines to decide. The cost is that blocks on the horizontal edges and the bottom
   * layer of the section are left alone until the section is live and {@code
   * BetterGrassPass.applyToSectionBorders} can read across the boundary.
   */
  @Nonnull
  public static BlockAccess ofSection(
      final int sectionX,
      final int sectionY,
      final int sectionZ,
      @Nonnull final BlockSection section) {
    return (x, y, z) -> {
      if (ChunkUtil.chunkCoordinate(x) != sectionX
          || ChunkUtil.chunkCoordinate(y) != sectionY
          || ChunkUtil.chunkCoordinate(z) != sectionZ) {
        return BlockType.UNKNOWN_ID;
      }
      return section.get(x, y, z);
    };
  }

  /**
   * Reads any position whose chunk section is currently in memory.
   *
   * <p>Sections that are confirmed absent or outside the grid bounds read as {@link
   * BlockType#EMPTY_ID}; sections that are simply not loaded yet read as {@link
   * BlockType#UNKNOWN_ID} so {@link BetterGrassRule} defers rather than guessing.
   */
  @Nonnull
  public static BlockAccess ofLoadedChunks(@Nonnull final ChunkStore chunkStore) {
    return (x, y, z) -> {
      final int sx = ChunkUtil.chunkCoordinate(x);
      final int sy = ChunkUtil.chunkCoordinate(y);
      final int sz = ChunkUtil.chunkCoordinate(z);

      final var sectionRef = chunkStore.getChunkSectionReference(sx, sy, sz);
      if (sectionRef == null || !sectionRef.isValid()) {
        return chunkStore.canContainSection(sx, sy, sz) ? BlockType.UNKNOWN_ID : BlockType.EMPTY_ID;
      }

      final var section =
          chunkStore.getStore().getComponent(sectionRef, BlockSection.getComponentType());
      if (section == null) {
        return BlockType.UNKNOWN_ID;
      }

      return section.get(x, y, z);
    };
  }
}
