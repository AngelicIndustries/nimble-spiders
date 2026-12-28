package industries.angelic.nimblespiders.common.entity.movement;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.EntityCreature;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import industries.angelic.nimblespiders.common.Config;
import industries.angelic.nimblespiders.common.Matrix4f;
import industries.angelic.nimblespiders.common.SurfaceFrame;
import industries.angelic.nimblespiders.common.entity.mob.SpiderClimber;

/** Server-thread route work. Navigators own their route, never another mob's path cursor. */
public final class SurfaceRoutes {

    private static final int SLICE = 64;
    private static final long TICK_NANOS = 6000000L;
    private static final ThreadLocal<SurfaceRoutes> SERVER = new ThreadLocal<>();
    private final ArrayDeque<WeakReference<Search>> waiting = new ArrayDeque<>();
    private final Map<List<Object>, AdvancedWalkNodeProcessor> surfaces = new HashMap<>();
    private final Map<List<Object>, Search> requests = new HashMap<>();
    private final Map<List<Object>, Search> origins = new HashMap<>();
    private long tick, spent;

    public static final class Ticks {

        public Ticks() {
            // Resolve the nested graph and search classes while Forge registers the tick handler.
            for (Class<?> type : new Class<?>[] { CustomPathFinder.class, AdvancedWalkNodeProcessor.class,
                SurfaceRoutes.class, SurfaceCells.class, Matrix4f.class, SurfaceFrame.class, SpiderClimber.class })
                type.getDeclaredClasses();
        }

        @SubscribeEvent
        public void tick(TickEvent.ServerTickEvent event) {
            if (event.phase == TickEvent.Phase.START) {
                SurfaceRoutes server = SERVER.get();
                if (server == null) {
                    server = new SurfaceRoutes();
                    SERVER.set(server);
                }
                server.tick++;
                server.spent = 0;
                // Share terrain and identical searches only among requests made in the same tick.
                // No new request inherits an old view of a door or a broken block.
                server.surfaces.clear();
                server.requests.clear();
                server.origins.clear();
            }
        }
    }

    static Search request(EntityCreature mob, int sx, int sy, int sz, int tx, int ty, int tz, int range, int face) {
        SurfaceRoutes server = SERVER.get();
        if (server == null) return new Search(new AdvancedWalkNodeProcessor(mob), sx, sy, sz, tx, ty, tz, range, face);
        AdvancedWalkNodeProcessor surface = server.surfaces.computeIfAbsent(
            Arrays.asList(mob.worldObj, mob.width, mob.height),
            ignored -> new AdvancedWalkNodeProcessor(mob));
        List<Object> key = Arrays.asList(surface, sx, sy, sz, tx, ty, tz, range, face);
        Search search = server.requests.get(key);
        if (search == null || search.users == 0) {
            search = new Search(surface, sx, sy, sz, tx, ty, tz, range, face);
            search.shared = true;
            server.requests.put(key, search);
            List<Object> start = Arrays.asList(surface, sx, sy, sz, range, face);
            Search origin = server.origins.get(start);
            if (origin == null || origin.users == 0 || origin.done) server.origins.put(start, search);
            else {
                search.origin = origin;
                origin.keepTree = true;
                if (origin.finder != null) origin.finder.shareTree();
            }
        } else search.users++;
        return search;
    }

    static final class Search {

        private CustomPathFinder finder;
        private AdvancedWalkNodeProcessor surface;
        private final int sx, sy, sz, tx, ty, tz, range, face;
        private boolean keepTree, shared;
        private Search origin;
        private int users = 1;
        private long requested, advanced;
        private boolean queued, done;

        Search(AdvancedWalkNodeProcessor surface, int sx, int sy, int sz, int tx, int ty, int tz, int range, int face) {
            this.surface = surface;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
            this.range = range;
            this.face = face;
        }

        // Canceled requests should not allocate a frontier or query collisions.
        CustomPathFinder finder() {
            if (finder != null) return finder;
            finder = new CustomPathFinder();
            int y = sy;
            // Only round upwards for obstacles such as bottom slabs. A wall climber
            // can otherwise start in unsupported air.
            if (!surface.isClearCell(sx, sy, sz) && surface.isSupportedCell(sx, sy + 1, sz)) y++;
            finder.begin(surface, sx, y, sz, tx, ty, tz, range, Config.pathSearchBudget, face);
            if (shared) finder.share(surface.graph);
            if (keepTree) finder.shareTree();
            surface = null;
            return finder;
        }

        void release() {
            users--;
        }

        // Try the direct approach first. For longer detours, donate a slice to the
        // first search from the same surface cell and face. If that search exhausts
        // the region, every destination can choose its own nearest reachable cell.
        private boolean work(long tick) {
            if (origin != null && (finder != null || origin.done)) {
                if (!origin.done && origin.users > 0 && origin.requested >= tick - 1) {
                    origin.done = origin.finder()
                        .advance(SLICE);
                    if (!origin.done) return false;
                }
                Search first = origin;
                origin = null;
                if (first.done && finder().useTree(first.finder)) return true;
            }
            return finder().advance(SLICE);
        }

        boolean advance() {
            SurfaceRoutes server = SERVER.get();
            if (server == null) return finder().advance(SLICE);
            requested = server.tick;
            if (!queued && !done && advanced != server.tick) {
                queued = true;
                server.waiting.addLast(new WeakReference<>(this));
            }
            server.resume();
            return done;
        }
    }

    // Drain older work first even when Minecraft updates entities in a fixed order.
    // Timing decides when to yield, never which route wins or how far A* may search.
    private void resume() {
        while (spent < TICK_NANOS && !waiting.isEmpty()) {
            Search job = waiting.removeFirst()
                .get();
            if (job == null) continue;
            job.queued = false;
            if (job.done || job.users == 0 || job.requested < tick - 1) continue;
            long start = System.nanoTime();
            job.done = job.work(tick);
            spent += System.nanoTime() - start;
            job.advanced = tick;
        }
    }
}
