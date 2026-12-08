package se.krka.kahlua.integration.expose;

public class LuaJavaClassExposer {
    private Object exposedSurface;
    private int exposureCount;

    public void exposeGlobalFunctions(Object surface) {
        exposedSurface = surface;
        exposureCount++;
    }

    public Object exposedSurface() {
        return exposedSurface;
    }

    public int exposureCount() {
        return exposureCount;
    }
}
