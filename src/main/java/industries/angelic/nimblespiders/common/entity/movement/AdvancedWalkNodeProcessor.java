package industries.angelic.nimblespiders.common.entity.movement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityCreature;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import industries.angelic.nimblespiders.common.Config;

/** Uses actual collision shapes; never loads chunks to search for a route. */
public final class AdvancedWalkNodeProcessor implements CustomPathFinder.Surface {

    private final World world;
    final CustomPathFinder.Graph graph = new CustomPathFinder.Graph();
    private final float bodyWidth, bodyHeight;
    // A search can revisit one cell from every attachment face. -1 is solid, 0 is clear air.
    private final SurfaceCells<Integer> supported = new SurfaceCells<>();

    public AdvancedWalkNodeProcessor(EntityCreature entity) {
        bodyWidth = entity.width;
        bodyHeight = entity.height;
        this.world = entity.worldObj;
    }

    private AxisAlignedBB box(double x, double y, double z) {
        double half = bodyWidth / 2.0;
        double center = Math.ceil(bodyWidth) / 2.0;
        return AxisAlignedBB.getBoundingBox(
            x + center - half,
            y,
            z + center - half,
            x + center + half,
            y + bodyHeight,
            z + center + half);
    }

    private boolean clear(AxisAlignedBB box) {
        int x1 = MathHelper.floor_double(box.minX), y1 = MathHelper.floor_double(box.minY),
            z1 = MathHelper.floor_double(box.minZ);
        int x2 = MathHelper.floor_double(box.maxX), y2 = MathHelper.floor_double(box.maxY),
            z2 = MathHelper.floor_double(box.maxZ);
        if (y1 < 0 || y2 >= world.getActualHeight() || !world.checkChunksExist(x1 - 1, y1, z1 - 1, x2 + 1, y2, z2 + 1))
            return false;
        for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) for (int z = z1; z <= z2; z++) {
            Block block = world.getBlock(x, y, z);
            if (block.getMaterial() == Material.lava || block == Blocks.fire || block == Blocks.cactus) return false;
        }
        List<AxisAlignedBB> collisions = world.func_147461_a(box);
        if (collisions.isEmpty()) return true;
        // Thin floor coverings (including lily pads) share a cell with the feet.
        // Check the raised body too, so the extra height cannot clip a low ceiling.
        double floor = box.minY;
        for (AxisAlignedBB hit : collisions) {
            if (hit.maxY > box.minY + .0625 || hit.minY < Math.floor(box.minY)) return false;
            floor = Math.max(floor, hit.maxY);
        }
        return world.func_147461_a(box.getOffsetBoundingBox(0, floor - box.minY, 0))
            .isEmpty();
    }

    private int support(int x, int y, int z) {
        long key = CustomPathFinder.key(x, y, z);
        Integer cached = supported.get(key);
        if (cached != null) return Math.max(0, cached);
        int result = cubeFaces(x, y, z);
        if (result == UNKNOWN) {
            AxisAlignedBB body = box(x, y, z);
            result = !clear(body) ? -1
                : world.getBlock(x, y, z)
                    .getMaterial() == Material.water ? 63 : supportFaces(body, x, y, z);
        }
        supported.put(key, result);
        return Math.max(0, result);
    }

    private static final int UNKNOWN = -2;

    private static boolean cube(Block b) {
        return b == Blocks.grass || b == Blocks.dirt
            || b == Blocks.stone
            || b == Blocks.cobblestone
            || b == Blocks.planks
            || b == Blocks.glass;
    }

    // A body and its six probes touch the same columns. With only air and plain cubes, scan them
    // once. A cube touching just an edge or a corner does not support either face.
    private int cubeFaces(int x, int y, int z) {
        int w = (int) Math.ceil(bodyWidth), h = (int) Math.ceil(bodyHeight);
        if (bodyWidth == w || y < 2
            || y + h >= world.getActualHeight()
            || !world.checkChunksExist(x - 1, y, z - 1, x + w, y + h, z + w)) return UNKNOWN;
        int mask = 0;
        Chunk chunk = null;
        for (int i = x - 1; i <= x + w; i++) for (int j = z - 1; j <= z + w; j++) {
            int side = i < x ? 16 : i == x + w ? 32 : 0;
            if (j < z || j == z + w) {
                if (side != 0) continue;
                side = j < z ? 4 : 8;
            }
            if (chunk == null || chunk.xPosition != i >> 4 || chunk.zPosition != j >> 4)
                chunk = world.getChunkFromChunkCoords(i >> 4, j >> 4);
            // Vanilla collision queries include the row below the lowest probe for tall blocks.
            int low = side == 0 ? y - 2 : y - 1;
            int high = side == 0 ? y + h : y + (int) bodyHeight;
            for (int k = low; k <= high; k++) {
                Block block = chunk.getBlock(i & 15, k, j & 15);
                if (block == Blocks.air) continue;
                if (!cube(block)) return UNKNOWN;
                if (side != 0) {
                    if (k >= y && k < y + h) mask |= side;
                } else if (k == y - 1) mask |= 1;
                else if (k == y + h) mask |= 2;
                else if (k >= y) return -1;
            }
        }
        return mask;
    }

    public boolean isSupportedCell(int x, int y, int z) {
        return support(x, y, z) != 0;
    }

    public int getSupportFaces(int x, int y, int z) {
        return support(x, y, z);
    }

    public boolean isClearCell(int x, int y, int z) {
        Integer cached = supported.get(CustomPathFinder.key(x, y, z));
        return cached == null ? clear(box(x, y, z)) : cached >= 0;
    }

    private boolean collides(double x1, double y1, double z1, double x2, double y2, double z2) {
        for (Object collision : world.func_147461_a(AxisAlignedBB.getBoundingBox(x1, y1, z1, x2, y2, z2))) {
            AxisAlignedBB box = (AxisAlignedBB) collision;
            if (box.maxX > box.minX && box.maxY > box.minY && box.maxZ > box.minZ) return true;
        }
        return false;
    }

    private AxisAlignedBB faceBox(AxisAlignedBB body, double x, double y, double z, int face) {
        double width = Math.ceil(bodyWidth), height = Math.ceil(bodyHeight);
        // Bit order follows ForgeDirection: down, up, north, south, west, east.
        // Tangential bounds use the real body, excluding corner-only block contacts.
        switch (face) {
            case 0:
                return AxisAlignedBB.getBoundingBox(body.minX, y - 0.55, body.minZ, body.maxX, y + 0.001, body.maxZ);
            case 1:
                return AxisAlignedBB
                    .getBoundingBox(body.minX, y + height - 0.001, body.minZ, body.maxX, y + height + 0.05, body.maxZ);
            case 2:
                return AxisAlignedBB.getBoundingBox(body.minX, body.minY, z - 0.05, body.maxX, body.maxY, z + 0.001);
            case 3:
                return AxisAlignedBB
                    .getBoundingBox(body.minX, body.minY, z + width - 0.001, body.maxX, body.maxY, z + width + 0.05);
            case 4:
                return AxisAlignedBB.getBoundingBox(x - 0.05, body.minY, body.minZ, x + 0.001, body.maxY, body.maxZ);
            default:
                return AxisAlignedBB
                    .getBoundingBox(x + width - 0.001, body.minY, body.minZ, x + width + 0.05, body.maxY, body.maxZ);
        }
    }

    private int supportFaces(AxisAlignedBB body, int x, int y, int z) {
        int faces = 0;
        for (int face = 0; face < 6; face++) {
            AxisAlignedBB probe = faceBox(body, x, y, z, face);
            if (collides(probe.minX, probe.minY, probe.minZ, probe.maxX, probe.maxY, probe.maxZ)) faces |= 1 << face;
        }
        return faces;
    }

    private boolean continuousSupport(int x, int y, int z, int nx, int ny, int nz, int fromFace, int toFace) {
        // Supported endpoints alone do not connect a wall to a nearby floating floor. Find
        // the exact intervals of the sweep with face contact, so even a sub-block gap is rejected.
        // Most sweeps see the floor in order. Grow the connected interval immediately and only keep
        // out-of-order contacts that might bridge a gap at the end.
        List<double[]> intervals = null;
        double end = 0;
        double[] interval = new double[2];
        AxisAlignedBB body = box(x, y, z);
        double dx = nx - x, dy = ny - y, dz = nz - z;
        for (int face = 0; face < 6; face++) {
            if (face != fromFace && face != toFace) continue;
            AxisAlignedBB probe = faceBox(body, x, y, z, face);
            for (Object value : world.func_147461_a(probe.addCoord(dx, dy, dz))) {
                AxisAlignedBB block = (AxisAlignedBB) value;
                if (block.maxX <= block.minX || block.maxY <= block.minY || block.maxZ <= block.minZ) continue;
                interval[0] = 0;
                interval[1] = 1;
                if (overlapInterval(probe.minX, probe.maxX, block.minX, block.maxX, dx, interval)
                    && overlapInterval(probe.minY, probe.maxY, block.minY, block.maxY, dy, interval)
                    && overlapInterval(probe.minZ, probe.maxZ, block.minZ, block.maxZ, dz, interval)) {
                    if (interval[0] <= end + 1.0E-7) {
                        end = Math.max(end, interval[1]);
                        if (end >= 1) return true;
                    } else {
                        if (intervals == null) intervals = new ArrayList<>();
                        intervals.add(interval.clone());
                    }
                }
            }
        }
        if (intervals == null) return false;
        intervals.sort(Comparator.comparingDouble(contact -> contact[0]));
        for (double[] contact : intervals) {
            if (contact[0] > end + 1.0E-7) return false;
            end = Math.max(end, contact[1]);
            if (end >= 1) return true;
        }
        return false;
    }

    private static boolean overlapInterval(double min, double max, double blockMin, double blockMax, double motion,
        double[] interval) {
        if (motion == 0) return max > blockMin && min < blockMax;
        double a = (blockMin - max) / motion, b = (blockMax - min) / motion;
        interval[0] = Math.max(interval[0], Math.min(a, b));
        interval[1] = Math.min(interval[1], Math.max(a, b));
        return interval[0] < interval[1];
    }

    private static boolean connectedFaces(int from, int to) {
        for (int a = 0; a < 6; a++) for (int b = 0; b < 6; b++) {
            if ((from & 1 << a) != 0 && (to & 1 << b) != 0 && b != (a ^ 1)) return true;
        }
        return false;
    }

    @Override
    public boolean canMove(int x, int y, int z, int nx, int ny, int nz) {
        int from = support(x, y, z), to = support(nx, ny, nz);
        if (to == 0 || from == 0 && ny > y) return false;
        // A floating spider can step onto a lily pad, but cannot surface through it.
        // Still allow escape from underneath one.
        if (world.getBlock(nx, ny, nz)
            .getMaterial() == Material.water && world.getBlock(nx, ny + 1, nz) == Blocks.waterlily) return false;
        // Walking cannot transfer directly between facing walls across an air gap, or from a
        // floor to a disconnected ceiling. Reach a connecting face (or plan a drop) instead.
        if (from != 0 && !connectedFaces(from, to)) return false;
        if (sweepClear(x, y, z, nx, ny, nz)) return true;
        // Convex corners require an L-shaped sweep around the edge, not a diagonal through it.
        // Both endpoints must have face support; the intermediate point must be outside the block.
        if (from == 0) return false;
        return cornerClear(x, y, z, nx, y, z, nx, ny, nz) || cornerClear(x, y, z, x, ny, z, nx, ny, nz)
            || cornerClear(x, y, z, x, y, nz, nx, ny, nz);
    }

    @Override
    public boolean canMove(int x, int y, int z, int face, int nx, int ny, int nz, int nextFace) {
        // A continuous floor and empty space over the entire swept rectangle prove both checks.
        // A miss only means that the individual collision shapes must be tested.
        if (face == 0 && nextFace == 0 && ny == y && flat(x, y, z, nx, nz)) return true;
        if (nextFace == (face ^ 1) || !canMove(x, y, z, nx, ny, nz)) return false;
        if (support(x, y, z) == 0 || world.getBlock(x, y, z)
            .getMaterial() == Material.water
            || world.getBlock(nx, ny, nz)
                .getMaterial() == Material.water)
            return true;
        return continuousSupport(x, y, z, nx, ny, nz, face, nextFace);
    }

    private boolean flat(int x, int y, int z, int nx, int nz) {
        int width = (int) Math.ceil(bodyWidth);
        // Exact block-width bodies also scan the cell touching their positive edge for hazards.
        if (bodyWidth == width || Math.abs(x - nx) > 1 || Math.abs(z - nz) > 1) return false;
        int x1 = Math.min(x, nx), z1 = Math.min(z, nz);
        int x2 = Math.max(x, nx) + width - 1, z2 = Math.max(z, nz) + width - 1;
        int top = y + (int) bodyHeight;
        if (y < 1 || top >= world.getActualHeight() || !world.checkChunksExist(x1 - 1, y, z1 - 1, x2 + 1, top, z2 + 1))
            return false;
        // Keep references local. Searches may resume after a chunk unload or a change to the floor.
        Chunk chunk = null;
        for (int i = x1; i <= x2; i++) for (int j = z1; j <= z2; j++) {
            if (chunk == null || chunk.xPosition != i >> 4 || chunk.zPosition != j >> 4)
                chunk = world.getChunkFromChunkCoords(i >> 4, j >> 4);
            if (!cube(chunk.getBlock(i & 15, y - 1, j & 15))) return false;
            for (int k = y; k <= top; k++) if (chunk.getBlock(i & 15, k, j & 15) != Blocks.air) return false;
        }
        return true;
    }

    private boolean cornerClear(int x, int y, int z, int mx, int my, int mz, int nx, int ny, int nz) {
        return clear(box(mx, my, mz)) && sweepClear(x, y, z, mx, my, mz) && sweepClear(mx, my, mz, nx, ny, nz);
    }

    private boolean sweepClear(int x, int y, int z, int nx, int ny, int nz) {
        if (!isClearCell(nx, ny, nz)) return false;
        // On level terrain one clear box covering all three samples proves the sweep clear. An obstacle
        // in an unused corner says nothing about a diagonal, so keep the individual checks on a miss.
        if (ny == y) {
            double dx = nx - x, dz = nz - z;
            AxisAlignedBB sweep = box(x + dx * .25, y, z + dz * .25);
            if (clear(sweep.addCoord(dx * .5, 0, dz * .5))) return true;
        }
        for (int i = 1; i < 4; i++) {
            double t = i / 4.0;
            if (!clear(box(x + (nx - x) * t, y + (ny - y) * t, z + (nz - z) * t))) return false;
        }
        return true;
    }

    public boolean canDropTo(double x, double y, double z, double landingY) {
        if (y <= landingY || y - landingY > Config.maxDropHeight) return false;
        double half = bodyWidth / 2.0;
        // Reconstructing the top from feet + float height can put it a few ulps inside
        // the ceiling we are leaving. Keep the floor and shaft collision checks intact.
        return clear(
            AxisAlignedBB.getBoundingBox(x - half, landingY, z - half, x + half, y + bodyHeight - 1e-7, z + half));
    }

    @Override
    public int getDropY(int x, int y, int z) {
        int faces = support(x, y, z);
        if (faces == 0 || (faces & 1) != 0) return y;
        double center = Math.ceil(bodyWidth) / 2.0;
        double departureY = y + ((faces & 2) != 0 ? Math.ceil(bodyHeight) - bodyHeight : 0);
        // A fall is a directed edge to the first supported floor below this wall/ceiling.
        // It can be followed by another climb, even when the target is above the landing.
        for (int landingY = y - 1; landingY >= Math.max(0, y - Config.maxDropHeight); landingY--) {
            int below = support(x, landingY, z);
            if (!isClearCell(x, landingY, z)) return y;
            if ((below & 1) != 0) {
                return canDropTo(x + center, departureY, z + center, landingY)
                    && canLandAt(x + center, landingY, z + center) ? landingY : y;
            }
        }
        return y;
    }

    public boolean canLandAt(double x, double y, double z) {
        double half = bodyWidth / 2.0;
        return collides(x - half, y - 0.15, z - half, x + half, y + 0.001, z + half);
    }

    public boolean canReachAfterLanding(double x, double y, double z, Entity target) {
        double halfCell = Math.ceil(bodyWidth) / 2;
        int sx = MathHelper.floor_double(x - halfCell + 0.5), sy = MathHelper.floor_double(y),
            sz = MathHelper.floor_double(z - halfCell + 0.5);
        int tx = MathHelper.floor_double(target.posX - halfCell + 0.5),
            ty = MathHelper.floor_double(target.boundingBox.minY),
            tz = MathHelper.floor_double(target.posZ - halfCell + 0.5);
        if (sx == tx && sy == ty && sz == tz) return true;
        List<CustomPathFinder.Node> route = new CustomPathFinder().find(this, sx, sy, sz, tx, ty, tz, 8, 256);
        if (route.isEmpty()) return false;
        CustomPathFinder.Node end = route.get(route.size() - 1);
        return end.x == tx && end.y == ty && end.z == tz;
    }

    public boolean hasCeiling(int x, int y, int z) {
        AxisAlignedBB body = box(x, y, z);
        return !world
            .func_147461_a(
                AxisAlignedBB.getBoundingBox(
                    body.minX,
                    y + Math.ceil(bodyHeight) - 0.05,
                    body.minZ,
                    body.maxX,
                    y + Math.ceil(bodyHeight) + 0.05,
                    body.maxZ))
            .isEmpty();
    }
}
