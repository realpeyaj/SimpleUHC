package dev.simpleuhc.world;

import dev.simpleuhc.scenario.Scenario;
import dev.simpleuhc.scenario.ScenarioManager;
import org.bukkit.Material;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;

import java.util.Random;

/**
 * Lightweight, region-safe BlockPopulator that injects +75% boosted Iron, Gold, Diamond,
 * and Coal veins into UHC match overworld caves when {@link Scenario#ORE_BOOST} is active.
 */
public final class OreBoostPopulator extends BlockPopulator {

    private static final int[][] CARDINAL_3D = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final ScenarioManager scenarioManager;

    public OreBoostPopulator(ScenarioManager scenarioManager) {
        this.scenarioManager = scenarioManager;
    }

    @Override
    public void populate(WorldInfo worldInfo, Random random, int chunkX, int chunkZ, LimitedRegion region) {
        if (!scenarioManager.isActive(Scenario.ORE_BOOST)) {
            return;
        }
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int minY = Math.max(worldInfo.getMinHeight() + 4, -58);
        int maxY = Math.min(worldInfo.getMaxHeight() - 8, 96);

        // +75% extra cave veins per chunk (roughly matching +75% over vanilla 1.18–26.3 overworld rates)
        placeVeins(region, random, baseX, baseZ, minY, Math.min(maxY, 56), 7, 5, 8, Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE, true);
        placeVeins(region, random, baseX, baseZ, minY, Math.min(maxY, 32), 3, 4, 7, Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE, true);
        int diamondVeins = 2 + (random.nextBoolean() ? 1 : 0); // avg 2.5 extra veins/chunk (~+75%)
        placeVeins(region, random, baseX, baseZ, minY, Math.min(maxY, 14), diamondVeins, 3, 6, Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE, true);
        placeVeins(region, random, baseX, baseZ, Math.max(minY, 0), maxY, 4, 5, 9, Material.COAL_ORE, Material.DEEPSLATE_COAL_ORE, false);
    }

    private static void placeVeins(
        LimitedRegion region,
        Random random,
        int baseX,
        int baseZ,
        int minY,
        int maxY,
        int count,
        int minSize,
        int maxSize,
        Material stoneOre,
        Material deepslateOre,
        boolean preferCaveWall
    ) {
        if (maxY <= minY) {
            return;
        }
        int span = maxY - minY;
        for (int i = 0; i < count; i++) {
            int x = baseX + random.nextInt(16);
            int z = baseZ + random.nextInt(16);
            int y = minY + random.nextInt(span);

            // Bias half of boosted veins toward cave walls so caving feels noticeably richer
            if (preferCaveWall && (i & 1) == 0) {
                int caveY = findNearbyCaveWallY(region, x, y, z, minY, maxY);
                if (caveY != Integer.MIN_VALUE) {
                    y = caveY;
                }
            }

            int size = minSize + random.nextInt(maxSize - minSize + 1);
            growVein(region, random, x, y, z, size, stoneOre, deepslateOre);
        }
    }

    private static int findNearbyCaveWallY(LimitedRegion region, int x, int startY, int z, int minY, int maxY) {
        for (int dy = -6; dy <= 6; dy++) {
            int y = startY + dy;
            if (y < minY || y > maxY || !region.isInRegion(x, y, z)) {
                continue;
            }
            if (!isReplaceableRock(region.getType(x, y, z))) {
                continue;
            }
            for (int[] off : CARDINAL_3D) {
                int nx = x + off[0];
                int ny = y + off[1];
                int nz = z + off[2];
                if (region.isInRegion(nx, ny, nz)) {
                    Material neighbor = region.getType(nx, ny, nz);
                    if (neighbor == Material.CAVE_AIR || neighbor == Material.AIR) {
                        return y;
                    }
                }
            }
        }
        return Integer.MIN_VALUE;
    }

    private static void growVein(
        LimitedRegion region,
        Random random,
        int startX,
        int startY,
        int startZ,
        int targetBlocks,
        Material stoneOre,
        Material deepslateOre
    ) {
        int x = startX;
        int y = startY;
        int z = startZ;
        int placed = 0;
        for (int step = 0; step < targetBlocks * 2 && placed < targetBlocks; step++) {
            if (region.isInRegion(x, y, z)) {
                Material current = region.getType(x, y, z);
                if (isReplaceableRock(current)) {
                    boolean deep = current == Material.DEEPSLATE || current == Material.TUFF || y < 0;
                    region.setType(x, y, z, deep ? deepslateOre : stoneOre);
                    placed++;
                }
            }
            int[] dir = CARDINAL_3D[random.nextInt(CARDINAL_3D.length)];
            x += dir[0];
            y += dir[1];
            z += dir[2];
        }
    }

    private static boolean isReplaceableRock(Material mat) {
        return mat == Material.STONE
            || mat == Material.DEEPSLATE
            || mat == Material.TUFF
            || mat == Material.ANDESITE
            || mat == Material.DIORITE
            || mat == Material.GRANITE;
    }
}
