package dev.uhcroyale.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates well-spaced scatter coordinates inside a square border without world access.
 */
public final class ScatterPlanner {

    private ScatterPlanner() {}

    public record Point2D(int x, int z) {
        public double distanceSquared(Point2D other) {
            long dx = (long) x - other.x;
            long dz = (long) z - other.z;
            return (double) (dx * dx + dz * dz);
        }
    }

    public static List<Point2D> generatePoints(
        int count,
        double borderDiameter,
        int marginFromBorder,
        int minDistance,
        Random random
    ) {
        if (count <= 0) {
            return List.of();
        }
        int halfRadius = Math.max(16, (int) Math.floor(borderDiameter / 2.0) - marginFromBorder);
        List<Point2D> chosen = new ArrayList<>(count);
        double minDistSq = (double) minDistance * minDistance;

        for (int i = 0; i < count; i++) {
            Point2D candidate = null;
            double activeMinSq = minDistSq;

            for (int relax = 0; relax < 4 && candidate == null; relax++) {
                for (int attempt = 0; attempt < 64; attempt++) {
                    int x = random.nextInt(-halfRadius, halfRadius + 1);
                    int z = random.nextInt(-halfRadius, halfRadius + 1);
                    Point2D point = new Point2D(x, z);
                    if (isSpaced(point, chosen, activeMinSq)) {
                        candidate = point;
                        break;
                    }
                }
                activeMinSq *= 0.5;
            }

            if (candidate == null) {
                double angle = (2.0 * Math.PI * i) / count;
                int ring = Math.max(8, (int) (halfRadius * 0.75));
                candidate = new Point2D((int) Math.round(Math.cos(angle) * ring), (int) Math.round(Math.sin(angle) * ring));
            }
            chosen.add(candidate);
        }
        return chosen;
    }

    private static boolean isSpaced(Point2D candidate, List<Point2D> existing, double minDistSq) {
        for (Point2D point : existing) {
            if (candidate.distanceSquared(point) < minDistSq) {
                return false;
            }
        }
        return true;
    }
}
