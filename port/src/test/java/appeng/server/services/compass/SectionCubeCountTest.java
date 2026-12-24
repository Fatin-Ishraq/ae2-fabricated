package appeng.server.services.compass;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import appeng.core.definitions.AEBlocks;
import appeng.util.BootstrapMinecraft;

/**
 * Lithium replaces PalettedContainer.count and also reports palette entries of blocks that are gone, with a count of 0.
 * Such an entry must not count as a mysterious cube.
 */
@BootstrapMinecraft
class SectionCubeCountTest {
    @Test
    void testCubeReportedWithZeroCountIsNotACube() {
        assertFalse(ServerCompassService.sectionHasMysteriousCube(sectionWithCubeCount(0)));
    }

    @Test
    void testCubeReportedWithCountIsACube() {
        assertTrue(ServerCompassService.sectionHasMysteriousCube(sectionWithCubeCount(1)));
    }

    @SuppressWarnings("unchecked")
    static LevelChunkSection sectionWithCubeCount(int cubeCount) {
        BlockState cube = AEBlocks.MYSTERIOUS_CUBE.block().defaultBlockState();
        var states = mock(PalettedContainer.class);
        doAnswer(invocation -> {
            PalettedContainer.CountConsumer<BlockState> consumer = invocation.getArgument(0);
            consumer.accept(cube, cubeCount);
            return null;
        }).when(states).count(any());
        var section = mock(LevelChunkSection.class);
        when(section.getStates()).thenReturn(states);
        return section;
    }
}
