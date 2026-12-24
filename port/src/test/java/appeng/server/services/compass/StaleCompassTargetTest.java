package appeng.server.services.compass;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoSettings;

import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.storage.DimensionDataStorage;

import appeng.util.BootstrapMinecraft;

/**
 * The compass must not point at a meteorite whose mysterious cube is gone, even if the compass region still lists it.
 */
@BootstrapMinecraft
@MockitoSettings
class StaleCompassTargetTest {
    @Mock
    ServerLevel level;

    @Mock
    ServerChunkCache chunkSource;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        var dimensionalDataStorage = new DimensionDataStorage(
                tempDir.toFile(),
                DataFixers.getDataFixer(),
                RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        when(level.getDataStorage()).thenReturn(dimensionalDataStorage);
        when(level.getChunkSource()).thenReturn(chunkSource);
        when(level.getSectionsCount()).thenReturn(1);
    }

    @Test
    void testLoadedChunkWithoutCubeIsDroppedAndNextMeteoriteIsUsed() {
        var origin = new ChunkPos(0, 0);
        var stale = new ChunkPos(5, 0);
        var far = new ChunkPos(20, 0);
        CompassRegion.get(level, stale).setHasCompassTarget(stale.x, stale.z, 0, true);
        CompassRegion.get(level, far).setHasCompassTarget(far.x, far.z, 0, true);

        // The stale chunk is loaded and only has air, the far one is not loaded
        var emptySection = mock(LevelChunkSection.class);
        when(emptySection.hasOnlyAir()).thenReturn(true);
        var emptyChunk = mock(LevelChunk.class);
        when(emptyChunk.getPos()).thenReturn(stale);
        when(emptyChunk.getSections()).thenReturn(new LevelChunkSection[] { emptySection });
        when(chunkSource.getChunk(stale.x, stale.z, false)).thenReturn(emptyChunk);

        assertEquals(far.getMiddleBlockPosition(0),
                ServerCompassService.getClosestMeteorite(level, origin).orElseThrow());
        assertFalse(CompassRegion.get(level, stale).hasCompassTarget(stale.x, stale.z));
        assertTrue(CompassRegion.get(level, far).hasCompassTarget(far.x, far.z));
    }

    @Test
    void testNoMeteoriteLeftWhenTheOnlyOneIsGone() {
        var origin = new ChunkPos(0, 0);
        var stale = new ChunkPos(-3, 4);
        CompassRegion.get(level, stale).setHasCompassTarget(stale.x, stale.z, 0, true);

        var emptySection = mock(LevelChunkSection.class);
        when(emptySection.hasOnlyAir()).thenReturn(true);
        var emptyChunk = mock(LevelChunk.class);
        when(emptyChunk.getPos()).thenReturn(stale);
        when(emptyChunk.getSections()).thenReturn(new LevelChunkSection[] { emptySection });
        when(chunkSource.getChunk(stale.x, stale.z, false)).thenReturn(emptyChunk);

        assertTrue(ServerCompassService.getClosestMeteorite(level, origin).isEmpty());
    }

    @Test
    void testStaleEntryIsDroppedWhenThePaletteStillListsTheCube() {
        var origin = new ChunkPos(0, 0);
        var stale = new ChunkPos(5, 0);
        CompassRegion.get(level, stale).setHasCompassTarget(stale.x, stale.z, 0, true);

        var section = SectionCubeCountTest.sectionWithCubeCount(0);
        var chunk = mock(LevelChunk.class);
        when(chunk.getPos()).thenReturn(stale);
        when(chunk.getSections()).thenReturn(new LevelChunkSection[] { section });
        when(chunkSource.getChunk(stale.x, stale.z, false)).thenReturn(chunk);

        assertTrue(ServerCompassService.getClosestMeteorite(level, origin).isEmpty());
        assertFalse(CompassRegion.get(level, stale).hasCompassTarget(stale.x, stale.z));
    }
}
