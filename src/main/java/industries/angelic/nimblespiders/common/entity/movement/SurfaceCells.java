package industries.angelic.nimblespiders.common.entity.movement;

import java.util.Arrays;

/** Packed block positions with non-null values. No boxed keys on the neighbor loop. */
final class SurfaceCells<T> {

    private long[] keys = new long[64];
    private Object[] values = new Object[64];
    private int size;

    private int slot(long key) {
        // Mix high coordinate bits too. Adjacent columns otherwise collide at every height.
        long hash = (key ^ (key >>> 33)) * 0xff51afd7ed558ccdL;
        int mask = keys.length - 1;
        int i = (int) (hash ^ (hash >>> 33)) & mask;
        while (values[i] != null && keys[i] != key) i = (i + 1) & mask;
        return i;
    }

    @SuppressWarnings("unchecked")
    T get(long key) {
        return (T) values[slot(key)];
    }

    void put(long key, T value) {
        int i = slot(key);
        if (values[i] == null) size++;
        keys[i] = key;
        values[i] = value;
        if (size * 2 > keys.length) grow();
    }

    private void grow() {
        long[] oldKeys = keys;
        Object[] old = values;
        keys = new long[old.length * 2];
        values = new Object[keys.length];
        for (int j = 0; j < old.length; j++) {
            if (old[j] == null) continue;
            int i = slot(oldKeys[j]);
            keys[i] = oldKeys[j];
            values[i] = old[j];
        }
    }

    @SuppressWarnings("unchecked")
    void forEach(java.util.function.Consumer<T> action) {
        for (Object value : values) if (value != null) action.accept((T) value);
    }

    void clear() {
        if (size > 0) Arrays.fill(values, null);
        size = 0;
    }
}
