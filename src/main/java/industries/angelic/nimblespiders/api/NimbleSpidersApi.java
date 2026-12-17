package industries.angelic.nimblespiders.api;

/** For other mods. Client thread only. */
public final class NimbleSpidersApi {

    private static int uprightRenderDepth;

    private NimbleSpidersApi() {}

    /**
     * Until the matching endUprightRender, climbing mobs and their riders draw upright with the angles they are given,
     * as vanilla draws them, not turned onto the surface they cling to. For drawing a mob outside the world, such as in
     * a HUD or a GUI. Calls nest.
     */
    public static void beginUprightRender() {
        uprightRenderDepth++;
    }

    public static void endUprightRender() {
        if (uprightRenderDepth > 0) {
            uprightRenderDepth--;
        }
    }

    public static boolean isUprightRender() {
        return uprightRenderDepth > 0;
    }
}
