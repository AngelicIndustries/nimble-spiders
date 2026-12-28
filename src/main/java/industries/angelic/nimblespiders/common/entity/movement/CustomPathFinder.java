package industries.angelic.nimblespiders.common.entity.movement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/** Bounded A* over (cell, attachment face), including walls, ceilings and outside corners. */
public final class CustomPathFinder {

    public int examinedNodes;
    public String searchResult;

    public interface Surface {

        boolean canMove(int x, int y, int z, int nx, int ny, int nz);

        default int getSupportFaces(int x, int y, int z) {
            return 1;
        }

        default boolean canMove(int x, int y, int z, int face, int nx, int ny, int nz, int nextFace) {
            return canMove(x, y, z, nx, ny, nz);
        }

        default int getDropY(int x, int y, int z) {
            return y;
        }
    }

    // Searches sharing a collision surface can have different goals, ranges and start faces.
    // Only the directed edges out of each (cell, face) are independent of all three.
    static final class Graph {

        private final SurfaceCells<Exits[]> cells = new SurfaceCells<>();
        private int searches;
    }

    // Index the 3x3x3 neighborhood in x,y,z order, skipping the center.
    private static final int DIRECTIONS = ((1 << 27) - 1) & ~(1 << 13);

    private static final class Exits {

        int possible = DIRECTIONS;

        final int dropY;
        // For each neighboring cell, a bit per reachable attachment face. -1 means untested.
        final byte[] faces = new byte[27];

        Exits(int dropY) {
            this.dropY = dropY;
            java.util.Arrays.fill(faces, (byte) -1);
        }
    }

    public static final class Node implements Comparable<Node> {

        public final int x, y, z, face;
        public final boolean drop;
        private final double cost, estimate;
        private final Node previous;

        Node(int x, int y, int z, int face, double cost, double estimate, Node previous, boolean drop) {
            this.face = face;
            this.x = x;
            this.y = y;
            this.z = z;
            this.cost = cost;
            this.estimate = estimate;
            this.previous = previous;
            this.drop = drop;
        }

        @Override
        public int compareTo(Node other) {
            return Double.compare(cost + estimate, other.cost + other.estimate);
        }
    }

    static long key(int x, int y, int z) {
        return ((long) x & 0x3ffffff) << 38 | ((long) z & 0x3ffffff) << 12 | (y & 0xfff);
    }

    private static double distance(int x, int y, int z, int tx, int ty, int tz) {
        double dx = x - tx, dy = y - ty, dz = z - tz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public List<Node> find(Surface surface, int sx, int sy, int sz, int tx, int ty, int tz, int range, int budget) {
        return find(surface, sx, sy, sz, tx, ty, tz, range, budget, -1);
    }

    public List<Node> find(Surface surface, int sx, int sy, int sz, int tx, int ty, int tz, int range, int budget,
        int startFace) {
        begin(surface, sx, sy, sz, tx, ty, tz, range, budget, startFace);
        advance(budget);
        return path();
    }

    private final PriorityQueue<Node> open = new PriorityQueue<>();
    private final SurfaceCells<Node[]> visited = new SurfaceCells<>();
    private Node closest;
    private boolean keepTree;
    private List<Node> reachable;

    // Only an empty frontier proves we have explored every reachable attachment
    // in range. A successful A* or a budget cutoff cannot answer other goals.
    void shareTree() {
        keepTree = true;
    }

    boolean useTree(CustomPathFinder origin) {
        if (origin.reachable == null) return false;
        double nearest = Double.POSITIVE_INFINITY;
        for (Node node : origin.reachable) {
            double d = distance(node.x, node.y, node.z, tx, ty, tz);
            if (d < nearest || d == nearest && node.cost < closest.cost) {
                nearest = d;
                closest = node;
            }
        }
        searchResult = nearest == 0 ? "reached" : "no_more_nodes";
        finish();
        return true;
    }

    private Surface surface;
    private Graph graph;
    private long difficult;
    private boolean detour;

    void preferDetour(long cell) {
        difficult = cell;
        detour = true;
    }

    private int sx, sy, sz, tx, ty, tz, range, budget;

    void begin(Surface surface, int sx, int sy, int sz, int tx, int ty, int tz, int range, int budget, int startFace) {
        this.surface = surface;
        keepTree = false;
        reachable = null;
        detour = false;
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.tx = tx;
        this.ty = ty;
        this.tz = tz;
        this.range = range;
        this.budget = budget;
        examinedNodes = 0;
        searchResult = null;
        open.clear();
        visited.clear();
        int faces = surface.getSupportFaces(sx, sy, sz);
        if (startFace >= 0 && (faces & 1 << startFace) != 0) faces = 1 << startFace;
        if (faces == 0) faces = 1; // An airborne start may still descend onto a supported cell.
        closest = null;
        Node[] starts = new Node[6];
        for (int face = 0; face < 6; face++) if ((faces & 1 << face) != 0) {
            Node start = new Node(sx, sy, sz, face, 0, distance(sx, sy, sz, tx, ty, tz), null, false);
            starts[face] = start;
            open.add(start);
            if (closest == null) closest = start;
        }
        visited.put(key(sx, sy, sz), starts);
    }

    void share(Graph graph) {
        this.graph = graph;
        graph.searches++;
    }

    private Exits exits(Node node) {
        if (graph == null || graph.searches < 2) return null;
        long id = key(node.x, node.y, node.z);
        Exits[] sides = graph.cells.get(id);
        if (sides == null) graph.cells.put(id, sides = new Exits[6]);
        if (sides[node.face] == null) sides[node.face] = new Exits(surface.getDropY(node.x, node.y, node.z));
        return sides[node.face];
    }

    private Node[] arrivals(long key) {
        Node[] sides = visited.get(key);
        if (sides == null) visited.put(key, sides = new Node[6]);
        return sides;
    }

    private int reachableFaces(Node node, Exits exits, int offset, int x, int y, int z) {
        if (exits.faces[offset] >= 0) return exits.faces[offset];
        int faces = surface.getSupportFaces(x, y, z);
        for (int mask = faces; mask != 0; mask &= mask - 1) {
            int face = Integer.numberOfTrailingZeros(mask);
            if (!surface.canMove(node.x, node.y, node.z, node.face, x, y, z, face)) faces &= ~(1 << face);
        }
        exits.faces[offset] = (byte) faces;
        if (faces == 0) exits.possible &= ~(1 << offset);
        return faces;
    }

    /** Retain the frontier, costs and terrain between ticks. Only a finished search publishes a path. */
    boolean advance(int count) {
        while (!open.isEmpty() && examinedNodes < budget) {
            if (count-- <= 0) return false;
            examinedNodes++;
            Node node = open.poll();
            if (visited.get(key(node.x, node.y, node.z))[node.face] != node) continue;
            if (node.estimate < closest.estimate) closest = node;
            if (node.estimate == 0) break;
            Exits exits = exits(node);
            int dropY = exits == null ? surface.getDropY(node.x, node.y, node.z) : exits.dropY;
            if (dropY < node.y && Math.abs(dropY - sy) <= range) {
                long dropKey = key(node.x, dropY, node.z);
                double cost = node.cost + node.y - dropY + (detour && dropKey == difficult ? 12 : 0);
                Node[] arrivals = arrivals(dropKey);
                Node old = arrivals[0];
                if (old == null || cost < old.cost) {
                    Node next = new Node(
                        node.x,
                        dropY,
                        node.z,
                        0,
                        cost,
                        distance(node.x, dropY, node.z, tx, ty, tz),
                        node,
                        true);
                    arrivals[0] = next;
                    open.add(next);
                }
            }
            for (int mask = exits == null ? DIRECTIONS : exits.possible; mask != 0; mask &= mask - 1) {
                int offset = Integer.numberOfTrailingZeros(mask);
                int dx = offset / 9 - 1, dy = offset / 3 % 3 - 1, dz = offset % 3 - 1;
                int x = node.x + dx, y = node.y + dy, z = node.z + dz;
                if (Math.abs(x - sx) > range || Math.abs(y - sy) > range || Math.abs(z - sz) > range) continue;
                int nextFaces = exits == null ? surface.getSupportFaces(x, y, z)
                    : reachableFaces(node, exits, offset, x, y, z);
                if (nextFaces == 0) continue;
                double cost = node.cost + Math.sqrt(dx * dx + dy * dy + dz * dz);
                long key = key(x, y, z);
                if (detour && key == difficult) cost += 12;
                Node[] arrivals = arrivals(key);
                for (; nextFaces != 0; nextFaces &= nextFaces - 1) {
                    int face = Integer.numberOfTrailingZeros(nextFaces);
                    Node old = arrivals[face];
                    if (old != null && old.cost <= cost) continue;
                    if (exits == null && !surface.canMove(node.x, node.y, node.z, node.face, x, y, z, face)) continue;
                    Node next = new Node(x, y, z, face, cost, distance(x, y, z, tx, ty, tz), node, false);
                    arrivals[face] = next;
                    open.add(next);
                }
            }
        }
        searchResult = closest.estimate == 0 ? "reached" : open.isEmpty() ? "no_more_nodes" : "budget_exhausted";
        if (keepTree && open.isEmpty() && closest.estimate != 0) {
            reachable = new ArrayList<>();
            visited.forEach(sides -> {
                Node best = null;
                for (Node node : sides) {
                    if (node != null && (best == null || node.cost < best.cost)) best = node;
                }
                if (best != null) reachable.add(best);
            });
        }
        finish();
        return true;
    }

    private void finish() {
        surface = null;
        graph = null;
        open.clear();
        visited.clear();
    }

    List<Node> path() {
        if (closest.previous == null) return Collections.emptyList();
        List<Node> result = new ArrayList<>();
        for (Node node = closest; node != null; node = node.previous) result.add(node);
        Collections.reverse(result);
        return result;
    }
}
