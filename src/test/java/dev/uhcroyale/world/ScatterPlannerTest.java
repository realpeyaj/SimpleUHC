package dev.uhcroyale.world;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ScatterPlannerTest {

    @Test
    void generatesPointsWithinBorderMargin() {
        List<ScatterPlanner.Point2D> points = ScatterPlanner.generatePoints(20, 1500.0, 50, 100, new Random(42L));
        assertEquals(20, points.size());

        int maxCoord = (int) (1500.0 / 2.0) - 50;
        for (var p : points) {
            assertTrue(Math.abs(p.x()) <= maxCoord, "x out of bounds: " + p.x());
            assertTrue(Math.abs(p.z()) <= maxCoord, "z out of bounds: " + p.z());
        }
    }

    @Test
    void respectsMinimumDistanceWhenSpaceAllows() {
        List<ScatterPlanner.Point2D> points = ScatterPlanner.generatePoints(12, 2000.0, 50, 150, new Random(7L));
        double minSq = 150.0 * 150.0;
        for (int i = 0; i < points.size(); i++) {
            for (int j = i + 1; j < points.size(); j++) {
                assertTrue(points.get(i).distanceSquared(points.get(j)) >= minSq);
            }
        }
    }
}
