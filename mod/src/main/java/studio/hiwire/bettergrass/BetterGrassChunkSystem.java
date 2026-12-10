package studio.hiwire.bettergrass;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.HolderSystem;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import javax.annotation.Nonnull;

/**
 * Closes the section-border seams once a chunk section is live.
 *
 * <p>The interior of a section is converted earlier, during pre-load, where nobody has been sent
 * the section yet and the change is invisible. That pass cannot decide the outermost block of each
 * horizontal edge or the bottom slice ({@code localY == 0}), because deciding them means reading a
 * neighbouring section while this one is still loading. This system picks those up afterwards, when
 * neighbours are addressable.
 *
 * <p>It fixes every side that can read this section: this section's own borders, the borders of its
 * four horizontal neighbours, and the bottom slices of the section directly above and its four
 * horizontal neighbours (whose {@code y - 1} below-diagonal reads reach into this section's top
 * slice). A section that loaded alone gets its borders finished as each neighbour shows up, so
 * borders converge with no world-wide pass and no command.
 *
 * <p>The work is deferred onto the world thread rather than done inline. That keeps it clear of
 * whatever load ordering is in flight, and costs nothing in correctness: {@link BetterGrassRule}
 * re-reads every block it looks at, so a section that unloaded in the meantime simply yields no
 * changes.
 */
public final class BetterGrassChunkSystem extends HolderSystem<ChunkStore> {

  /** The four horizontal section neighbours whose shared border needs finishing. */
  private static final int[] NEIGHBOUR_X = {0, 1, 0, -1};

  private static final int[] NEIGHBOUR_Z = {-1, 0, 1, 0};

  @Nonnull private final BetterGrassFeature feature;

  public BetterGrassChunkSystem(@Nonnull final BetterGrassFeature feature) {
    this.feature = feature;
  }

  @Override
  public Query<ChunkStore> getQuery() {
    return ChunkSection.getComponentType();
  }

  @Override
  public void onEntityAdd(
      @Nonnull final Holder<ChunkStore> holder,
      @Nonnull final AddReason reason,
      @Nonnull final Store<ChunkStore> store) {
    if (!feature.isEnabled()) {
      return;
    }

    final var chunkSection = holder.getComponent(ChunkSection.getComponentType());
    if (chunkSection == null) {
      return;
    }

    final var chunkStore = store.getExternalData();
    final int sectionX = chunkSection.getX();
    final int sectionY = chunkSection.getY();
    final int sectionZ = chunkSection.getZ();

    chunkStore.getWorld().execute(() -> finishBorders(chunkStore, sectionX, sectionY, sectionZ));
  }

  @Override
  public void onEntityRemoved(
      @Nonnull final Holder<ChunkStore> holder,
      @Nonnull final RemoveReason reason,
      @Nonnull final Store<ChunkStore> store) {
    // Nothing to undo: converted blocks are ordinary world state.
  }

  /** Re-evaluates the border blocks of this section and of each loaded neighbour that reads it. */
  private void finishBorders(
      @Nonnull final ChunkStore chunkStore,
      final int sectionX,
      final int sectionY,
      final int sectionZ) {
    final var variants = feature.variants();
    if (variants == null) {
      return;
    }

    final var occlusion = feature.occlusion();

    // This section's own horizontal edges and bottom slice.
    BetterGrassPass.applyToSectionBorders(
        chunkStore, sectionX, sectionY, sectionZ, false, variants, occlusion);

    // The four horizontal neighbours at the same Y, whose facing edges read into this section.
    for (int i = 0; i < NEIGHBOUR_X.length; i++) {
      BetterGrassPass.applyToSectionBorders(
          chunkStore,
          sectionX + NEIGHBOUR_X[i],
          sectionY,
          sectionZ + NEIGHBOUR_Z[i],
          false,
          variants,
          occlusion);
    }

    // The bottom slice (localY == 0) of the section above and its four horizontal neighbours,
    // whose below-diagonal (y - 1) lookups reach into this section's top slice (localY == 31).
    final int aboveY = sectionY + 1;
    BetterGrassPass.applyToSectionBorders(
        chunkStore, sectionX, aboveY, sectionZ, true, variants, occlusion);
    for (int i = 0; i < NEIGHBOUR_X.length; i++) {
      BetterGrassPass.applyToSectionBorders(
          chunkStore,
          sectionX + NEIGHBOUR_X[i],
          aboveY,
          sectionZ + NEIGHBOUR_Z[i],
          true,
          variants,
          occlusion);
    }
  }
}
