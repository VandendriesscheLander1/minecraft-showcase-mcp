package io.github.headlesshq.mcp.tools;

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StageTest {
    @Test
    void testEveryStageFitsIntoTheScreenshotAndTheClearedArea() {
        for (int blocks = 1; blocks <= Stage.MAX_BLOCKS; blocks++) {
            for (int angle = -180; angle <= 180; angle += 45) {
                Stage stage = Stage.of(64, blocks, 1 + blocks % 8, angle, 70);
                Rectangle crop = stage.crop(1920, 1080);
                String name = blocks + " blocks at " + angle + ": " + crop;
                assertTrue(crop.x > 0 && crop.y > 0 && crop.getMaxX() < 1920 && crop.getMaxY() < 1080, name);
                assertTrue(crop.width > 300 && crop.height > 300, name);

                Set<String> positions = new HashSet<>();
                for (int i = 0; i < blocks; i++) {
                    assertTrue(stage.x(i) <= 64 + 24 && stage.z(i) <= 24, name);
                    positions.add(stage.x(i) + " " + stage.z(i));
                }

                assertEquals(blocks, positions.size(), name);
            }
        }
    }

    @Test
    void testPositionsAreInserted() {
        assertEquals("/data get block 64 200 0", ShowcaseTools.insertPositions(Stage.of(64, 2, 1, 0, 70), 2, "data get block {0}"));
        assertEquals("/say 66 200 0 {a:1}", ShowcaseTools.insertPositions(Stage.of(64, 2, 1, 0, 70), 2, "/say {1} {a:1}"));
    }

    @Test
    void testCameraLooksNorthFromTheSouth() {
        Stage stage = Stage.of(64, 1, 1, 0, 70);
        assertEquals(180, stage.yaw());
        assertEquals(64.5, stage.eyeX(), 1e-6);
        assertTrue(stage.eyeZ() > 1 && stage.eyeY() > Stage.Y + 1);
    }

    @Test
    void testOrderIsWhatTheCameraSees() {
        for (int angle = -360; angle <= 360; angle += 20) {
            Stage stage = Stage.of(64, 8, 1, angle, 70); // 2 rows of 4
            double yaw = Math.toRadians(stage.yaw());
            // how far right and how far back the second block of a row and the second row are, seen from the first block
            double blockRight = -Math.cos(yaw) * (stage.x(1) - stage.x(0));
            double blockBack = -Math.sin(yaw) * (stage.x(1) - stage.x(0));
            double rowRight = -Math.sin(yaw) * (stage.z(4) - stage.z(0));
            double rowBack = Math.cos(yaw) * (stage.z(4) - stage.z(0));
            String expected = Math.abs(blockRight) > Math.abs(blockBack)
                ? (rowBack < 0 ? "back" : "front") + " row first, each from " + (blockRight > 0 ? "left to right" : "right to left")
                : (rowRight < 0 ? "right" : "left") + " row first, each from " + (blockBack > 0 ? "front to back" : "back to front");
            assertEquals(expected, stage.order(), "angle " + angle);
        }
    }

    @Test
    void testRowsAreFilled() {
        assertEquals(2, Stage.of(64, 4, 1, 0, 70).columns());
        assertEquals(8, Stage.of(64, 32, 1, 0, 70).columns());
    }

    @Test
    void testMissingModelsAreReportedSinceTheLastReload() {
        String missing = "[ModelManager/]: Missing model for variant: 'Block{mod:a}[lit=true]'";
        List<String> blocks = List.of("mod:a[lit=true]", "mod:a", "mod:ab", "stone");
        assertEquals(List.of("mod:a: Missing model for variant: 'Block{mod:a}[lit=true]'"),
                     ShowcaseTools.missingModels(List.of("Reloading ResourceManager: vanilla", missing, missing), blocks));
        assertEquals(List.of(), ShowcaseTools.missingModels(List.of(missing, "Reloading ResourceManager: vanilla"), blocks));
        assertEquals(List.of(), ShowcaseTools.missingModels(List.of(), blocks));
    }

    @Test
    void testJoinedFramesStaySmall() {
        BufferedImage joined = ShowcaseTools.join(Collections.nCopies(5, new BufferedImage(1000, 500, BufferedImage.TYPE_INT_RGB)));
        assertTrue(joined.getWidth() <= 800, "width " + joined.getWidth());
        assertEquals(joined.getWidth() / 3 / 2 * 2, joined.getHeight(), 2);
    }

}
