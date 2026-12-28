package industries.angelic.nimblespiders.common.entity.movement;

import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityCreature;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.PathEntity;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import industries.angelic.nimblespiders.common.Config;
import industries.angelic.nimblespiders.common.SpiderDebug;
import industries.angelic.nimblespiders.common.entity.mob.SpiderClimber;

/** 1.7.10 navigation with progress measured in all three dimensions. */
public class AdvancedClimberPathNavigator extends PathNavigate {

    private final EntityCreature climber;
    private PathEntity path;
    private double speed;
    private int stuckTicks;
    private long watchedCell, difficultCell;
    private double bestDistance;
    private int retryUntil;
    private SurfaceRoutes.Search pending;
    private boolean traceSearch;
    private boolean failed;
    private boolean crossingWater;
    private double requestedSpeed;
    private int pendingX, pendingY, pendingZ;

    public AdvancedClimberPathNavigator(EntityCreature entity, World world) {
        super(entity, world);
        climber = entity;
    }

    private int cell(double coordinate) {
        return MathHelper.floor_double(coordinate - Math.ceil(climber.width) / 2 + .5);
    }

    private SurfaceRoutes.Search start(int x, int y, int z, boolean share) {
        int sx = cell(climber.posX);
        int sy = MathHelper.floor_double(climber.boundingBox.minY + 0.001);
        int sz = cell(climber.posZ);
        int range = Math.min(64, (int) getPathSearchRange());
        int face = SpiderClimber.get(climber)
            .getWalkingSide()
            .getLeft()
            .ordinal();
        if (share && climber.ticksExisted < retryUntil) {
            // A personal detour must never poison a shared search or its terrain.
            SurfaceRoutes.Search retry = new SurfaceRoutes.Search(
                new AdvancedWalkNodeProcessor(climber),
                sx,
                sy,
                sz,
                x,
                y,
                z,
                range,
                face);
            retry.finder()
                .preferDetour(difficultCell);
            return retry;
        }
        if (share) return SurfaceRoutes.request(climber, sx, sy, sz, x, y, z, range, face);
        return new SurfaceRoutes.Search(new AdvancedWalkNodeProcessor(climber), sx, sy, sz, x, y, z, range, face);
    }

    private PathEntity result(CustomPathFinder finder, boolean trace) {
        List<CustomPathFinder.Node> nodes = finder.path();
        if (trace) SpiderClimber.get(climber).debug.event(
            "SEARCH outcome=" + finder.searchResult + " examined=" + finder.examinedNodes + " nodes=" + nodes.size());
        if (nodes.isEmpty()) return null;
        PathPoint[] points = new PathPoint[nodes.size()];
        for (int i = 0; i < points.length; i++) {
            CustomPathFinder.Node node = nodes.get(i);
            points[i] = node.drop ? new DropPoint(node.x, node.y, node.z)
                : new SurfacePoint(node.x, node.y, node.z, node.face);
        }
        return new PathEntity(points);
    }

    // Vanilla path queries return a concrete route and must not disturb movement in progress.
    @Override
    public PathEntity getPathToXYZ(double x, double y, double z) {
        if (climber.ridingEntity != null) return null;
        CustomPathFinder finder = start(cell(x), MathHelper.floor_double(y), cell(z), false).finder();
        finder.advance(Config.pathSearchBudget);
        return result(finder, false);
    }

    @Override
    public PathEntity getPathToEntityLiving(Entity target) {
        // A* already connects each reachable wall or ceiling to its safe landing through
        // getDropY. The rest of the route from that landing is part of the same search.
        return getPathToXYZ(target.posX, target.boundingBox.minY, target.posZ);
    }

    @Override
    public boolean tryMoveToEntityLiving(Entity target, double speed) {
        return tryMoveToXYZ(target.posX, target.boundingBox.minY, target.posZ, speed);
    }

    @Override
    public boolean tryMoveToXYZ(double x, double y, double z, double speed) {
        if (climber.ridingEntity != null) return false;
        int tx = cell(x), ty = MathHelper.floor_double(y), tz = cell(z);
        requestedSpeed = speed;
        boolean same = pendingX == tx && pendingY == ty && pendingZ == tz;
        // Some goals poll tryMoveToXYZ to decide when to abandon an unreachable
        // item. Deliver a finished miss once to that request, never to a new goal.
        if (failed) {
            failed = false;
            if (same) return false;
        }
        if (pending != null && same) return true;
        if (following()) {
            PathPoint end = path.getFinalPathPoint();
            if (close(path.getPathPointFromIndex(path.getCurrentPathIndex())) && end.xCoord == tx
                && end.yCoord == ty
                && end.zCoord == tz) {
                cancelPlan();
                this.speed = speed;
                return true;
            }
        }
        pendingX = tx;
        pendingY = ty;
        pendingZ = tz;
        cancelPlan();
        pending = start(tx, ty, tz, true);
        traceSearch = SpiderClimber.get(climber).debug.beginSearch();
        if (traceSearch) SpiderClimber.get(climber).debug.event("REQUEST " + SpiderDebug.vector(x, y, z));
        return true;
    }

    private boolean close(PathPoint point) {
        double half = Math.ceil(climber.width) / 2;
        return climber.getDistanceSq(point.xCoord + half, point.yCoord, point.zCoord + half) < 4;
    }

    private void cancelPlan() {
        if (pending != null) pending.release();
        pending = null;
    }

    private void plan() {
        if (pending == null || !pending.advance()) return;
        PathEntity next = result(pending.finder(), traceSearch);
        cancelPlan();
        if (traceSearch) SpiderClimber.get(climber).debug.event("SELECTED_PATH " + SpiderDebug.path(next));
        // The old route may have carried us through the first few cells while replanning.
        if (next != null) {
            for (int i = next.getCurrentPathLength() - 2; i > 0; i--) {
                PathPoint point = next.getPathPointFromIndex(i);
                if (point.xCoord == cell(climber.posX) && point.zCoord == cell(climber.posZ)
                    && Math.abs(point.yCoord - climber.boundingBox.minY) < 1) {
                    next.setCurrentPathIndex(i + 1);
                    break;
                }
            }
        }
        // A leap or knockback can put even the start out of reach while planning.
        // Rebase on the new position instead of walking back to a stale first node.
        if (next != null && next.getCurrentPathIndex() == 0 && !close(next.getPathPointFromIndex(0))) {
            path = null;
            pending = start(pendingX, pendingY, pendingZ, true);
            return;
        }
        failed = !setPath(next, requestedSpeed);
    }

    @Override
    public boolean setPath(PathEntity next, double speed) {
        cancelPlan();
        failed = false;
        if (next == null) {
            clearPathEntity();
            return false;
        }
        if (!following() || !sameSurfacePath(next, path)) {
            path = next;
            // The first node describes our current cell, not a waypoint to walk back to.
            if (path.getCurrentPathIndex() == 0 && path.getCurrentPathLength() > 1) path.incrementPathIndex();
        }
        this.speed = speed;
        return !noPath();
    }

    private static boolean sameSurfacePath(PathEntity a, PathEntity b) {
        if (!a.isSamePath(b)) return false;
        for (int i = 0; i < a.getCurrentPathLength(); i++) {
            PathPoint first = a.getPathPointFromIndex(i), second = b.getPathPointFromIndex(i);
            if ((first instanceof DropPoint) != (second instanceof DropPoint)) return false;
            if (first instanceof SurfacePoint && second instanceof SurfacePoint
                && ((SurfacePoint) first).face != ((SurfacePoint) second).face) return false;
        }
        return true;
    }

    @Override
    public void setSpeed(double speed) {
        requestedSpeed = speed;
        this.speed = speed;
    }

    @Override
    public PathEntity getPath() {
        return path;
    }

    @Override
    public boolean noPath() {
        return pending == null && !following();
    }

    public boolean isCrossingWater() {
        return crossingWater && following();
    }

    // Water cells allow all six faces for routing. At the surface, steer through the
    // middle of the cell instead of clinging to a lily pad or a nearby wall.
    private boolean updateWaterState(PathPoint point, ForgeDirection side) {
        Block current = blockAt(point);
        crossingWater = atSurface(current, point);
        int index = path.getCurrentPathIndex();
        // A route directly up the bank needs wall attachment as soon as it leaves the water.
        boolean climbing = side.offsetY == 0 && point.yCoord > climber.posY + .25;
        if (!crossingWater && !climbing && index > 0) {
            PathPoint previous = path.getPathPointFromIndex(index - 1);
            crossingWater = atSurface(blockAt(previous), previous);
        }
        return current.getMaterial() == Material.water;
    }

    private Block blockAt(PathPoint point) {
        return climber.worldObj.getBlock(point.xCoord, point.yCoord, point.zCoord);
    }

    private boolean atSurface(Block block, PathPoint point) {
        return block.getMaterial() == Material.water || block == Blocks.waterlily
            || climber.worldObj.getBlock(point.xCoord, point.yCoord - 1, point.zCoord)
                .getMaterial() == Material.water;
    }

    private boolean following() {
        return path != null && !path.isFinished();
    }

    @Override
    public void clearPathEntity() {
        stuckTicks = 0;
        cancelPlan();
        failed = false;
        path = null;
    }

    @Override
    public void onUpdateNavigation() {
        crossingWater = false;
        if (climber.ridingEntity != null || !SpiderClimber.get(climber)
            .isActive()
            || SpiderClimber.get(climber)
                .isPlayerControlled()) {
            clearPathEntity();
            return;
        }
        if (SpiderClimber.get(climber)
            .isDropping()) return;
        plan();
        if (!following()) return;
        PathPoint point = path.getPathPointFromIndex(path.getCurrentPathIndex());
        // Measure progress toward the same waypoint across repeated path requests.
        // A body circling a ledge can move a long way without ever getting closer.
        long cell = CustomPathFinder.key(point.xCoord, point.yCoord, point.zCoord);
        double half = Math.ceil(climber.width) / 2;
        double y = waypointY(point);
        double distance = climber.getDistance(point.xCoord + half, y, point.zCoord + half);
        if (cell != watchedCell || distance < bestDistance - .12 || stuckTicks == 0) {
            watchedCell = cell;
            bestDistance = distance;
            stuckTicks = 1;
        } else if (++stuckTicks > 32 && pending == null) {
            PathPoint end = path.getFinalPathPoint();
            difficultCell = cell;
            retryUntil = climber.ticksExisted + 100;
            stuckTicks = 0;
            path = null;
            tryMoveToXYZ(end.xCoord + half, end.yCoord, end.zCoord + half, speed);
            return;
        }
        if (point instanceof DropPoint) {
            AdvancedWalkNodeProcessor processor = new AdvancedWalkNodeProcessor(climber);
            if (processor.canDropTo(climber.posX, climber.posY, climber.posZ, point.yCoord)
                && processor.canLandAt(climber.posX, point.yCoord, climber.posZ)) {
                SpiderClimber.get(climber).debug.event("PLANNED_DROP landing=" + point);
                path.incrementPathIndex();
                stuckTicks = 0;
                SpiderClimber.get(climber)
                    .beginPlannedDrop();
                return;
            }
            // Align with the planned departure column before letting go.
            PathPoint departure = path.getPathPointFromIndex(path.getCurrentPathIndex() - 1);
            climber.getMoveHelper()
                .setMoveTo(
                    departure.xCoord + Math.ceil(climber.width) / 2,
                    waypointY(departure),
                    departure.zCoord + Math.ceil(climber.width) / 2,
                    speed);
            return;
        }
        ForgeDirection side = waypointSide(point);
        boolean inWater = updateWaterState(point, side);
        double padding = crossingWater ? 0 : half - climber.width / 2;
        double x = point.xCoord + half + side.offsetX * padding;
        double z = point.zCoord + half + side.offsetZ * padding;
        double dx = Math.abs(x - climber.posX), dy = Math.abs(y - climber.posY), dz = Math.abs(z - climber.posZ);
        // Water cells are walkable at any depth, but a spider floats: a waypoint below it would keep it turning in
        // place over the spot. For a waypoint in water, being above or below it is enough.
        if (inWater && y < climber.posY) y = climber.posY;
        // Keep swimming at the surface. Falling under a lily pad blocks the way back up.
        if (climber.isInWater() && crossingWater) climber.motionY = Math.max(.04, climber.motionY);
        // At a bank or the lip of an overhang, a vertical target cannot
        // be reached by turning on the horizontal plane.
        if (y > climber.posY + .25 && dx < 1 && dz < 1) {
            if (climber.isInWater()) climber.motionY = Math.max(.12, climber.motionY);
            else if (climber.onGround && side.offsetY == 0
                && dx < .35
                && dz < .35
                && SpiderClimber.get(climber).orientationNormal.y > .9)
                climber.getJumpHelper()
                    .setJumping();
        }
        if (dx < (side.offsetX != 0 ? 0.6 : 0.35) && (inWater || dy < (side.offsetY != 0 ? 0.6 : 0.35))
            && dz < (side.offsetZ != 0 ? 0.6 : 0.35)) {
            path.incrementPathIndex();
            if (!following()) return;
            onNextWaypoint();
        } else climber.getMoveHelper()
            .setMoveTo(x, y, z, speed);
    }

    private void onNextWaypoint() {
        PathPoint point = path.getPathPointFromIndex(path.getCurrentPathIndex());
        if (point instanceof DropPoint) return;
        ForgeDirection side = waypointSide(point);
        updateWaterState(point, side);
        double padding = crossingWater ? 0 : (Math.ceil(climber.width) - climber.width) / 2;
        climber.getMoveHelper()
            .setMoveTo(
                point.xCoord + Math.ceil(climber.width) / 2 + side.offsetX * padding,
                waypointY(point),
                point.zCoord + Math.ceil(climber.width) / 2 + side.offsetZ * padding,
                speed);
    }

    /** A route through a corner chooses one of the competing nearby surfaces. */
    public ForgeDirection routeSide() {
        if (!following()) return ForgeDirection.UNKNOWN;
        PathPoint point = path.getPathPointFromIndex(path.getCurrentPathIndex());
        if (!(point instanceof SurfacePoint) || point instanceof DropPoint) return ForgeDirection.UNKNOWN;
        ForgeDirection side = waypointSide(point);
        if (Math.abs(point.yCoord - climber.posY) > 1) return ForgeDirection.UNKNOWN;
        if (side == ForgeDirection.DOWN && point.yCoord > climber.posY + .55) return ForgeDirection.UNKNOWN;
        return side;
    }

    public ForgeDirection getClimbEntrySide() {
        if (!following()) return ForgeDirection.UNKNOWN;
        PathPoint point = path.getPathPointFromIndex(path.getCurrentPathIndex());
        if (point instanceof DropPoint || point.yCoord <= climber.posY + 0.25) return ForgeDirection.UNKNOWN;
        ForgeDirection side = waypointSide(point);
        return side.offsetY == 0 ? side : ForgeDirection.UNKNOWN;
    }

    private ForgeDirection waypointSide(PathPoint point) {
        if (point instanceof SurfacePoint) return ForgeDirection.getOrientation(((SurfacePoint) point).face);
        ForgeDirection current = SpiderClimber.get(climber)
            .getWalkingSide()
            .getLeft();
        int faces = new AdvancedWalkNodeProcessor(climber).getSupportFaces(point.xCoord, point.yCoord, point.zCoord);
        if ((faces & 1 << current.ordinal()) != 0) return current;
        // Align with the destination surface before turning upward. Wide spiders otherwise stop
        // at the grid-cell center, beyond the wall's reach, and try to climb unsupported air.
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            if ((faces & 1 << side.ordinal()) != 0) return side;
        }
        return current;
    }

    private static class SurfacePoint extends PathPoint {

        private final int face;

        private SurfacePoint(int x, int y, int z, int face) {
            super(x, y, z);
            this.face = face;
        }

        @Override
        public String toString() {
            return super.toString() + "@" + ForgeDirection.getOrientation(face);
        }
    }

    private static final class DropPoint extends SurfacePoint {

        private DropPoint(int x, int y, int z) {
            super(x, y, z, 0);
        }
    }

    private double waypointY(PathPoint point) {
        // A floor node under a low roof is still on the floor. Aiming at the
        // underside instead makes the projected target orbit the climber.
        if (point instanceof SurfacePoint && ((SurfacePoint) point).face == ForgeDirection.DOWN.ordinal())
            return point.yCoord;
        double size = Math.ceil(climber.width), top = point.yCoord + Math.ceil(climber.height);
        AxisAlignedBB ceiling = AxisAlignedBB.getBoundingBox(
            point.xCoord + 0.05,
            top - 0.05,
            point.zCoord + 0.05,
            point.xCoord + size - 0.05,
            top + 0.05,
            point.zCoord + size - 0.05);
        return point.yCoord + (climber.worldObj.func_147461_a(ceiling)
            .isEmpty() ? 0 : Math.ceil(climber.height) - climber.height);
    }
}
